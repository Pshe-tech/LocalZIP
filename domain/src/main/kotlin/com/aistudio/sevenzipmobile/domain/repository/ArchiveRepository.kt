package com.aistudio.sevenzipmobile.domain.repository

import com.aistudio.sevenzipmobile.domain.model.ArchiveEntry
import com.aistudio.sevenzipmobile.domain.model.ArchiveFormat
import com.aistudio.sevenzipmobile.domain.model.ArchiveMetadata
import com.aistudio.sevenzipmobile.domain.model.ArchivePreviewContent
import com.aistudio.sevenzipmobile.domain.model.ArchiveResult
import com.aistudio.sevenzipmobile.domain.model.BulkDeleteResult
import com.aistudio.sevenzipmobile.domain.model.OperationProgress
import com.aistudio.sevenzipmobile.domain.model.SafSourceItem
import com.aistudio.sevenzipmobile.domain.preview.PreviewContentClassifier
import kotlinx.coroutines.flow.Flow

interface ArchiveRepository {

    suspend fun listContents(
        archiveUri: String,
        password: CharArray? = null,
    ): ArchiveResult<List<ArchiveEntry>>

    suspend fun prepareEntryPreview(
        archiveUri: String,
        archiveName: String,
        entryPath: String,
        password: CharArray? = null,
        maxTextBytes: Long = PreviewContentClassifier.DEFAULT_MAX_TEXT_PREVIEW_BYTES,
    ): ArchiveResult<ArchivePreviewContent>

    suspend fun releasePreviewCache(cacheToken: String? = null)

    fun createArchive(
        sources: List<SafSourceItem>,
        destinationUri: String,
        destinationName: String,
        format: ArchiveFormat,
        password: CharArray? = null,
    ): Flow<OperationProgress>

    fun extractArchive(
        archiveUri: String,
        archiveName: String,
        destinationTreeUri: String,
        selectedPaths: Set<String>? = null,
        password: CharArray? = null,
    ): Flow<OperationProgress>

    fun addEntries(
        archiveUri: String,
        archiveName: String,
        sources: List<SafSourceItem>,
        password: CharArray? = null,
    ): Flow<OperationProgress>

    fun deleteEntries(
        archiveUri: String,
        archiveName: String,
        entryPaths: Set<String>,
        password: CharArray? = null,
    ): Flow<OperationProgress>

    fun observeRecentArchives(): Flow<List<ArchiveMetadata>>

    suspend fun addRecentArchive(metadata: ArchiveMetadata)

    suspend fun removeRecentArchive(uriString: String)

    suspend fun bulkRemoveRecentArchives(
        uriStrings: Set<String>,
        deleteBackingFiles: Boolean,
    ): ArchiveResult<BulkDeleteResult>

    suspend fun inspectArchiveMetadata(uriString: String): ArchiveResult<ArchiveMetadata>

    suspend fun resolveSafSources(uris: List<String>, isTree: Boolean): ArchiveResult<List<SafSourceItem>>
}
