package com.aistudio.sevenzipmobile.domain.usecase

import com.aistudio.sevenzipmobile.domain.model.ArchiveEntry
import com.aistudio.sevenzipmobile.domain.model.ArchiveResult
import com.aistudio.sevenzipmobile.domain.repository.ArchiveRepository
import javax.inject.Inject

class ListArchiveContentsUseCase @Inject constructor(
    private val repository: ArchiveRepository,
) {
    suspend operator fun invoke(
        archiveUri: String,
        password: CharArray? = null,
    ): ArchiveResult<List<ArchiveEntry>> = repository.listContents(archiveUri, password)
}
