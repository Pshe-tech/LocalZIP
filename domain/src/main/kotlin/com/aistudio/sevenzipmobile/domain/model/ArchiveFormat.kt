package com.aistudio.sevenzipmobile.domain.model

enum class ArchiveFormat(
    val displayName: String,
    val primaryExtension: String,
    val extensions: List<String>,
    val mimeType: String,
    val canRead: Boolean,
    val canWrite: Boolean,
    val canModifyEntries: Boolean,
    val supportsEncryption: Boolean,
    val isMultiFileContainer: Boolean,
) {
    ZIP(
        displayName = "ZIP",
        primaryExtension = "zip",
        extensions = listOf("zip"),
        mimeType = "application/zip",
        canRead = true,
        canWrite = true,
        canModifyEntries = true,
        supportsEncryption = true,
        isMultiFileContainer = true,
    ),
    SEVEN_Z(
        displayName = "7Z",
        primaryExtension = "7z",
        extensions = listOf("7z"),
        mimeType = "application/x-7z-compressed",
        canRead = true,
        canWrite = true,
        canModifyEntries = true,
        supportsEncryption = true,
        isMultiFileContainer = true,
    ),
    TAR(
        displayName = "TAR",
        primaryExtension = "tar",
        extensions = listOf("tar"),
        mimeType = "application/x-tar",
        canRead = true,
        canWrite = true,
        canModifyEntries = true,
        supportsEncryption = false,
        isMultiFileContainer = true,
    ),
    GZIP(
        displayName = "GZ",
        primaryExtension = "gz",
        extensions = listOf("tar.gz", "tgz", "gz"),
        mimeType = "application/gzip",
        canRead = true,
        canWrite = true,
        canModifyEntries = false,
        supportsEncryption = false,
        isMultiFileContainer = false,
    ),
    BZIP2(
        displayName = "BZ2",
        primaryExtension = "bz2",
        extensions = listOf("tar.bz2", "tbz2", "bz2"),
        mimeType = "application/x-bzip2",
        canRead = true,
        canWrite = true,
        canModifyEntries = false,
        supportsEncryption = false,
        isMultiFileContainer = false,
    ),
    XZ(
        displayName = "XZ",
        primaryExtension = "xz",
        extensions = listOf("tar.xz", "txz", "xz"),
        mimeType = "application/x-xz",
        canRead = true,
        canWrite = true,
        canModifyEntries = false,
        supportsEncryption = false,
        isMultiFileContainer = false,
    ),
    LZ4(
        displayName = "LZ4",
        primaryExtension = "lz4",
        extensions = listOf("tar.lz4", "lz4"),
        mimeType = "application/x-lz4",
        canRead = true,
        canWrite = true,
        canModifyEntries = false,
        supportsEncryption = false,
        isMultiFileContainer = false,
    ),
    ZSTD(
        displayName = "ZSTD",
        primaryExtension = "zst",
        extensions = listOf("tar.zst", "tar.zstd", "tzst", "zst", "zstd"),
        mimeType = "application/zstd",
        canRead = true,
        canWrite = true,
        canModifyEntries = false,
        supportsEncryption = false,
        isMultiFileContainer = false,
    ),
    ISO(
        displayName = "ISO",
        primaryExtension = "iso",
        extensions = listOf("iso"),
        mimeType = "application/x-iso9660-image",
        canRead = true,
        canWrite = false,
        canModifyEntries = false,
        supportsEncryption = false,
        isMultiFileContainer = true,
    ),
    CAB(
        displayName = "CAB",
        primaryExtension = "cab",
        extensions = listOf("cab"),
        mimeType = "application/vnd.ms-cab-compressed",
        canRead = true,
        canWrite = false,
        canModifyEntries = false,
        supportsEncryption = false,
        isMultiFileContainer = true,
    );

    companion object {
        val writableFormats: List<ArchiveFormat>
            get() = entries.filter { it.canWrite }

        fun fromFileName(fileName: String): ArchiveFormat? {
            val lower = fileName.trim().lowercase()
            return entries.firstOrNull { format ->
                format.extensions.any { ext -> lower.endsWith(".$ext") }
            }
        }

        fun isCompoundTar(fileName: String): Boolean {
            val lower = fileName.trim().lowercase()
            return lower.endsWith(".tar.gz") ||
                lower.endsWith(".tgz") ||
                lower.endsWith(".tar.bz2") ||
                lower.endsWith(".tbz2") ||
                lower.endsWith(".tar.xz") ||
                lower.endsWith(".txz") ||
                lower.endsWith(".tar.lz4") ||
                lower.endsWith(".tar.zst") ||
                lower.endsWith(".tar.zstd") ||
                lower.endsWith(".tzst")
        }
    }
}
