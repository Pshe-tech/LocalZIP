package com.aistudio.sevenzipmobile.domain.usecase

import com.aistudio.sevenzipmobile.domain.model.ArchiveEntry
import com.aistudio.sevenzipmobile.domain.model.ArchiveMetadata
import com.aistudio.sevenzipmobile.domain.model.ArchiveResult
import com.aistudio.sevenzipmobile.domain.model.BulkDeleteResult
import com.aistudio.sevenzipmobile.domain.model.SafSourceItem
import com.aistudio.sevenzipmobile.domain.repository.ArchiveRepository
import kotlinx.coroutines.flow.Flow
import javax.inject.Inject

class RecentArchivesUseCase @Inject constructor(
    private val repository: ArchiveRepository,
) {
    fun observeRecent(): Flow<List<ArchiveMetadata>> = repository.observeRecentArchives()

    suspend fun inspectAndTrack(uriString: String): ArchiveResult<ArchiveMetadata> {
        val result = repository.inspectArchiveMetadata(uriString)
        if (result is ArchiveResult.Success) {
            repository.addRecentArchive(result.data)
        }
        return result
    }

    suspend fun listContents(
        archiveUri: String,
        password: CharArray? = null,
    ): ArchiveResult<List<ArchiveEntry>> = repository.listContents(archiveUri, password)

    suspend fun removeRecent(uriString: String) {
        repository.removeRecentArchive(uriString)
    }

    suspend fun bulkDelete(
        uriStrings: Set<String>,
        deleteBackingFiles: Boolean,
    ): ArchiveResult<BulkDeleteResult> {
        if (uriStrings.isEmpty()) {
            return ArchiveResult.Success(BulkDeleteResult(0, 0, emptyList()))
        }
        return repository.bulkRemoveRecentArchives(uriStrings, deleteBackingFiles)
    }

    suspend fun resolveSources(uris: List<String>, isTree: Boolean): ArchiveResult<List<SafSourceItem>> =
        repository.resolveSafSources(uris, isTree)
}
