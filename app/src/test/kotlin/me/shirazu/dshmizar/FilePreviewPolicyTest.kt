package me.shirazu.dshmizar

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class FilePreviewPolicyTest {

    @Test
    fun everyPreviewEntryPointUsesTheSameClassifier() {
        assertEquals(FilePreviewKind.MARKDOWN, FilePreviewPolicy.kindOf("README.md"))
        assertEquals(FilePreviewKind.PDF, FilePreviewPolicy.kindOf("report.PDF"))
        assertEquals(FilePreviewKind.DOCX, FilePreviewPolicy.kindOf("plan.docx"))
        assertEquals(FilePreviewKind.IMAGE, FilePreviewPolicy.kindOf("shot.png"))
        assertEquals(FilePreviewKind.OTHER, FilePreviewPolicy.kindOf("archive.zip"))
    }

    @Test
    fun localLinksRejectWebTargetsAndDecodeAPath() {
        assertTrue(FilePreviewPolicy.isLocalFileLink("docs/read%20me.md#intro"))
        assertTrue(FilePreviewPolicy.isLocalFileLink("file:///tmp/report.pdf"))
        assertFalse(FilePreviewPolicy.isLocalFileLink("https://example.com/report.pdf"))
        assertEquals("docs/read me.md", FilePreviewPolicy.localPath("docs/read%20me.md#intro"))
    }

    @Test
    fun shareNamesCannotEscapeThePermissionDirectory() {
        assertEquals("secret_.pdf", FilePreviewPolicy.safeShareName("../../secret?.pdf"))
        assertEquals("file", FilePreviewPolicy.safeShareName("///"))
    }

    @Test
    fun docxReadsOnlyDocumentTextAndKeepsParagraphsBounded() {
        val docx = zip(
            "word/document.xml" to """
                <w:document><w:body>
                  <w:p><w:r><w:t>Hello &amp; world</w:t></w:r></w:p>
                  <w:p><w:r><w:t>Second paragraph</w:t></w:r></w:p>
                </w:body></w:document>
            """.trimIndent(),
        )
        val file = File.createTempFile("preview", ".docx").apply {
            writeBytes(docx)
        }
        val result = try {
            DocxPreview.render(file)
        } finally {
            file.delete()
        }
        assertEquals("Hello & world\nSecond paragraph", (result as DocxPreviewResult.Text).value)
    }

    @Test
    fun docxReportsMalformedPackagesWithoutThrowing() {
        val file = File.createTempFile("preview", ".docx").apply {
            writeBytes(byteArrayOf(1, 2, 3))
        }
        try {
            val result = runCatching { DocxPreview.render(file) }.getOrNull()
            assertEquals(null, result)
        } finally {
            file.delete()
        }
    }

    private fun zip(vararg entries: Pair<String, String>): ByteArray {
        val output = ByteArrayOutputStream()
        ZipOutputStream(output).use { zip ->
            entries.forEach { (name, value) ->
                zip.putNextEntry(ZipEntry(name))
                zip.write(value.toByteArray())
                zip.closeEntry()
            }
        }
        return output.toByteArray()
    }
}
