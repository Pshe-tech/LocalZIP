package com.aistudio.sevenzipmobile.domain.preview

import java.io.File
import java.nio.ByteBuffer
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction

object PreviewContentClassifier {

    const val DEFAULT_MAX_TEXT_PREVIEW_BYTES: Long = 2L * 1024L * 1024L
    private const val SNIFF_BYTES = 8 * 1024

    enum class PreviewKind {
        TEXT,
        IMAGE,
        EXTERNAL_ONLY,
    }

    private val imageExtensions = setOf(
        "png", "jpg", "jpeg", "webp", "gif", "bmp", "heif", "heic",
    )

    private val textExtensions = setOf(
        "txt", "md", "markdown", "log", "json", "xml", "yaml", "yml",
        "csv", "tsv", "ini", "cfg", "conf", "properties", "toml",
        "kt", "kts", "java", "py", "js", "mjs", "cjs", "ts", "tsx", "jsx",
        "c", "cc", "cpp", "cxx", "h", "hpp", "cs", "rs", "go", "rb", "php",
        "swift", "dart", "scala", "groovy", "sh", "bash", "zsh", "bat", "ps1",
        "sql", "html", "htm", "css", "scss", "less", "svg", "gradle", "pro",
        "gitignore", "gitattributes", "env", "diff", "patch", "rtf",
    )

    private val nonTextExtensions = setOf(
        "pdf", "doc", "docx", "xls", "xlsx", "ppt", "pptx", "odt", "ods", "odp",
        "apk", "aab", "dex", "so", "jar", "aar", "class", "exe", "dll", "msi", "dmg",
        "zip", "7z", "tar", "gz", "tgz", "bz2", "xz", "lz4", "zst", "zstd", "iso", "cab", "rar",
        "mp3", "wav", "ogg", "flac", "aac", "m4a", "opus",
        "mp4", "mkv", "avi", "mov", "webm", "3gp",
        "ttf", "otf", "woff", "woff2", "db", "sqlite", "bin", "dat",
    )

    private val mimeTypesByExtension = mapOf(
        "txt" to "text/plain",
        "log" to "text/plain",
        "md" to "text/markdown",
        "markdown" to "text/markdown",
        "json" to "application/json",
        "xml" to "application/xml",
        "yaml" to "text/yaml",
        "yml" to "text/yaml",
        "csv" to "text/csv",
        "html" to "text/html",
        "htm" to "text/html",
        "css" to "text/css",
        "js" to "application/javascript",
        "kt" to "text/plain",
        "java" to "text/plain",
        "py" to "text/plain",
        "sh" to "text/x-shellscript",
        "sql" to "application/sql",
        "svg" to "image/svg+xml",
        "png" to "image/png",
        "jpg" to "image/jpeg",
        "jpeg" to "image/jpeg",
        "webp" to "image/webp",
        "gif" to "image/gif",
        "bmp" to "image/bmp",
        "heif" to "image/heif",
        "heic" to "image/heic",
        "pdf" to "application/pdf",
        "doc" to "application/msword",
        "docx" to "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
        "xls" to "application/vnd.ms-excel",
        "xlsx" to "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
        "ppt" to "application/vnd.ms-powerpoint",
        "pptx" to "application/vnd.openxmlformats-officedocument.presentationml.presentation",
        "apk" to "application/vnd.android.package-archive",
        "mp3" to "audio/mpeg",
        "wav" to "audio/wav",
        "ogg" to "audio/ogg",
        "m4a" to "audio/mp4",
        "mp4" to "video/mp4",
        "mkv" to "video/x-matroska",
        "webm" to "video/webm",
        "zip" to "application/zip",
        "7z" to "application/x-7z-compressed",
    )

    fun detectMimeType(fileName: String, platformMimeLookup: (String) -> String? = { null }): String {
        val ext = extensionOf(fileName)
        if (ext.isEmpty()) return "application/octet-stream"
        return mimeTypesByExtension[ext]
            ?: platformMimeLookup(ext)?.takeIf { it.isNotBlank() }
            ?: "application/octet-stream"
    }

    fun isBinaryOrImageExtension(fileName: String): Boolean {
        val ext = extensionOf(fileName)
        return ext in imageExtensions || ext in nonTextExtensions
    }

    fun classify(fileName: String, file: File): PreviewKind {
        val ext = extensionOf(fileName)
        if (ext in imageExtensions) return PreviewKind.IMAGE
        if (ext in nonTextExtensions) return PreviewKind.EXTERNAL_ONLY

        val header = readHeaderBytes(file)
        if (ext in textExtensions) {
            return if (isLikelyTextBytes(header)) PreviewKind.TEXT else PreviewKind.EXTERNAL_ONLY
        }
        return if (header.isEmpty() || isLikelyTextBytes(header)) {
            PreviewKind.TEXT
        } else {
            PreviewKind.EXTERNAL_ONLY
        }
    }

    fun isLikelyTextBytes(bytes: ByteArray, length: Int = bytes.size): Boolean {
        val limit = length.coerceIn(0, bytes.size)
        if (limit == 0) return true
        if (hasUtf16Bom(bytes, limit)) return true
        var suspiciousControl = 0
        for (i in 0 until limit) {
            val b = bytes[i].toInt() and 0xFF
            if (b == 0x00) return false
            val isControl = b < 0x20 && b != '\t'.code && b != '\n'.code && b != '\r'.code && b != 0x0C
            if (isControl) suspiciousControl++
        }
        return suspiciousControl * 10 <= limit
    }

    data class BoundedTextResult(
        val text: String,
        val isTruncated: Boolean,
        val displayedBytes: Long,
    )

    fun readBoundedUtf8Text(
        file: File,
        maxBytes: Long = DEFAULT_MAX_TEXT_PREVIEW_BYTES,
    ): BoundedTextResult {
        val totalLen = file.length()
        if (totalLen <= 0L) {
            return BoundedTextResult(text = "", isTruncated = false, displayedBytes = 0L)
        }
        val cap = maxBytes.coerceAtLeast(1L)
        val toRead = minOf(totalLen, cap).toInt()
        val buffer = ByteArray(toRead)
        var offset = 0
        file.inputStream().use { input ->
            while (offset < toRead) {
                val read = input.read(buffer, offset, toRead - offset)
                if (read <= 0) break
                offset += read
            }
        }
        val decoded = decodeTextSmart(buffer, offset)
        return BoundedTextResult(
            text = decoded,
            isTruncated = totalLen > cap,
            displayedBytes = offset.toLong(),
        )
    }

    private fun decodeTextSmart(bytes: ByteArray, length: Int): String {
        if (length >= 3 &&
            bytes[0] == 0xEF.toByte() &&
            bytes[1] == 0xBB.toByte() &&
            bytes[2] == 0xBF.toByte()
        ) {
            return decodeReplacing(bytes, 3, length - 3, Charsets.UTF_8)
        }
        if (length >= 2 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xFE.toByte()) {
            val evenLen = (length - 2) and -2
            return decodeReplacing(bytes, 2, evenLen, Charsets.UTF_16LE)
        }
        if (length >= 2 && bytes[0] == 0xFE.toByte() && bytes[1] == 0xFF.toByte()) {
            val evenLen = (length - 2) and -2
            return decodeReplacing(bytes, 2, evenLen, Charsets.UTF_16BE)
        }
        val strictUtf8 = tryStrictUtf8(bytes, length)
        if (strictUtf8 != null) {
            return strictUtf8
        }
        val cp1251 = runCatching { Charset.forName("windows-1251") }.getOrNull()
        if (cp1251 != null) {
            val candidate = String(bytes, 0, length, cp1251)
            if (candidate.count { it in 'а'..'я' || it in 'А'..'Я' || it == 'ё' || it == 'Ё' } * 4 >=
                bytes.take(length).count { (it.toInt() and 0xFF) >= 0x80 }
            ) {
                return candidate
            }
        }
        return decodeReplacing(bytes, 0, length, Charsets.UTF_8)
    }

    private fun tryStrictUtf8(bytes: ByteArray, length: Int): String? {
        val maxTrim = minOf(3, length)
        for (trim in 0..maxTrim) {
            val checkLen = length - trim
            val decoder = Charsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
            val result = runCatching {
                decoder.decode(ByteBuffer.wrap(bytes, 0, checkLen)).toString()
            }.getOrNull()
            if (result != null) return result
        }
        return null
    }

    private fun decodeReplacing(bytes: ByteArray, offset: Int, length: Int, charset: Charset): String {
        if (length <= 0) return ""
        val decoder = charset.newDecoder()
            .onMalformedInput(CodingErrorAction.REPLACE)
            .onUnmappableCharacter(CodingErrorAction.REPLACE)
        return decoder.decode(ByteBuffer.wrap(bytes, offset, length)).toString()
    }

    private fun hasUtf16Bom(bytes: ByteArray, length: Int): Boolean =
        length >= 2 && (
            (bytes[0] == 0xFF.toByte() && bytes[1] == 0xFE.toByte()) ||
                (bytes[0] == 0xFE.toByte() && bytes[1] == 0xFF.toByte())
            )

    private fun readHeaderBytes(file: File): ByteArray {
        val size = minOf(file.length(), SNIFF_BYTES.toLong()).toInt().coerceAtLeast(0)
        if (size == 0) return ByteArray(0)
        val buf = ByteArray(size)
        var offset = 0
        file.inputStream().use { input ->
            while (offset < size) {
                val read = input.read(buf, offset, size - offset)
                if (read <= 0) break
                offset += read
            }
        }
        return if (offset == buf.size) buf else buf.copyOf(offset)
    }

    private fun extensionOf(fileName: String): String =
        fileName.substringAfterLast('/', fileName)
            .substringAfterLast('.', "")
            .lowercase()
}
