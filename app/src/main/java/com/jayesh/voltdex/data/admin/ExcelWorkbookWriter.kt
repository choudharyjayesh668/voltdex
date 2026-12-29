package com.jayesh.voltdex.data.admin

import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Dependency-free OOXML `.xlsx` writer producing standards-compliant workbooks with
 * inline text cells (`t="inlineStr"`) so leading zeros and exact INR decimals are preserved.
 */
object ExcelWorkbookWriter {

    fun writeTemplate(out: OutputStream) {
        writeCatalogueWorkbook(
            out = out,
            rows = emptyList(),
            includeInstructions = true
        )
    }

    fun writeSyntheticExample(out: OutputStream) {
        val rows = listOf(
            listOf("SYN-SW-001-WHT", "00101", "Synthetic 6A 1-Way Switch", "Switches", "VoltLine Demo", "Synthetic example item", "White", "6A", "240V", "1", "115.00", "DEMO_MRP", "Pcs", "20"),
            listOf("SYN-SW-001-BLK", "00101", "Synthetic 6A 1-Way Switch", "Switches", "VoltLine Demo", "Black variant", "Black", "6A", "240V", "1", "128.50", "DEMO_MRP", "Pcs", "20"),
            listOf("SYN-SK-016-WHT", "00216", "Synthetic 16A Power Socket", "Sockets", "VoltLine Demo", "Shuttered socket", "White", "16A", "240V", "2", "245.75", "DEMO_MRP", "Pcs", "10"),
            listOf("SYN-MCB-C32-SP", "MCB-032-SP", "Synthetic 32A C-Curve MCB", "MCBs", "GuardDemo", "Single-pole MCB", "", "32A", "240V", "1", "310.00", "DEMO_LP", "Pcs", "12")
        )
        writeCatalogueWorkbook(out = out, rows = rows, includeInstructions = true)
    }

    fun writeCatalogueExport(out: OutputStream, rows: List<List<String>>) {
        writeCatalogueWorkbook(out = out, rows = rows, includeInstructions = false)
    }

    fun writeValidationReport(
        out: OutputStream,
        filename: String,
        errors: List<Triple<Int, String, String>>
    ) {
        val sheetRows = buildList {
            add(listOf("Source file:", filename))
            add(emptyList())
            add(listOf("Excel Row", "Column", "Error Message"))
            if (errors.isEmpty()) {
                add(listOf("-", "-", "No validation errors found."))
            } else {
                errors.forEach { (r, col, msg) ->
                    add(listOf(r.toString(), col, msg))
                }
            }
        }
        writeSingleSheetWorkbook(out, "Validation Report", sheetRows)
    }

    private fun writeCatalogueWorkbook(
        out: OutputStream,
        rows: List<List<String>>,
        includeInstructions: Boolean
    ) {
        val allRows = ArrayList<List<String>>(rows.size + 1)
        allRows.add(ExcelColumns.ALL_COLUMNS)
        allRows.addAll(rows)

        ZipOutputStream(out).use { zip ->
            val sheets = if (includeInstructions) {
                listOf(ExcelColumns.CATALOGUE_SHEET_NAME to allRows, ExcelColumns.INSTRUCTIONS_SHEET_NAME to instructionRows())
            } else {
                listOf(ExcelColumns.CATALOGUE_SHEET_NAME to allRows)
            }
            writeZipEntry(zip, "[Content_Types].xml", contentTypesXml(sheets.size))
            writeZipEntry(zip, "_rels/.rels", rootRelsXml())
            writeZipEntry(zip, "xl/workbook.xml", workbookXml(sheets.map { it.first }))
            writeZipEntry(zip, "xl/_rels/workbook.xml.rels", workbookRelsXml(sheets.size))
            sheets.forEachIndexed { idx, (_, sheetData) ->
                writeZipEntry(zip, "xl/worksheets/sheet${idx + 1}.xml", worksheetXml(sheetData))
            }
        }
    }

    private fun writeSingleSheetWorkbook(
        out: OutputStream,
        sheetName: String,
        rows: List<List<String>>
    ) {
        ZipOutputStream(out).use { zip ->
            writeZipEntry(zip, "[Content_Types].xml", contentTypesXml(1))
            writeZipEntry(zip, "_rels/.rels", rootRelsXml())
            writeZipEntry(zip, "xl/workbook.xml", workbookXml(listOf(sheetName)))
            writeZipEntry(zip, "xl/_rels/workbook.xml.rels", workbookRelsXml(1))
            writeZipEntry(zip, "xl/worksheets/sheet1.xml", worksheetXml(rows))
        }
    }

    private fun instructionRows(): List<List<String>> = listOf(
        listOf("VoltDex Excel Catalogue Import Instructions"),
        emptyList(),
        listOf("1. Do not rename or delete row 1 headers on the 'Catalogue' sheet."),
        listOf("2. Keep 'variant_key' and 'product_code' as Text so leading zeros are preserved."),
        listOf("3. Multiple colour variants may share the same 'product_code' using distinct 'variant_key' values."),
        listOf("4. Formulas, macros (.xlsm), and external links are strictly rejected."),
        listOf("5. Omitted optional columns preserve existing DB values; present blank optional cells clear them."),
        listOf("6. Missing existing products are never auto-retired. Use the Retire screen explicitly."),
        listOf("7. Allowed price_type values: MRP, LP, NET, DEMO_MRP, DEMO_LP.")
    )

    private fun writeZipEntry(zip: ZipOutputStream, path: String, xml: String) {
        zip.putNextEntry(ZipEntry(path))
        zip.write(xml.toByteArray(Charsets.UTF_8))
        zip.closeEntry()
    }

    private fun contentTypesXml(sheetCount: Int): String = buildString {
        append("""<?xml version="1.0" encoding="UTF-8" standalone="yes"?>""")
        append("""<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">""")
        append("""<Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>""")
        append("""<Default Extension="xml" ContentType="application/xml"/>""")
        append("""<Override PartName="/xl/workbook.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml"/>""")
        for (i in 1..sheetCount) {
            append("""<Override PartName="/xl/worksheets/sheet$i.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml"/>""")
        }
        append("""</Types>""")
    }

    private fun rootRelsXml(): String =
        """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>""" +
            """<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">""" +
            """<Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="xl/workbook.xml"/>""" +
            """</Relationships>"""

    private fun workbookXml(sheetNames: List<String>): String = buildString {
        append("""<?xml version="1.0" encoding="UTF-8" standalone="yes"?>""")
        append("""<workbook xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships">""")
        append("""<sheets>""")
        sheetNames.forEachIndexed { idx, name ->
            append("""<sheet name="${xmlEscape(name)}" sheetId="${idx + 1}" r:id="rId${idx + 1}"/>""")
        }
        append("""</sheets></workbook>""")
    }

    private fun workbookRelsXml(sheetCount: Int): String = buildString {
        append("""<?xml version="1.0" encoding="UTF-8" standalone="yes"?>""")
        append("""<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">""")
        for (i in 1..sheetCount) {
            append("""<Relationship Id="rId$i" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet" Target="worksheets/sheet$i.xml"/>""")
        }
        append("""</Relationships>""")
    }

    private fun worksheetXml(rows: List<List<String>>): String = buildString {
        append("""<?xml version="1.0" encoding="UTF-8" standalone="yes"?>""")
        append("""<worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main"><sheetData>""")
        rows.forEachIndexed { rIdx, cols ->
            val rowNum = rIdx + 1
            append("""<row r="$rowNum">""")
            cols.forEachIndexed { cIdx, value ->
                if (value.isNotEmpty()) {
                    val colRef = "${ExcelStreamParser.indexToColumnRef(cIdx)}$rowNum"
                    append("""<c r="$colRef" t="inlineStr"><is><t xml:space="preserve">${xmlEscape(value)}</t></is></c>""")
                }
            }
            append("""</row>""")
        }
        append("""</sheetData></worksheet>""")
    }

    private fun xmlEscape(value: String): String = buildString(value.length) {
        for (c in value) {
            when (c) {
                '&' -> append("&amp;")
                '<' -> append("&lt;")
                '>' -> append("&gt;")
                '"' -> append("&quot;")
                '\'' -> append("&apos;")
                '\u0000', '\u0001', '\u0002', '\u0003', '\u0004', '\u0005',
                '\u0006', '\u0007', '\u0008', '\u000B', '\u000C', '\u000E',
                '\u000F' -> { /* strip illegal XML control chars */ }
                else -> append(c)
            }
        }
    }
}
