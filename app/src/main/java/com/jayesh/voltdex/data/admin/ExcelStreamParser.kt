package com.jayesh.voltdex.data.admin

import org.xml.sax.Attributes
import org.xml.sax.InputSource
import org.xml.sax.helpers.DefaultHandler
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.security.DigestInputStream
import java.security.MessageDigest
import java.util.Locale
import java.util.zip.ZipException
import java.util.zip.ZipFile
import javax.xml.XMLConstants
import javax.xml.parsers.SAXParserFactory

/**
 * Pure Kotlin streaming `.xlsx` parser designed for Android and JVM unit tests (zero POI bloat).
 *
 * Uses hardened `SAXParserFactory` (disallow-doctype-decl, external entities disabled) and enforces:
 * - Rejects non-`.xlsx` extensions and non-ZIP magic bytes
 * - Enforces 25 MB input limit, 60,000 rows, entry count, expanded byte bounds, and inflate ratio
 * - Rejects path traversal, duplicate ZIP entries, macros, external references, embedded objects,
 *   ActiveX controls, DTD/XXE declarations, and formula cells (`<f>`)
 * - Preserves text values (including leading zeros in `variant_key` and `product_code`)
 * - Computes SHA-256 digest while copying to a transient cache file, then deletes the file immediately
 */
object ExcelStreamParser {
    private val ZIP_MAGIC = byteArrayOf(0x50, 0x4B, 0x03, 0x04)
    private val FORBIDDEN_EXTENSIONS = setOf(".xlsm", ".xlsb", ".xls", ".xltm", ".xlam", ".csv", ".ods")

    fun parseStream(
        originalFilename: String,
        inputStream: InputStream,
        tempDir: File,
        maxRows: Int = ExcelColumns.MAX_ROWS,
        onProgress: ((rowsRead: Int) -> Unit)? = null
    ): ExcelParseResult {
        validateFilename(originalFilename)
        val tempFile = File.createTempFile("voltdex-import-", ".xlsx", tempDir)
        try {
            val sha256 = copyWithLimitsAndDigest(inputStream, tempFile)
            val sheetTarget = inspectArchiveAndLocateSheet(tempFile)
            return ZipFile(tempFile).use { zip ->
                val sharedStrings = readSharedStrings(zip)
                val sheetEntry = zip.getEntry(sheetTarget)
                    ?: throw IllegalArgumentException("Workbook worksheet could not be opened.")
                zip.getInputStream(sheetEntry).use { sheetStream ->
                    parseWorksheet(
                        sheetStream = sheetStream,
                        sharedStrings = sharedStrings,
                        sha256 = sha256,
                        maxRows = maxRows,
                        onProgress = onProgress
                    )
                }
            }
        } finally {
            runCatching { tempFile.delete() }
        }
    }

    private fun validateFilename(filename: String) {
        val clean = filename.trim().lowercase(Locale.ROOT)
        if (clean.isEmpty()) throw IllegalArgumentException("Please select an .xlsx file to upload.")
        for (ext in FORBIDDEN_EXTENSIONS) {
            if (clean.endsWith(ext)) {
                throw IllegalArgumentException(
                    "Unsupported file format ($ext). Only standard .xlsx files without macros are accepted."
                )
            }
        }
        if (!clean.endsWith(".xlsx")) {
            throw IllegalArgumentException("Only .xlsx files are accepted.")
        }
    }

    private fun copyWithLimitsAndDigest(input: InputStream, target: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        var totalBytes = 0L
        val buffer = ByteArray(16 * 1024)
        DigestInputStream(input, md).use { din ->
            target.outputStream().use { out ->
                while (true) {
                    val read = din.read(buffer)
                    if (read == -1) break
                    totalBytes += read
                    if (totalBytes > ExcelColumns.MAX_FILE_SIZE_BYTES) {
                        throw IllegalArgumentException("File exceeds maximum allowed size of 25 MB.")
                    }
                    out.write(buffer, 0, read)
                }
            }
        }
        if (totalBytes < 4) throw IllegalArgumentException("The uploaded file is empty or corrupted.")
        target.inputStream().use { headIn ->
            val magic = ByteArray(4)
            if (headIn.read(magic) < 4 || !magic.contentEquals(ZIP_MAGIC)) {
                throw IllegalArgumentException("Invalid file content. The uploaded file is not a valid .xlsx workbook.")
            }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    private fun inspectArchiveAndLocateSheet(xlsxFile: File): String {
        val seen = HashSet<String>()
        var totalUncompressed = 0L
        val compressedSize = xlsxFile.length()
        var entryCount = 0
        var hasWorkbookXml = false
        var hasContentTypes = false
        var workbookXmlBytes: ByteArray? = null
        var workbookRelsBytes: ByteArray? = null
        val scratch = ByteArray(16 * 1024)

        try {
            ZipFile(xlsxFile).use { zip ->
                val entries = zip.entries()
                while (entries.hasMoreElements()) {
                    val entry = entries.nextElement()
                    entryCount++
                    if (entryCount > ExcelColumns.MAX_ZIP_ENTRIES) {
                        throw IllegalArgumentException("Workbook contains too many internal entries and was rejected.")
                    }
                    val name = entry.name ?: ""
                    if (name.isBlank() || name.contains("..") || name.startsWith("/") || name.contains("\\")) {
                        throw IllegalArgumentException("Workbook contains unsafe archive paths and was rejected.")
                    }
                    val lower = name.lowercase(Locale.ROOT)
                    if (!seen.add(lower)) {
                        throw IllegalArgumentException("Workbook contains duplicate internal entries and was rejected.")
                    }
                    if (lower.contains("vbaproject") ||
                        (lower.endsWith(".bin") && lower.contains("vba")) ||
                        lower.contains("xl/macrosheets") ||
                        lower.contains("xl/dialogsheets")
                    ) {
                        throw IllegalArgumentException("Macro-enabled workbooks are not allowed.")
                    }
                    if (lower.startsWith("xl/externallinks/")) {
                        throw IllegalArgumentException("Workbooks with external references are not allowed.")
                    }
                    if (lower.startsWith("xl/embeddings/") || lower.startsWith("xl/activex/")) {
                        throw IllegalArgumentException("Workbooks with embedded objects or ActiveX controls are not allowed.")
                    }
                    if (lower == "xl/workbook.xml") hasWorkbookXml = true
                    if (lower == "[content_types].xml") hasContentTypes = true

                    val captureBytes = lower == "[content_types].xml" ||
                        lower.endsWith(".rels") ||
                        lower == "xl/workbook.xml"
                    val captureStream = if (captureBytes) ByteArrayOutputStream() else null
                    var entryBytes = 0L

                    zip.getInputStream(entry).use { ein ->
                        while (true) {
                            val read = ein.read(scratch)
                            if (read == -1) break
                            entryBytes += read
                            totalUncompressed += read
                            if (entryBytes > ExcelColumns.MAX_ZIP_ENTRY_BYTES) {
                                throw IllegalArgumentException("Workbook entry exceeds maximum safe uncompressed size.")
                            }
                            if (totalUncompressed > ExcelColumns.MAX_TOTAL_UNCOMPRESSED_BYTES) {
                                throw IllegalArgumentException("Workbook exceeds maximum safe total uncompressed size.")
                            }
                            if (captureStream != null && captureStream.size() < 262_144) {
                                captureStream.write(scratch, 0, read)
                            }
                        }
                    }

                    if (captureStream != null) {
                        val bytes = captureStream.toByteArray()
                        val textLower = String(bytes, Charsets.UTF_8).lowercase(Locale.ROOT)
                        if (textLower.contains("<!doctype") || textLower.contains("<!entity")) {
                            throw IllegalArgumentException("Unsafe XML declarations (DTD/ENTITY) are not allowed.")
                        }
                        if (lower == "[content_types].xml" &&
                            (textLower.contains("macroenabled") || textLower.contains("vbaproject"))
                        ) {
                            throw IllegalArgumentException("Macro-enabled workbooks are not allowed.")
                        }
                        if (lower.endsWith(".rels") &&
                            (textLower.contains("targetmode=\"external\"") || textLower.contains("targetmode='external'"))
                        ) {
                            throw IllegalArgumentException("Workbooks with external links/references are not allowed.")
                        }
                        if (lower == "xl/workbook.xml") workbookXmlBytes = bytes
                        if (lower == "xl/_rels/workbook.xml.rels") workbookRelsBytes = bytes
                    }
                }
            }
        } catch (e: ZipException) {
            throw IllegalArgumentException("Corrupted or invalid .xlsx archive.", e)
        }

        if (!hasWorkbookXml || !hasContentTypes) {
            throw IllegalArgumentException("Invalid .xlsx workbook: missing core Excel metadata.")
        }
        if (compressedSize > 0 && totalUncompressed > 10L * 1024L * 1024L) {
            val ratio = compressedSize.toDouble() / totalUncompressed.toDouble()
            if (ratio < ExcelColumns.MIN_INFLATE_RATIO) {
                throw IllegalArgumentException("Workbook compression ratio exceeds safe decompression limits.")
            }
        }

        return locateCatalogueSheetPath(workbookXmlBytes, workbookRelsBytes)
    }

    private fun locateCatalogueSheetPath(workbookBytes: ByteArray?, relsBytes: ByteArray?): String {
        if (workbookBytes == null || relsBytes == null) {
            return "xl/worksheets/sheet1.xml"
        }
        val relTargetById = HashMap<String, String>()
        parseXml(relsBytes.inputStream(), object : DefaultHandler() {
            override fun startElement(uri: String?, localName: String?, qName: String?, attributes: Attributes?) {
                val tag = stripPrefix(localName, qName)
                if (tag == "Relationship" && attributes != null) {
                    val id = attributes.getValue("Id")
                    val target = attributes.getValue("Target")
                    if (!id.isNullOrBlank() && !target.isNullOrBlank()) {
                        val normalized = when {
                            target.startsWith("/") -> target.trimStart('/')
                            target.startsWith("xl/") -> target
                            else -> "xl/$target"
                        }
                        relTargetById[id] = normalized
                    }
                }
            }
        })

        var cataloguePath: String? = null
        var fallback: String? = null
        parseXml(workbookBytes.inputStream(), object : DefaultHandler() {
            override fun startElement(uri: String?, localName: String?, qName: String?, attributes: Attributes?) {
                val tag = stripPrefix(localName, qName)
                if (tag == "sheet" && attributes != null) {
                    val name = attributes.getValue("name") ?: ""
                    val rId = attributes.getValue("r:id") ?: attributes.getValue("id")
                    val path = relTargetById[rId] ?: return
                    if (name.equals(ExcelColumns.CATALOGUE_SHEET_NAME, ignoreCase = true)) {
                        cataloguePath = path
                    } else if (fallback == null && !name.equals(ExcelColumns.INSTRUCTIONS_SHEET_NAME, ignoreCase = true)) {
                        fallback = path
                    }
                }
            }
        })
        return cataloguePath ?: fallback ?: throw IllegalArgumentException("Workbook contains no readable worksheet.")
    }

    private fun readSharedStrings(zip: ZipFile): List<String> {
        val entry = zip.getEntry("xl/sharedStrings.xml") ?: return emptyList()
        val strings = ArrayList<String>()
        zip.getInputStream(entry).use { input ->
            parseXml(input, object : DefaultHandler() {
                private val sb = StringBuilder()
                private var inSi = false
                private var inT = false
                private var inRPh = false

                override fun startElement(uri: String?, localName: String?, qName: String?, attributes: Attributes?) {
                    when (stripPrefix(localName, qName)) {
                        "si" -> { inSi = true; sb.setLength(0) }
                        "rPh" -> inRPh = true
                        "t" -> if (inSi && !inRPh) inT = true
                    }
                }

                override fun characters(ch: CharArray, start: Int, length: Int) {
                    if (inT) sb.append(ch, start, length)
                }

                override fun endElement(uri: String?, localName: String?, qName: String?) {
                    when (stripPrefix(localName, qName)) {
                        "t" -> inT = false
                        "rPh" -> inRPh = false
                        "si" -> { strings.add(sb.toString()); inSi = false }
                    }
                }
            })
        }
        return strings
    }

    private fun parseWorksheet(
        sheetStream: InputStream,
        sharedStrings: List<String>,
        sha256: String,
        maxRows: Int,
        onProgress: ((rowsRead: Int) -> Unit)?
    ): ExcelParseResult {
        val parsedRows = ArrayList<ExcelNormalizedRow>()
        val errors = ArrayList<ExcelClientError>()
        val presentOptional = LinkedHashSet<String>()
        var sawHeader = false
        var headerValid = false
        var totalDataRows = 0

        val handler = object : DefaultHandler() {
            private val rowCells = HashMap<Int, String>()
            private val formulaCols = HashSet<Int>()
            private val errorCols = HashSet<Int>()
            private val colIndexByName = HashMap<String, Int>()
            private val colNameByIndex = HashMap<Int, String>()
            private var currentRow = 0
            private var currentCol = -1
            private var currentCellType: String? = null
            private var inCell = false
            private var inValue = false
            private var inInlineText = false
            private var inPhonetic = false
            private var cellHasFormula = false
            private val textBuffer = StringBuilder()

            override fun startElement(uri: String?, localName: String?, qName: String?, attributes: Attributes?) {
                when (stripPrefix(localName, qName)) {
                    "row" -> {
                        val rAttr = attributes?.getValue("r")
                        currentRow = rAttr?.toIntOrNull() ?: (currentRow + 1)
                        rowCells.clear()
                        formulaCols.clear()
                        errorCols.clear()
                        currentCol = -1
                    }
                    "c" -> {
                        inCell = true
                        cellHasFormula = false
                        currentCellType = attributes?.getValue("t")
                        val ref = attributes?.getValue("r")
                        currentCol = if (!ref.isNullOrBlank()) columnRefToIndex(ref) else (currentCol + 1)
                        textBuffer.setLength(0)
                    }
                    "f" -> if (inCell) {
                        cellHasFormula = true
                        formulaCols.add(currentCol)
                    }
                    "v" -> if (inCell) {
                        inValue = true
                        textBuffer.setLength(0)
                    }
                    "rPh" -> inPhonetic = true
                    "t" -> if (inCell && !inPhonetic && currentCellType == "inlineStr") {
                        inInlineText = true
                    }
                }
            }

            override fun characters(ch: CharArray, start: Int, length: Int) {
                if (inValue || inInlineText) textBuffer.append(ch, start, length)
            }

            override fun endElement(uri: String?, localName: String?, qName: String?) {
                when (stripPrefix(localName, qName)) {
                    "v" -> inValue = false
                    "t" -> inInlineText = false
                    "rPh" -> inPhonetic = false
                    "c" -> {
                        if (!cellHasFormula) {
                            val resolved = resolveCellValue(currentCellType, textBuffer.toString(), sharedStrings)
                            if (resolved != null) {
                                if (currentCellType == "e") errorCols.add(currentCol)
                                rowCells[currentCol] = resolved
                            }
                        }
                        inCell = false
                        currentCellType = null
                        textBuffer.setLength(0)
                    }
                    "row" -> processRow()
                }
            }

            private fun processRow() {
                val isBlank = formulaCols.isEmpty() && errorCols.isEmpty() &&
                    rowCells.values.all { it.isBlank() }
                if (isBlank) return

                if (!sawHeader) {
                    sawHeader = true
                    var hasDuplicate = false
                    rowCells.toSortedMap().forEach { (colIdx, rawHeader) ->
                        val header = rawHeader.trim().lowercase(Locale.ROOT)
                        if (header.isNotEmpty()) {
                            val prev = colIndexByName.putIfAbsent(header, colIdx)
                            if (prev != null) {
                                hasDuplicate = true
                                errors.add(ExcelClientError(currentRow, header, "Duplicate column header '$header' found."))
                            } else {
                                colNameByIndex[colIdx] = header
                                if (header in ExcelColumns.OPTIONAL_COLUMNS) presentOptional.add(header)
                            }
                        }
                    }
                    val missing = ExcelColumns.REQUIRED_COLUMNS.filter { it !in colIndexByName }
                    missing.forEach { col ->
                        errors.add(ExcelClientError(currentRow, col, "Missing required column '$col'."))
                    }
                    headerValid = !hasDuplicate && missing.isEmpty()
                    return
                }
                if (!headerValid) return

                totalDataRows++
                if (totalDataRows > maxRows) {
                    throw IllegalArgumentException("File exceeds the maximum allowed row count of $maxRows products.")
                }
                if (formulaCols.isNotEmpty() || errorCols.isNotEmpty()) {
                    formulaCols.forEach { colIdx ->
                        errors.add(
                            ExcelClientError(
                                currentRow,
                                colNameByIndex[colIdx] ?: indexToColumnRef(colIdx),
                                "Formula cells are not allowed. Enter plain values only."
                            )
                        )
                    }
                    errorCols.forEach { colIdx ->
                        errors.add(
                            ExcelClientError(
                                currentRow,
                                colNameByIndex[colIdx] ?: indexToColumnRef(colIdx),
                                "Cell contains a spreadsheet error value."
                            )
                        )
                    }
                } else {
                    fun cell(col: String): String? = colIndexByName[col]?.let { rowCells[it]?.trim() }
                    parsedRows.add(
                        ExcelNormalizedRow(
                            rowNumber = currentRow,
                            variantKey = cell(ExcelColumns.VARIANT_KEY),
                            productCode = cell(ExcelColumns.PRODUCT_CODE),
                            productName = cell(ExcelColumns.PRODUCT_NAME),
                            category = cell(ExcelColumns.CATEGORY),
                            series = cell(ExcelColumns.SERIES),
                            description = cell(ExcelColumns.DESCRIPTION),
                            colour = cell(ExcelColumns.COLOUR),
                            currentRating = cell(ExcelColumns.CURRENT_RATING),
                            voltage = cell(ExcelColumns.VOLTAGE),
                            modules = cell(ExcelColumns.MODULES),
                            priceInr = cell(ExcelColumns.PRICE_INR),
                            priceType = cell(ExcelColumns.PRICE_TYPE),
                            unit = cell(ExcelColumns.UNIT),
                            packQuantity = cell(ExcelColumns.PACK_QUANTITY)
                        )
                    )
                }
                if (totalDataRows % 500 == 0) onProgress?.invoke(totalDataRows)
            }
        }

        parseXml(sheetStream, handler)
        if (!sawHeader) {
            errors.add(ExcelClientError(1, "header", "Worksheet is empty or missing header row."))
        }
        onProgress?.invoke(totalDataRows)

        return ExcelParseResult(
            fileSha256 = sha256,
            presentOptionalColumns = presentOptional.toList(),
            totalDataRows = totalDataRows,
            rows = parsedRows,
            clientErrors = errors,
            headerValid = headerValid
        )
    }

    private fun parseXml(input: InputStream, handler: DefaultHandler) {
        val factory = SAXParserFactory.newInstance()
        factory.isNamespaceAware = false
        factory.isValidating = false
        runCatching { factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
        runCatching { factory.setFeature("http://xml.org/sax/features/external-general-entities", false) }
        runCatching { factory.setFeature("http://xml.org/sax/features/external-parameter-entities", false) }
        runCatching { factory.setFeature("http://apache.org/xml/features/nonvalidating/load-external-dtd", false) }
        runCatching { factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true) }
        val parser = factory.newSAXParser()
        val reader = parser.xmlReader
        reader.contentHandler = handler
        reader.parse(InputSource(input))
    }

    private fun resolveCellValue(type: String?, raw: String, sharedStrings: List<String>): String? {
        if (raw.isEmpty()) return null
        return when (type) {
            "s" -> raw.trim().toIntOrNull()?.let { sharedStrings.getOrNull(it) }
            "inlineStr", "str", "e" -> raw
            "b" -> if (raw.trim() == "1") "TRUE" else "FALSE"
            else -> raw.trim()
        }
    }

    private fun stripPrefix(localName: String?, qName: String?): String {
        if (!localName.isNullOrEmpty()) return localName
        val q = qName.orEmpty()
        val idx = q.indexOf(':')
        return if (idx >= 0) q.substring(idx + 1) else q
    }

    internal fun columnRefToIndex(cellRef: String): Int {
        var col = 0
        for (ch in cellRef) {
            if (ch.isLetter()) {
                col = col * 26 + (ch.uppercaseChar() - 'A' + 1)
            } else {
                break
            }
        }
        return (col - 1).coerceAtLeast(0)
    }

    internal fun indexToColumnRef(index: Int): String {
        var n = index + 1
        val sb = StringBuilder()
        while (n > 0) {
            val rem = (n - 1) % 26
            sb.insert(0, ('A'.code + rem).toChar())
            n = (n - 1) / 26
        }
        return sb.toString()
    }
}
