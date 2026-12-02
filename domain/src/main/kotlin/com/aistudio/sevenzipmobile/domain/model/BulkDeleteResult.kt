package com.aistudio.sevenzipmobile.domain.model

data class BulkDeleteResult(
    val removedFromListCount: Int,
    val deletedBackingFilesCount: Int,
    val failedBackingUris: List<String> = emptyList(),
)
