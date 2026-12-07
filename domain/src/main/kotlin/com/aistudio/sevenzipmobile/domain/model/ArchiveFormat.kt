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
        const val MAX_SIGNATURE_SNIFF_BYTES: Int = 36_870

        private val compoundTarExtensions = listOf(
            ".tar.gz",
            ".tgz",
            ".tar.bz2",
            ".tbz2",
            ".tar.xz",
            ".txz",
            ".tar.lz4",
            ".tar.zst",
            ".tar.zstd",
            ".tzst",
        )

        private val isoSignatureOffsets = intArrayOf(0x8001, 0x8801, 0x9001)

        val writableFormats: List<ArchiveFormat>
            get() = entries.filter { it.canWrite }

        fun fromFileName(fileName: String): ArchiveFormat? {
            val lower = fileName.trim().lowercase()
            if (lower.isEmpty()) return null
            return entries.firstOrNull { format ->
                format.extensions.any { ext -> lower.endsWith(".$ext") }
            }
        }

        fun fromMimeType(mimeType: String?): ArchiveFormat? = when (mimeType?.trim()?.lowercase()) {
            "application/zip",
            "application/x-zip",
            "application/x-zip-compressed",
            "multipart/x-zip" -> ZIP
            "application/x-7z-compressed" -> SEVEN_Z
            "application/x-tar",
            "application/tar" -> TAR
            "application/gzip",
            "application/x-gzip",
            "application/x-gtar",
            "application/x-tgz",
            "application/x-compressed-tar" -> GZIP
            "application/x-bzip2",
            "application/x-bzip",
            "application/bzip2",
            "application/x-bzip-compressed-tar" -> BZIP2
            "application/x-xz",
            "application/x-xz-compressed-tar" -> XZ
            "application/x-lz4",
            "application/lz4" -> LZ4
            "application/zstd",
            "application/x-zstd" -> ZSTD
            "application/x-iso9660-image",
            "application/x-cd-image" -> ISO
            "application/vnd.ms-cab-compressed",
            "application/x-cab" -> CAB
            else -> null
        }

        fun preferredExtensionForMimeType(mimeType: String?, format: ArchiveFormat): String =
            when (mimeType?.trim()?.lowercase()) {
                "application/x-tgz",
                "application/x-gtar",
                "application/x-compressed-tar" -> "tar.gz"
                "application/x-bzip-compressed-tar" -> "tar.bz2"
                "application/x-xz-compressed-tar" -> "tar.xz"
                else -> format.primaryExtension
            }

        fun isCompoundTar(fileName: String): Boolean {
            val lower = fileName.trim().lowercase()
            return compoundTarExtensions.any { lower.endsWith(it) }
        }

        fun hasTarUstarSignature(bytes: ByteArray, length: Int = bytes.size): Boolean {
            val limit = length.coerceAtMost(bytes.size)
            if (limit < 262) return false
            return bytes[257] == 0x75.toByte() &&
                bytes[258] == 0x73.toByte() &&
                bytes[259] == 0x74.toByte() &&
                bytes[260] == 0x61.toByte() &&
                bytes[261] == 0x72.toByte()
        }

        fun detectByHeader(bytes: ByteArray, length: Int = bytes.size): ArchiveFormat? {
            val limit = length.coerceIn(0, bytes.size)
            if (limit < 2) return null

            if (limit >= 4 &&
                bytes[0] == 0x50.toByte() &&
                bytes[1] == 0x4B.toByte() &&
                (
                    (bytes[2] == 0x03.toByte() && bytes[3] == 0x04.toByte()) ||
                        (bytes[2] == 0x05.toByte() && bytes[3] == 0x06.toByte()) ||
                        (bytes[2] == 0x07.toByte() && bytes[3] == 0x08.toByte())
                    )
            ) {
                return ZIP
            }

            if (limit >= 6 &&
                bytes[0] == 0x37.toByte() &&
                bytes[1] == 0x7A.toByte() &&
                bytes[2] == 0xBC.toByte() &&
                bytes[3] == 0xAF.toByte() &&
                bytes[4] == 0x27.toByte() &&
                bytes[5] == 0x1C.toByte()
            ) {
                return SEVEN_Z
            }

            if (limit >= 6 &&
                bytes[0] == 0xFD.toByte() &&
                bytes[1] == 0x37.toByte() &&
                bytes[2] == 0x7A.toByte() &&
                bytes[3] == 0x58.toByte() &&
                bytes[4] == 0x5A.toByte() &&
                bytes[5] == 0x00.toByte()
            ) {
                return XZ
            }

            if (limit >= 4 &&
                bytes[0] == 0x28.toByte() &&
                bytes[1] == 0xB5.toByte() &&
                bytes[2] == 0x2F.toByte() &&
                bytes[3] == 0xFD.toByte()
            ) {
                return ZSTD
            }

            if (limit >= 4 &&
                (
                    (bytes[0] == 0x04.toByte() && bytes[1] == 0x22.toByte() && bytes[2] == 0x4D.toByte() && bytes[3] == 0x18.toByte()) ||
                        (bytes[0] == 0x02.toByte() && bytes[1] == 0x21.toByte() && bytes[2] == 0x4C.toByte() && bytes[3] == 0x18.toByte())
                    )
            ) {
                return LZ4
            }

            if (limit >= 4 &&
                bytes[0] == 0x4D.toByte() &&
                bytes[1] == 0x53.toByte() &&
                bytes[2] == 0x43.toByte() &&
                bytes[3] == 0x46.toByte()
            ) {
                return CAB
            }

            if (limit >= 3 &&
                bytes[0] == 0x42.toByte() &&
                bytes[1] == 0x5A.toByte() &&
                bytes[2] == 0x68.toByte() &&
                (limit < 4 || bytes[3].toInt().toChar() in '1'..'9')
            ) {
                return BZIP2
            }

            if (bytes[0] == 0x1F.toByte() && bytes[1] == 0x8B.toByte()) {
                return GZIP
            }

            if (hasTarUstarSignature(bytes, limit)) {
                return TAR
            }

            for (offset in isoSignatureOffsets) {
                if (limit >= offset + 5 &&
                    bytes[offset] == 0x43.toByte() &&
                    bytes[offset + 1] == 0x44.toByte() &&
                    bytes[offset + 2] == 0x30.toByte() &&
                    bytes[offset + 3] == 0x30.toByte() &&
                    bytes[offset + 4] == 0x31.toByte()
                ) {
                    return ISO
                }
            }

            return null
        }
    }
}
