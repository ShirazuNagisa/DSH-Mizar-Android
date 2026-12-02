package me.shirazu.dshmizar

import org.w3c.dom.Element
import org.xml.sax.InputSource
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.StringReader
import java.util.zip.ZipFile
import javax.xml.parsers.DocumentBuilderFactory

internal sealed interface DocxPreviewResult {
    data class Document(val value: DocxDocument) : DocxPreviewResult
    data object Invalid : DocxPreviewResult
    data object TooLarge : DocxPreviewResult
}

data class DocxDocument(
    val blocks: List<DocxBlock>,
)

sealed interface DocxBlock {
    data class Heading(
        val level: Int,
        val runs: List<DocxRun>,
    ) : DocxBlock

    data class Paragraph(
        val runs: List<DocxRun>,
        val listLevel: Int? = null,
    ) : DocxBlock

    data class Table(
        val rows: List<DocxTableRow>,
    ) : DocxBlock
}

data class DocxTableRow(
    val cells: List<DocxTableCell>,
)

data class DocxTableCell(
    val blocks: List<DocxBlock>,
)

sealed interface DocxRun {
    data class Text(
        val value: String,
        val bold: Boolean = false,
        val italic: Boolean = false,
    ) : DocxRun

    data class Image(
        val bytes: ByteArray,
        val name: String,
        val altText: String? = null,
    ) : DocxRun

    data class UnavailableImage(
        val label: String? = null,
    ) : DocxRun
}

/**
 * A bounded, read-only DOCX content preview.
 *
 * Only `word/document.xml`, its package-local relationships, and referenced
 * images below `word/media/` are read. External relationships are never opened.
 * Every XML file, extracted byte, image, block, and text character is capped.
 */
internal object DocxPreview {
    fun render(file: File): DocxPreviewResult = try {
        ZipFile(file).use { zip ->
            val budget = ZipBudget(MAX_UNCOMPRESSED_BYTES)
            val documentXml = readEntry(
                zip = zip,
                name = DOCUMENT_PATH,
                maxBytes = FilePreviewPolicy.MAX_DOCX_XML_BYTES,
                budget = budget,
            ) ?: return DocxPreviewResult.Invalid
            val relationships = readEntry(
                zip = zip,
                name = RELATIONSHIPS_PATH,
                maxBytes = MAX_RELATIONSHIPS_BYTES,
                budget = budget,
            )?.let(::parseRelationships).orEmpty()
            val parser = DocumentParser(
                zip = zip,
                budget = budget,
                relationships = relationships,
            )
            DocxPreviewResult.Document(parser.parse(documentXml))
        }
    } catch (_: DocxTooLarge) {
        DocxPreviewResult.TooLarge
    } catch (_: Exception) {
        DocxPreviewResult.Invalid
    }

    private fun parseRelationships(xml: ByteArray): Map<String, Relationship> {
        rejectUnsafeXml(xml)
        val root = secureBuilder().parse(ByteArrayInputStream(xml)).documentElement
        return root.childElements(RELATIONSHIP_TAG).mapNotNull { element ->
            val id = element.getAttribute("Id").takeIf(String::isNotBlank) ?: return@mapNotNull null
            val target = element.getAttribute("Target").takeIf(String::isNotBlank)
                ?: return@mapNotNull null
            val type = element.getAttribute("Type")
            val external = element.getAttribute("TargetMode").equals("External", ignoreCase = true)
            id to Relationship(
                target = target,
                external = external || !type.endsWith("/image"),
            )
        }.toMap()
    }

    private fun secureBuilder() = DocumentBuilderFactory.newInstance().run {
        isNamespaceAware = true
        isExpandEntityReferences = false
        runCatching { isXIncludeAware = false }
        runCatching { setFeature(FEATURE_SECURE_PROCESSING, true) }
        runCatching { setFeature(DISALLOW_DOCTYPE, true) }
        runCatching { setFeature(EXTERNAL_GENERAL_ENTITIES, false) }
        runCatching { setFeature(EXTERNAL_PARAMETER_ENTITIES, false) }
        runCatching { setFeature(LOAD_EXTERNAL_DTD, false) }
        runCatching { setAttribute(ACCESS_EXTERNAL_DTD, "") }
        runCatching { setAttribute(ACCESS_EXTERNAL_SCHEMA, "") }
        newDocumentBuilder().apply {
            setEntityResolver { _, _ -> InputSource(StringReader("")) }
        }
    }

    private fun readEntry(
        zip: ZipFile,
        name: String,
        maxBytes: Int,
        budget: ZipBudget,
    ): ByteArray? {
        val entry = zip.getEntry(name) ?: return null
        if (entry.size > maxBytes) throw DocxTooLarge()
        val output = ByteArrayOutputStream(
            entry.size.takeIf { it in 1..maxBytes.toLong() }?.toInt() ?: 8 * 1024,
        )
        val buffer = ByteArray(16 * 1024)
        var total = 0
        zip.getInputStream(entry).use { input ->
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                total += read
                if (total > maxBytes) throw DocxTooLarge()
                budget.consume(read)
                output.write(buffer, 0, read)
            }
        }
        return output.toByteArray()
    }

    private class DocumentParser(
        private val zip: ZipFile,
        private val budget: ZipBudget,
        private val relationships: Map<String, Relationship>,
    ) {
        private val images = mutableMapOf<String, DocxRun>()
        private var textCharacters = 0
        private var blockCount = 0

        fun parse(xml: ByteArray): DocxDocument {
            rejectUnsafeXml(xml)
            val document = secureBuilder().parse(ByteArrayInputStream(xml))
            val body = document.documentElement.firstDescendant(BODY_TAG) ?: throw InvalidDocx()
            return DocxDocument(parseBlocks(body))
        }

        private fun parseBlocks(container: Element): List<DocxBlock> {
            val blocks = mutableListOf<DocxBlock>()
            container.childElements().forEach { element ->
                when (element.localTag()) {
                    PARAGRAPH_TAG -> {
                        val paragraph = parseParagraph(element)
                        if (paragraph != null) blocks += paragraph
                    }

                    TABLE_TAG -> {
                        val table = parseTable(element)
                        if (table.rows.isNotEmpty()) blocks += table
                    }

                    SDT_TAG -> {
                        element.firstChildElement(SDT_CONTENT_TAG)?.let { content ->
                            blocks += parseBlocks(content)
                        }
                    }

                    CUSTOM_XML_TAG -> blocks += parseBlocks(element)
                }
            }
            checkBlockBudget(blockCount + blocks.size)
            return blocks
        }

        private fun parseParagraph(paragraph: Element): DocxBlock? {
            val properties = paragraph.firstChildElement(PARAGRAPH_PROPERTIES_TAG)
            val style = properties?.firstChildElement(PARAGRAPH_STYLE_TAG)?.valAttribute()
            val outlineLevel = properties
                ?.firstChildElement(OUTLINE_LEVEL_TAG)
                ?.valAttribute()
                ?.toIntOrNull()
                ?.coerceIn(0, 5)
            val headingLevel = when {
                outlineLevel != null -> outlineLevel + 1
                style.equals("Title", ignoreCase = true) -> 1
                else -> HEADING_STYLE.matchEntire(style.orEmpty())
                    ?.groupValues
                    ?.getOrNull(1)
                    ?.toIntOrNull()
            }
            val runs = parseRuns(paragraph)
            if (runs.isEmpty()) return null
            textCharacters += runs.sumOf { (it as? DocxRun.Text)?.value?.length ?: 0 }
            if (textCharacters > FilePreviewPolicy.MAX_DOCX_TEXT_CHARS) throw DocxTooLarge()
            blockCount += 1
            checkBlockBudget(blockCount)
            return if (headingLevel != null) {
                DocxBlock.Heading(
                    level = headingLevel.coerceIn(1, 6),
                    runs = runs,
                )
            } else {
                val numbering = properties?.firstChildElement(NUMBERING_PROPERTIES_TAG)
                val listLevel = when {
                    numbering != null -> numbering
                        .firstChildElement(NUMBERING_LEVEL_TAG)
                        ?.valAttribute()
                        ?.toIntOrNull()
                        ?.coerceIn(0, 8)
                        ?: 0

                    style?.startsWith("List", ignoreCase = true) == true -> 0
                    else -> null
                }
                DocxBlock.Paragraph(runs = runs, listLevel = listLevel)
            }
        }

        private fun parseRuns(container: Element): List<DocxRun> {
            val runs = mutableListOf<DocxRun>()
            container.childElements().forEach { element ->
                when (element.localTag()) {
                    RUN_TAG -> appendRun(element, runs)
                    DRAWING_TAG, PICTURE_TAG -> appendImages(element, runs)
                    RUN_CONTAINER_TAG,
                    SMART_TAG_TAG,
                    SDT_TAG,
                    SDT_CONTENT_TAG,
                    CUSTOM_XML_TAG,
                    HYPERLINK_TAG,
                    TEXT_BOX_TAG,
                    -> runs += parseRuns(element)
                }
            }
            return mergeTextRuns(runs)
        }

        private fun appendRun(run: Element, output: MutableList<DocxRun>) {
            val properties = run.firstChildElement(RUN_PROPERTIES_TAG)
            val bold = properties?.firstChildElement(BOLD_TAG)?.isOn() == true
            val italic = properties?.firstChildElement(ITALIC_TAG)?.isOn() == true
            run.childElements().forEach { element ->
                when (element.localTag()) {
                    TEXT_TAG -> output += DocxRun.Text(element.textContent, bold, italic)
                    TAB_TAG -> output += DocxRun.Text("\t", bold, italic)
                    BREAK_TAG, CARRIAGE_RETURN_TAG -> output += DocxRun.Text("\n", bold, italic)
                    NO_BREAK_HYPHEN_TAG -> output += DocxRun.Text("\u2011", bold, italic)
                    DRAWING_TAG, PICTURE_TAG -> appendImages(element, output)
                }
            }
        }

        private fun appendImages(container: Element, output: MutableList<DocxRun>) {
            val references = buildList {
                container.descendants(BLIP_TAG).forEach { blip ->
                    blip.relationshipReference()?.let(::add)
                }
                container.descendants(IMAGE_DATA_TAG).forEach { image ->
                    image.relationshipReference()?.let(::add)
                }
            }.distinct()
            if (references.isEmpty()) {
                output += DocxRun.UnavailableImage()
                return
            }
            val altText = container.descendants(DESCRIPTION_TAG)
                .firstNotNullOfOrNull { element ->
                    element.getAttribute(DESCRIPTION_ATTRIBUTE)
                        .takeIf(String::isNotBlank)
                        ?: element.getAttribute(TITLE_ATTRIBUTE).takeIf(String::isNotBlank)
                }
            references.forEach { id ->
                output += loadImage(id, altText)
            }
        }

        private fun loadImage(id: String, altText: String?): DocxRun {
            images[id]?.let { return it }
            if (images.size >= MAX_IMAGES) throw DocxTooLarge()
            val relationship = relationships[id]
                ?.takeUnless(Relationship::external)
                ?: return DocxRun.UnavailableImage(altText).also { images[id] = it }
            val path = resolveMediaPath(relationship.target)
                ?: return DocxRun.UnavailableImage(altText).also { images[id] = it }
            val bytes = readEntry(
                zip = zip,
                name = path,
                maxBytes = MAX_IMAGE_BYTES,
                budget = budget,
            ) ?: return DocxRun.UnavailableImage(altText).also { images[id] = it }
            if (!hasRecognizedImageSignature(path, bytes)) {
                return DocxRun.UnavailableImage(altText).also { images[id] = it }
            }
            return DocxRun.Image(
                bytes = bytes,
                name = path.substringAfterLast('/'),
                altText = altText,
            ).also { images[id] = it }
        }

        private fun parseTable(table: Element): DocxBlock.Table {
            val rows = table.childElements(TABLE_ROW_TAG).map { row ->
                DocxTableRow(
                    cells = row.childElements(TABLE_CELL_TAG).map { cell ->
                        DocxTableCell(parseBlocks(cell))
                    },
                )
            }
            blockCount += rows.sumOf { it.cells.size }
            checkBlockBudget(blockCount)
            return DocxBlock.Table(rows)
        }

        private fun checkBlockBudget(count: Int) {
            if (count > MAX_BLOCKS) throw DocxTooLarge()
        }
    }

    private fun rejectUnsafeXml(xml: ByteArray) {
        val value = String(xml, Charsets.ISO_8859_1)
        if (value.contains("<!DOCTYPE", ignoreCase = true) ||
            value.contains("<!ENTITY", ignoreCase = true)
        ) {
            throw InvalidDocx()
        }
    }

    private fun mergeTextRuns(runs: List<DocxRun>): List<DocxRun> {
        val merged = mutableListOf<DocxRun>()
        runs.forEach { run ->
            val previous = merged.lastOrNull()
            if (run is DocxRun.Text && previous is DocxRun.Text &&
                run.bold == previous.bold && run.italic == previous.italic
            ) {
                merged[merged.lastIndex] = previous.copy(value = previous.value + run.value)
            } else if (run !is DocxRun.Text || run.value.isNotEmpty()) {
                merged += run
            }
        }
        return merged
    }

    private fun hasRecognizedImageSignature(path: String, bytes: ByteArray): Boolean {
        val extension = path.substringAfterLast('.', "").lowercase()
        return when (extension) {
            "png" -> bytes.size >= 8 && bytes.copyOfRange(0, 8).contentEquals(PNG_SIGNATURE)
            "jpg", "jpeg" -> bytes.size >= 3 &&
                bytes[0] == 0xFF.toByte() &&
                bytes[1] == 0xD8.toByte() &&
                bytes[2] == 0xFF.toByte()

            "gif" -> bytes.size >= 6 &&
                String(bytes, 0, 6) in setOf("GIF87a", "GIF89a")

            "webp" -> bytes.size >= 12 &&
                String(bytes, 0, 4) == "RIFF" &&
                String(bytes, 8, 4) == "WEBP"

            "bmp" -> bytes.size >= 2 &&
                bytes[0] == 'B'.code.toByte() &&
                bytes[1] == 'M'.code.toByte()

            else -> false
        }
    }

    private fun Element.isOn(): Boolean {
        if (hasAttribute(VALUE_ATTRIBUTE).not()) return true
        return valAttribute().lowercase() !in OFF_VALUES
    }

    private fun Element.valAttribute(): String =
        getAttributeNS(WORD_NAMESPACE, "val").ifBlank { getAttribute(VALUE_ATTRIBUTE) }

    private fun Element.relationshipReference(): String? =
        getAttributeNS(RELATIONSHIPS_NAMESPACE, "embed").takeIf(String::isNotBlank)
            ?: getAttributeNS(RELATIONSHIPS_NAMESPACE, "id").takeIf(String::isNotBlank)
            ?: getAttribute("r:embed").takeIf(String::isNotBlank)
            ?: getAttribute("r:id").takeIf(String::isNotBlank)

    private fun Element.localTag(): String = localName ?: tagName.substringAfter(':')

    private fun Element.childElements(): List<Element> = buildList {
        for (index in 0 until childNodes.length) {
            val element = childNodes.item(index) as? Element ?: continue
            add(element)
        }
    }

    private fun Element.childElements(name: String): List<Element> =
        childElements().filter { it.localTag() == name }

    private fun Element.firstChildElement(name: String): Element? =
        childElements().firstOrNull { it.localTag() == name }

    private fun Element.firstDescendant(name: String): Element? = descendants(name).firstOrNull()

    private fun Element.descendants(name: String): List<Element> = buildList {
        val pending = ArrayDeque<Element>()
        pending += childElements()
        while (pending.isNotEmpty()) {
            val element = pending.removeFirst()
            if (element.localTag() == name) add(element)
            pending += element.childElements()
        }
    }

    private fun resolveMediaPath(target: String): String? {
        if (target.contains('\\') || target.contains('\u0000')) return null
        val trimmed = target.trim()
        if (trimmed.isEmpty() || trimmed.startsWith("http:", ignoreCase = true) ||
            trimmed.startsWith("https:", ignoreCase = true) ||
            trimmed.startsWith("file:", ignoreCase = true)
        ) {
            return null
        }
        val packagePath = if (trimmed.startsWith('/')) {
            trimmed.removePrefix("/")
        } else {
            "word/$trimmed"
        }
        val parts = ArrayDeque<String>()
        packagePath.split('/').forEach { part ->
            when (part) {
                "", "." -> Unit
                ".." -> {
                    if (parts.isEmpty()) return null
                    parts.removeLast()
                }

                else -> parts += part
            }
        }
        val normalized = parts.joinToString("/")
        return normalized.takeIf {
            it.startsWith("word/media/") &&
                it.substringAfterLast('.', "").lowercase() in IMAGE_EXTENSIONS
        }
    }

    private data class Relationship(
        val target: String,
        val external: Boolean,
    )

    private class ZipBudget(private var remaining: Long) {
        fun consume(bytes: Int) {
            remaining -= bytes
            if (remaining < 0) throw DocxTooLarge()
        }
    }

    private class DocxTooLarge : Exception()
    private class InvalidDocx : Exception()

    private const val DOCUMENT_PATH = "word/document.xml"
    private const val RELATIONSHIPS_PATH = "word/_rels/document.xml.rels"
    private const val MAX_RELATIONSHIPS_BYTES = 256 * 1024
    private const val MAX_UNCOMPRESSED_BYTES = 10L * 1024 * 1024
    private const val MAX_IMAGE_BYTES = 2 * 1024 * 1024
    private const val MAX_IMAGES = 12
    private const val MAX_BLOCKS = 10_000
    private const val WORD_NAMESPACE =
        "http://schemas.openxmlformats.org/wordprocessingml/2006/main"
    private const val RELATIONSHIPS_NAMESPACE =
        "http://schemas.openxmlformats.org/officeDocument/2006/relationships"

    private const val BODY_TAG = "body"
    private const val PARAGRAPH_TAG = "p"
    private const val PARAGRAPH_PROPERTIES_TAG = "pPr"
    private const val PARAGRAPH_STYLE_TAG = "pStyle"
    private const val OUTLINE_LEVEL_TAG = "outlineLvl"
    private const val NUMBERING_PROPERTIES_TAG = "numPr"
    private const val NUMBERING_LEVEL_TAG = "ilvl"
    private const val RUN_TAG = "r"
    private const val RUN_PROPERTIES_TAG = "rPr"
    private const val BOLD_TAG = "b"
    private const val ITALIC_TAG = "i"
    private const val TEXT_TAG = "t"
    private const val TAB_TAG = "tab"
    private const val BREAK_TAG = "br"
    private const val CARRIAGE_RETURN_TAG = "cr"
    private const val NO_BREAK_HYPHEN_TAG = "noBreakHyphen"
    private const val DRAWING_TAG = "drawing"
    private const val PICTURE_TAG = "pict"
    private const val BLIP_TAG = "blip"
    private const val IMAGE_DATA_TAG = "imagedata"
    private const val DESCRIPTION_TAG = "docPr"
    private const val RELATIONSHIP_TAG = "Relationship"
    private const val TABLE_TAG = "tbl"
    private const val TABLE_ROW_TAG = "tr"
    private const val TABLE_CELL_TAG = "tc"
    private const val SDT_TAG = "sdt"
    private const val SDT_CONTENT_TAG = "sdtContent"
    private const val CUSTOM_XML_TAG = "customXml"
    private const val RUN_CONTAINER_TAG = "ins"
    private const val SMART_TAG_TAG = "smartTag"
    private const val HYPERLINK_TAG = "hyperlink"
    private const val TEXT_BOX_TAG = "txbxContent"
    private const val VALUE_ATTRIBUTE = "w:val"
    private const val DESCRIPTION_ATTRIBUTE = "descr"
    private const val TITLE_ATTRIBUTE = "title"
    private const val FEATURE_SECURE_PROCESSING =
        "http://javax.xml.XMLConstants/feature/secure-processing"
    private const val ACCESS_EXTERNAL_DTD =
        "http://javax.xml.XMLConstants/property/accessExternalDTD"
    private const val ACCESS_EXTERNAL_SCHEMA =
        "http://javax.xml.XMLConstants/property/accessExternalSchema"
    private const val DISALLOW_DOCTYPE =
        "http://apache.org/xml/features/disallow-doctype-decl"
    private const val EXTERNAL_GENERAL_ENTITIES =
        "http://xml.org/sax/features/external-general-entities"
    private const val EXTERNAL_PARAMETER_ENTITIES =
        "http://xml.org/sax/features/external-parameter-entities"
    private const val LOAD_EXTERNAL_DTD =
        "http://apache.org/xml/features/nonvalidating/load-external-dtd"

    private val HEADING_STYLE = Regex("""(?:heading|h)\s*([1-6])""", RegexOption.IGNORE_CASE)
    private val IMAGE_EXTENSIONS = setOf("png", "jpg", "jpeg", "gif", "webp", "bmp")
    private val OFF_VALUES = setOf("0", "false", "off")
    private val PNG_SIGNATURE =
        byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)
}
