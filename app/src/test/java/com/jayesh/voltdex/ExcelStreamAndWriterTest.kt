package com.jayesh.voltdex

import com.jayesh.voltdex.data.admin.ExcelStreamParser
import com.jayesh.voltdex.data.admin.ExcelWorkbookWriter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class ExcelStreamAndWriterTest {

    @Test
    fun syntheticExampleRoundTripsAndPreservesLeadingZeros() {
        val out = ByteArrayOutputStream()
        ExcelWorkbookWriter.writeSyntheticExample(out)
        val tempDir = Files.createTempDirectory("voltdex-xlsx-test-").toFile()
        try {
            val result = ExcelStreamParser.parseStream(
                originalFilename = "example.xlsx",
                inputStream = ByteArrayInputStream(out.toByteArray()),
                tempDir = tempDir
            )
            assertTrue(result.headerValid)
            assertTrue(result.clientErrors.isEmpty())
            assertEquals(4, result.totalDataRows)
            assertEquals("00101", result.rows.first().productCode)
            assertEquals("115.00", result.rows.first().priceInr)
            assertEquals(64, result.fileSha256.length)
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun rejectsMacroFilesAndWrongExtensions() {
        val tempDir = Files.createTempDirectory("voltdex-xlsx-bad-").toFile()
        try {
            val extErr = runCatching {
                ExcelStreamParser.parseStream("bad.xlsm", ByteArrayInputStream(byteArrayOf()), tempDir)
            }.exceptionOrNull()
            assertTrue(extErr is IllegalArgumentException)

            val badZip = ByteArrayOutputStream()
            ZipOutputStream(badZip).use { z ->
                z.putNextEntry(ZipEntry("[Content_Types].xml"))
                z.write("<Types/>".toByteArray())
                z.closeEntry()
                z.putNextEntry(ZipEntry("xl/workbook.xml"))
                z.write("<workbook/>".toByteArray())
                z.closeEntry()
                z.putNextEntry(ZipEntry("xl/vbaProject.bin"))
                z.write("macro".toByteArray())
                z.closeEntry()
            }
            val macroErr = runCatching {
                ExcelStreamParser.parseStream("fake.xlsx", ByteArrayInputStream(badZip.toByteArray()), tempDir)
            }.exceptionOrNull()
            assertTrue(macroErr is IllegalArgumentException)
            assertTrue(macroErr!!.message!!.contains("Macro"))
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun rejectsExternalLinksAndDtd() {
        val tempDir = Files.createTempDirectory("voltdex-xlsx-ext-").toFile()
        try {
            val extZip = ByteArrayOutputStream()
            ZipOutputStream(extZip).use { z ->
                z.putNextEntry(ZipEntry("[Content_Types].xml"))
                z.write("<Types/>".toByteArray())
                z.closeEntry()
                z.putNextEntry(ZipEntry("xl/workbook.xml"))
                z.write("<workbook/>".toByteArray())
                z.closeEntry()
                z.putNextEntry(ZipEntry("xl/externalLinks/externalLink1.xml"))
                z.write("<link/>".toByteArray())
                z.closeEntry()
            }
            val err = runCatching {
                ExcelStreamParser.parseStream("ext.xlsx", ByteArrayInputStream(extZip.toByteArray()), tempDir)
            }.exceptionOrNull()
            assertTrue(err is IllegalArgumentException)
            assertTrue(err!!.message!!.contains("external"))

            val dtdZip = ByteArrayOutputStream()
            ZipOutputStream(dtdZip).use { z ->
                z.putNextEntry(ZipEntry("[Content_Types].xml"))
                z.write("<!DOCTYPE x><Types/>".toByteArray())
                z.closeEntry()
                z.putNextEntry(ZipEntry("xl/workbook.xml"))
                z.write("<workbook/>".toByteArray())
                z.closeEntry()
            }
            val dtdErr = runCatching {
                ExcelStreamParser.parseStream("dtd.xlsx", ByteArrayInputStream(dtdZip.toByteArray()), tempDir)
            }.exceptionOrNull()
            assertTrue(dtdErr is IllegalArgumentException)
            assertTrue(dtdErr!!.message!!.contains("XML"))
        } finally {
            tempDir.deleteRecursively()
        }
    }
}
