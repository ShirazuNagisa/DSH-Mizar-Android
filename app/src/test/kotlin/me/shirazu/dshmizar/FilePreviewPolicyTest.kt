package me.shirazu.dshmizar

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.Base64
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
    fun docxKeepsRichTextListsTablesAndInternalImagesInReadingOrder() {
        val png = Base64.getDecoder().decode(
            "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mNk+A8AAQUBAScY42YAAAAASUVORK5CYII=",
        )
        val result = renderDocxBytes(
            "word/document.xml" to structuredDocumentXml().toByteArray(),
            "word/_rels/document.xml.rels" to relationshipsXml(
                """<Relationship Id="rId1" Type="$IMAGE_RELATIONSHIP" Target="media/image1.png"/>""",
            ).toByteArray(),
            "word/media/image1.png" to png,
        )

        val blocks = (result as DocxPreviewResult.Document).value.blocks
        val heading = blocks[0] as DocxBlock.Heading
        assertEquals(1, heading.level)
        assertEquals(DocxRun.Text("Launch ", bold = true), heading.runs[0])
        assertEquals(DocxRun.Text("brief", italic = true), heading.runs[1])

        assertEquals(
            "Opening paragraph",
            runText((blocks[1] as DocxBlock.Paragraph).runs),
        )
        val listItem = blocks[2] as DocxBlock.Paragraph
        assertEquals(1, listItem.listLevel)
        assertEquals("Second level item", runText(listItem.runs))

        val table = blocks[3] as DocxBlock.Table
        assertEquals(
            listOf("A", "B"),
            table.rows[0].cells.map { blockText(it.blocks) },
        )
        assertEquals(
            listOf("C", "D"),
            table.rows[1].cells.map { blockText(it.blocks) },
        )

        val image = (blocks[4] as DocxBlock.Paragraph).runs.single() as DocxRun.Image
        assertEquals("image1.png", image.name)
        assertEquals("Architecture", image.altText)
        assertTrue(png.contentEquals(image.bytes))
    }

    @Test
    fun docxDoesNotLoadExternalOrTraversalImages() {
        val result = renderDocx(
            "word/document.xml" to structuredDocumentXml(),
            "word/_rels/document.xml.rels" to relationshipsXml(
                """<Relationship Id="rId1" Type="$IMAGE_RELATIONSHIP" Target="https://example.com/image.png" TargetMode="External"/>""",
            ),
        )

        val blocks = (result as DocxPreviewResult.Document).value.blocks
        val image = (blocks[4] as DocxBlock.Paragraph).runs.single()
        assertTrue(image is DocxRun.UnavailableImage)
    }

    @Test
    fun docxReportsMalformedPackagesWithoutThrowing() {
        val file = File.createTempFile("preview", ".docx").apply {
            writeBytes(byteArrayOf(1, 2, 3))
        }
        try {
            assertEquals(DocxPreviewResult.Invalid, DocxPreview.render(file))
        } finally {
            file.delete()
        }
    }

    @Test
    fun docxRejectsAnOversizedUncompressedDocument() {
        val oversizedDocument = """
            <w:document xmlns:w="$WORD_NAMESPACE">
              <w:body><w:p><w:r><w:t>${"x".repeat(FilePreviewPolicy.MAX_DOCX_XML_BYTES)}</w:t></w:r></w:p></w:body>
            </w:document>
        """.trimIndent()
        assertEquals(
            DocxPreviewResult.TooLarge,
            renderDocx("word/document.xml" to oversizedDocument),
        )
    }

    @Test
    fun docxRejectsXmlDeclarationsThatCouldLoadExternalEntities() {
        val document = """
            <!DOCTYPE w:document [
              <!ENTITY external SYSTEM "https://example.com/secret">
            ]>
            <w:document xmlns:w="$WORD_NAMESPACE">
              <w:body><w:p><w:r><w:t>&external;</w:t></w:r></w:p></w:body>
            </w:document>
        """.trimIndent()
        assertEquals(
            DocxPreviewResult.Invalid,
            renderDocx("word/document.xml" to document),
        )
    }

    private fun renderDocx(vararg entries: Pair<String, String>): DocxPreviewResult =
        renderDocxBytes(*entries.map { (name, value) -> name to value.toByteArray() }.toTypedArray())

    private fun renderDocxBytes(vararg entries: Pair<String, ByteArray>): DocxPreviewResult {
        val file = File.createTempFile("preview", ".docx").apply {
            writeBytes(zipBytes(*entries))
        }
        return try {
            DocxPreview.render(file)
        } finally {
            file.delete()
        }
    }

    private fun structuredDocumentXml(): String = """
        <w:document
            xmlns:w="$WORD_NAMESPACE"
            xmlns:r="$RELATIONSHIPS_NAMESPACE"
            xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main"
            xmlns:wp="http://schemas.openxmlformats.org/drawingml/2006/wordprocessingDrawing">
          <w:body>
            <w:p>
              <w:pPr><w:pStyle w:val="Heading1"/></w:pPr>
              <w:r><w:rPr><w:b/></w:rPr><w:t>Launch </w:t></w:r>
              <w:r><w:rPr><w:i/></w:rPr><w:t>brief</w:t></w:r>
            </w:p>
            <w:p><w:r><w:t>Opening paragraph</w:t></w:r></w:p>
            <w:p>
              <w:pPr><w:numPr><w:ilvl w:val="1"/><w:numId w:val="1"/></w:numPr></w:pPr>
              <w:r><w:t>Second level item</w:t></w:r>
            </w:p>
            <w:tbl>
              <w:tr>
                <w:tc><w:p><w:r><w:t>A</w:t></w:r></w:p></w:tc>
                <w:tc><w:p><w:r><w:t>B</w:t></w:r></w:p></w:tc>
              </w:tr>
              <w:tr>
                <w:tc><w:p><w:r><w:t>C</w:t></w:r></w:p></w:tc>
                <w:tc><w:p><w:r><w:t>D</w:t></w:r></w:p></w:tc>
              </w:tr>
            </w:tbl>
            <w:p>
              <w:r>
                <w:drawing>
                  <wp:inline>
                    <wp:docPr id="1" descr="Architecture"/>
                    <a:graphic>
                      <a:graphicData>
                        <a:blip r:embed="rId1"/>
                      </a:graphicData>
                    </a:graphic>
                  </wp:inline>
                </w:drawing>
              </w:r>
            </w:p>
          </w:body>
        </w:document>
    """.trimIndent()

    private fun relationshipsXml(vararg relationships: String): String = """
        <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
          ${relationships.joinToString("\n")}
        </Relationships>
    """.trimIndent()

    private fun runText(runs: List<DocxRun>): String =
        runs.filterIsInstance<DocxRun.Text>().joinToString("") { it.value }

    private fun blockText(blocks: List<DocxBlock>): String =
        blocks.joinToString(" ") { block ->
            when (block) {
                is DocxBlock.Heading -> runText(block.runs)
                is DocxBlock.Paragraph -> runText(block.runs)
                is DocxBlock.Table -> block.rows.joinToString(" ") { row ->
                    row.cells.joinToString(" ") { blockText(it.blocks) }
                }
            }
        }.trim()

    private fun zipBytes(vararg entries: Pair<String, ByteArray>): ByteArray {
        val output = ByteArrayOutputStream()
        ZipOutputStream(output).use { zip ->
            entries.forEach { (name, value) ->
                zip.putNextEntry(ZipEntry(name))
                zip.write(value)
                zip.closeEntry()
            }
        }
        return output.toByteArray()
    }

    private companion object {
        const val WORD_NAMESPACE =
            "http://schemas.openxmlformats.org/wordprocessingml/2006/main"
        const val RELATIONSHIPS_NAMESPACE =
            "http://schemas.openxmlformats.org/officeDocument/2006/relationships"
        const val IMAGE_RELATIONSHIP =
            "http://schemas.openxmlformats.org/officeDocument/2006/relationships/image"
    }
}
