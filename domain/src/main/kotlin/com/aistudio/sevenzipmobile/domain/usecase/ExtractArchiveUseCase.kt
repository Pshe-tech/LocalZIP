package com.aistudio.sevenzipmobile.domain.usecase

import com.aistudio.sevenzipmobile.domain.model.OperationProgress
import com.aistudio.sevenzipmobile.domain.repository.ArchiveRepository
import kotlinx.coroutines.flow.Flow
import javax.inject.Inject

class ExtractArchiveUseCase @Inject constructor(
    private val repository: ArchiveRepository,
) {
    operator fun invoke(
        archiveUri: String,
        archiveName: String,
        destinationTreeUri: String,
        selectedPaths: Set<String>? = null,
        password: CharArray? = null,
    ): Flow<OperationProgress> = repository.extractArchive(
        archiveUri = archiveUri,
        archiveName = archiveName,
        destinationTreeUri = destinationTreeUri,
        selectedPaths = selectedPaths,
        password = password,
    )
}
