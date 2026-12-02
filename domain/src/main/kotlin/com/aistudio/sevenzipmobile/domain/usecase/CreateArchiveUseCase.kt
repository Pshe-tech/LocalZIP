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

class CreateArchiveUseCase @Inject constructor(
    private val repository: ArchiveRepository,
) {
    operator fun invoke(
        sources: List<SafSourceItem>,
        destinationUri: String,
        destinationName: String,
        format: ArchiveFormat,
        password: CharArray? = null,
    ): Flow<OperationProgress> {
        if (!format.canWrite) {
            return flowOf(
                OperationProgress.Failed(
                    operationType = OperationType.CREATE,
                    error = ArchiveError.UnsupportedOperation(
                        "Format ${format.displayName} is read-only",
                    ),
                ),
            )
        }
        if (sources.isEmpty()) {
            return flowOf(
                OperationProgress.Failed(
                    operationType = OperationType.CREATE,
                    error = ArchiveError.IoFailure("No source files selected"),
                ),
            )
        }
        val effectivePassword = if (format.supportsEncryption) password else null
        return repository.createArchive(
            sources = sources,
            destinationUri = destinationUri,
            destinationName = destinationName,
            format = format,
            password = effectivePassword,
        )
    }
}
