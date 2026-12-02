package com.aistudio.sevenzipmobile.domain.repository

import com.aistudio.sevenzipmobile.domain.model.ArchiveFormat
import com.aistudio.sevenzipmobile.domain.model.OperationProgress
import com.aistudio.sevenzipmobile.domain.model.SafSourceItem
import kotlinx.coroutines.flow.Flow

interface BackgroundArchiveScheduler {

    fun enqueueCreateArchive(
        sources: List<SafSourceItem>,
        destinationUri: String,
        destinationName: String,
        format: ArchiveFormat,
        password: CharArray?,
    ): String

    fun enqueueExtractArchive(
        archiveUri: String,
        archiveName: String,
        destinationTreeUri: String,
        selectedPaths: Set<String>?,
        password: CharArray?,
    ): String

    fun enqueueAddEntries(
        archiveUri: String,
        archiveName: String,
        sources: List<SafSourceItem>,
        password: CharArray?,
    ): String

    fun enqueueDeleteEntries(
        archiveUri: String,
        archiveName: String,
        entryPaths: Set<String>,
        password: CharArray?,
    ): String

    fun observeOperation(operationId: String): Flow<OperationProgress>

    fun cancelOperation(operationId: String)
}
