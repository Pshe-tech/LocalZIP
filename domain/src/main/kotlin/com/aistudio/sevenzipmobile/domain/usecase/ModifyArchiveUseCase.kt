package com.aistudio.sevenzipmobile.domain.usecase

import com.aistudio.sevenzipmobile.domain.model.ArchiveError
import com.aistudio.sevenzipmobile.domain.model.ArchiveFormat
import com.aistudio.sevenzipmobile.domain.model.OperationProgress
import com.aistudio.sevenzipmobile.domain.model.OperationType
import com.aistudio.sevenzipmobile.domain.model.SafSourceItem
import com.aistudio.sevenzipmobile.domain.repository.ArchiveRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import javax.inject.Inject

class ModifyArchiveUseCase @Inject constructor(
    private val repository: ArchiveRepository,
) {
    fun addEntries(
        archiveUri: String,
        archiveName: String,
        format: ArchiveFormat,
        sources: List<SafSourceItem>,
        password: CharArray? = null,
    ): Flow<OperationProgress> {
        if (!format.canModifyEntries) {
            return flowOf(
                OperationProgress.Failed(
                    operationType = OperationType.ADD_ENTRIES,
                    error = ArchiveError.UnsupportedOperation(
                        "Adding entries is only supported for ZIP, 7Z, and TAR",
                    ),
                ),
            )
        }
        return repository.addEntries(archiveUri, archiveName, sources, password)
    }

    fun deleteEntries(
        archiveUri: String,
        archiveName: String,
        format: ArchiveFormat,
        entryPaths: Set<String>,
        password: CharArray? = null,
    ): Flow<OperationProgress> {
        if (!format.canModifyEntries) {
            return flowOf(
                OperationProgress.Failed(
                    operationType = OperationType.DELETE_ENTRIES,
                    error = ArchiveError.UnsupportedOperation(
                        "Deleting entries is only supported for ZIP, 7Z, and TAR",
                    ),
                ),
            )
        }
        if (entryPaths.isEmpty()) {
            return flowOf(
                OperationProgress.Failed(
                    operationType = OperationType.DELETE_ENTRIES,
                    error = ArchiveError.IoFailure("No entries selected for deletion"),
                ),
            )
        }
        return repository.deleteEntries(archiveUri, archiveName, entryPaths, password)
    }
}
