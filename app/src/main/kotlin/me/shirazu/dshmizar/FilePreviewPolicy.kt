package me.shirazu.dshmizar

import android.webkit.MimeTypeMap

enum class FilePreviewKind {
    MARKDOWN,
    TEXT,
    IMAGE,
    PDF,
    DOCX,
    OTHER,
}

/**
 * One classifier for delivered files, body links and the share copy.
 *
 * File extensions choose the internal renderer. The host's preview hint is useful
 * context, but a client and a host can disagree about a new format, so the phone
 * makes its own decision from the same name every entry point sees.
 */
internal object FilePreviewPolicy {
    const val MAX_SOURCE_BYTES = 64L * 1024 * 1024
    const val MAX_TEXT_PREVIEW_BYTES = 256 * 1024
    const val MAX_DOCX_XML_BYTES = 2 * 1024 * 1024
    const val MAX_DOCX_TEXT_CHARS = 500_000
    const val MAX_PDF_LOADED_PAGES = 3
    const val MAX_PDF_PIXELS = 8_000_000L

    fun kindOf(name: String): FilePreviewKind {
        val extension = name.substringAfterLast('.', "").lowercase()
        return when (extension) {
            "md", "markdown" -> FilePreviewKind.MARKDOWN
            "txt", "log", "json", "yaml", "yml", "toml", "ini", "csv",
            "kt", "kts", "java", "py", "ts", "tsx", "js", "jsx", "css", "html", "xml",
            "sh", "bat", "ps1", "sql", "gradle", "properties",
            -> FilePreviewKind.TEXT
            "png", "jpg", "jpeg", "webp", "gif", "bmp" -> FilePreviewKind.IMAGE
            "pdf" -> FilePreviewKind.PDF
            "docx" -> FilePreviewKind.DOCX
            else -> FilePreviewKind.OTHER
        }
    }

    fun isSupported(name: String): Boolean = kindOf(name) != FilePreviewKind.OTHER

    fun isLocalFileLink(target: String): Boolean {
        val value = target.trim()
        if (value.isEmpty() || value.startsWith("#")) return false
        if (value.startsWith("file:", ignoreCase = true)) return true
        val scheme = value.substringBefore(':', missingDelimiterValue = "")
        return scheme.isEmpty()
    }

    fun localPath(target: String): String {
        val value = target.trim().substringBefore('#').substringBefore('?')
        val withoutScheme = if (value.startsWith("file:", ignoreCase = true)) {
            value.substringAfter("file:", "")
        } else {
            value
        }
        return runCatching {
            java.net.URLDecoder.decode(withoutScheme.replace("+", "%2B"), Charsets.UTF_8.name())
        }.getOrDefault(withoutScheme).removePrefix("//")
    }

    fun fileName(target: String): String =
        localPath(target).trimEnd('/', '\\').substringAfterLast('/').substringAfterLast('\\')
            .ifBlank { "file" }

    fun safeShareName(name: String): String {
        val cleaned = name
            .substringAfterLast('/')
            .substringAfterLast('\\')
            .map { character ->
                if (character.isISOControl() || character in "\\/:*?\"<>|") '_' else character
            }
            .joinToString("")
            .trim()
            .trim('.')
        return cleaned.ifBlank { "file" }.take(160)
    }

    fun mediaType(name: String): String {
        val extension = name.substringAfterLast('.', "").lowercase()
        val known = when (extension) {
            "md", "markdown" -> "text/markdown"
            "txt", "log" -> "text/plain"
            "json" -> "application/json"
            "pdf" -> "application/pdf"
            "docx" -> "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
            "png" -> "image/png"
            "jpg", "jpeg" -> "image/jpeg"
            "webp" -> "image/webp"
            "gif" -> "image/gif"
            else -> null
        }
        return known
            ?: MimeTypeMap.getSingleton().getMimeTypeFromExtension(extension)
            ?: "application/octet-stream"
    }
}
