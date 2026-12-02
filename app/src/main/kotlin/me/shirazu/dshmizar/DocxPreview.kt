package me.shirazu.dshmizar

import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipFile

internal sealed interface DocxPreviewResult {
    data class Text(val value: String) : DocxPreviewResult
    data object Invalid : DocxPreviewResult
    data object TooLarge : DocxPreviewResult
}

/**
 * A narrowly bounded, read-only DOCX text renderer.
 *
 * Only `word/document.xml` is read. The compressed stream, its uncompressed entry
 * and the resulting text each have a fixed ceiling. The package never follows an
 * external relationship and never hands the document to a WebView or a third-party
 * renderer.
 */
internal object DocxPreview {
    fun render(file: File): DocxPreviewResult {
        ZipFile(file).use { zip ->
            val entry = zip.getEntry("word/document.xml") ?: return DocxPreviewResult.Invalid
            if (entry.size > FilePreviewPolicy.MAX_DOCX_XML_BYTES) {
                return DocxPreviewResult.TooLarge
            }
            val output = ByteArrayOutputStream()
            val buffer = ByteArray(16 * 1024)
            var total = 0
            zip.getInputStream(entry).use { input ->
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    total += read
                    if (total > FilePreviewPolicy.MAX_DOCX_XML_BYTES) {
                        return DocxPreviewResult.TooLarge
                    }
                    output.write(buffer, 0, read)
                }
            }
            val text = xmlText(output.toString(Charsets.UTF_8.name()))
            if (text.length > FilePreviewPolicy.MAX_DOCX_TEXT_CHARS) {
                return DocxPreviewResult.TooLarge
            }
            return DocxPreviewResult.Text(text)
        }
    }

    private fun xmlText(xml: String): String {
        val withBreaks = xml
            .replace(PARAGRAPH_END, "\n")
            .replace(TAB, "\t")
            .replace(LINE_BREAK, "\n")
        val text = TAG.replace(withBreaks, "")
        return decodeEntities(text)
            .lineSequence()
            .map(String::trim)
            .filter(String::isNotEmpty)
            .joinToString("\n")
    }

    private fun decodeEntities(value: String): String {
        val numeric = NUMERIC_ENTITY.replace(value) { match ->
            val raw = match.groupValues[1]
            val codePoint = when {
                raw.startsWith("x", ignoreCase = true) -> raw.drop(1).toIntOrNull(16)
                else -> raw.toIntOrNull()
            }
            codePoint?.takeIf { Character.isValidCodePoint(it) }?.let(::String)
                ?: match.value
        }
        return numeric
            .replace("&quot;", "\"")
            .replace("&apos;", "'")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&amp;", "&")
    }

    private fun String(codePoint: Int): String = String(Character.toChars(codePoint))

    private val PARAGRAPH_END = Regex("</w:p\\s*>", RegexOption.IGNORE_CASE)
    private val TAB = Regex("<w:tab\\s*/>", RegexOption.IGNORE_CASE)
    private val LINE_BREAK = Regex("<w:br\\s*/>", RegexOption.IGNORE_CASE)
    private val TAG = Regex("<[^>]+>")
    private val NUMERIC_ENTITY = Regex("&#(x[0-9a-fA-F]+|[0-9]+);")
}
