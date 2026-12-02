package com.aistudio.sevenzipmobile.domain.model

data class ArchiveEntry(
    val path: String,
    val name: String,
    val isDirectory: Boolean,
    val uncompressedSize: Long,
    val compressedSize: Long,
    val lastModifiedMillis: Long,
    val isEncrypted: Boolean = false,
    val isHeaderEncrypted: Boolean = false,
)

data class ArchiveMetadata(
    val uriString: String,
    val displayName: String,
    val sizeBytes: Long,
    val format: ArchiveFormat,
    val lastOpenedMillis: Long,
    val entryCount: Int? = null,
)

data class SafSourceItem(
    val uriString: String,
    val displayName: String,
    val isDirectory: Boolean,
    val sizeBytes: Long = 0L,
)
