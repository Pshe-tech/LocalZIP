package com.aistudio.sevenzipmobile.domain.model

sealed interface ArchivePreviewContent {
    val entryPath: String
    val fileName: String
    val mimeType: String
    val totalBytes: Long
    val contentUriString: String
    val cacheToken: String

    data class Text(
        override val entryPath: String,
        override val fileName: String,
        override val mimeType: String,
        override val totalBytes: Long,
        override val contentUriString: String,
        override val cacheToken: String,
        val text: String,
        val isTruncated: Boolean,
        val displayedBytes: Long,
    ) : ArchivePreviewContent

    data class Image(
        override val entryPath: String,
        override val fileName: String,
        override val mimeType: String,
        override val totalBytes: Long,
        override val contentUriString: String,
        override val cacheToken: String,
        val cachedFilePath: String,
    ) : ArchivePreviewContent

    data class ExternalOnly(
        override val entryPath: String,
        override val fileName: String,
        override val mimeType: String,
        override val totalBytes: Long,
        override val contentUriString: String,
        override val cacheToken: String,
    ) : ArchivePreviewContent
}
