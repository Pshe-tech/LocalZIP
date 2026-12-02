package com.aistudio.sevenzipmobile.domain.usecase

import com.aistudio.sevenzipmobile.domain.model.ArchiveError
import com.aistudio.sevenzipmobile.domain.model.ArchivePreviewContent
import com.aistudio.sevenzipmobile.domain.model.ArchiveResult
import com.aistudio.sevenzipmobile.domain.preview.PreviewContentClassifier
import com.aistudio.sevenzipmobile.domain.repository.ArchiveRepository
import com.aistudio.sevenzipmobile.domain.security.ArchiveExceptionHandler
import com.aistudio.sevenzipmobile.domain.security.ZipSlipGuard
import javax.inject.Inject

class PreviewArchiveEntryUseCase @Inject constructor(
    private val repository: ArchiveRepository,
) {
    suspend operator fun invoke(
        archiveUri: String,
        archiveName: String,
        entryPath: String,
        isDirectory: Boolean,
        password: CharArray? = null,
        maxTextBytes: Long = PreviewContentClassifier.DEFAULT_MAX_TEXT_PREVIEW_BYTES,
    ): ArchiveResult<ArchivePreviewContent> {
        if (isDirectory) {
            return ArchiveResult.Error(
                ArchiveError.UnsupportedOperation("Cannot preview folder: $entryPath"),
            )
        }
        val safePathResult = ArchiveExceptionHandler.runCatchingResult {
            ZipSlipGuard.sanitizeEntryPath(entryPath)
        }
        val safePath = when (safePathResult) {
            is ArchiveResult.Success -> safePathResult.data
            is ArchiveResult.Error -> return safePathResult
        }
        return repository.prepareEntryPreview(
            archiveUri = archiveUri,
            archiveName = archiveName,
            entryPath = safePath,
            password = password,
            maxTextBytes = maxTextBytes,
        )
    }

    suspend fun release(cacheToken: String? = null) {
        repository.releasePreviewCache(cacheToken)
    }
}
