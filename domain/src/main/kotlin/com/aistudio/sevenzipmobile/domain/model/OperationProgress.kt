package com.aistudio.sevenzipmobile.domain.model

sealed class ArchiveError {
    open val technicalDetail: String? = null

    data class CorruptedArchive(
        val detail: String? = null,
        override val technicalDetail: String? = detail,
        val possibleWrongPassword: Boolean = false,
    ) : ArchiveError()

    data object PasswordRequired : ArchiveError()

    data object InvalidPassword : ArchiveError()

    data class InsufficientSpace(
        override val technicalDetail: String? = null,
    ) : ArchiveError()

    data class AccessDenied(
        override val technicalDetail: String? = null,
    ) : ArchiveError()

    data class PathTraversalDetected(
        val offendingPath: String,
        override val technicalDetail: String? = offendingPath,
    ) : ArchiveError()

    data class UnsupportedFormat(
        val formatName: String,
        override val technicalDetail: String? = formatName,
    ) : ArchiveError()

    data class UnsupportedOperation(
        val reason: String,
        override val technicalDetail: String? = reason,
    ) : ArchiveError()

    data class IoFailure(
        val detail: String? = null,
        override val technicalDetail: String? = detail,
    ) : ArchiveError()
}

enum class OperationType {
    CREATE,
    EXTRACT,
    ADD_ENTRIES,
    DELETE_ENTRIES,
}

sealed class OperationProgress {
    data object Idle : OperationProgress()

    data class Running(
        val operationType: OperationType,
        val processedBytes: Long,
        val totalBytes: Long,
        val currentEntry: String,
        val completedEntries: Int,
        val totalEntries: Int,
    ) : OperationProgress() {
        val fraction: Float
            get() = when {
                totalBytes > 0L -> (processedBytes.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f)
                totalEntries > 0 -> (completedEntries.toFloat() / totalEntries.toFloat()).coerceIn(0f, 1f)
                else -> 0f
            }
    }

    data class Succeeded(
        val operationType: OperationType,
        val outputName: String,
        val processedEntries: Int,
    ) : OperationProgress()

    data object Cancelled : OperationProgress()

    data class Failed(
        val operationType: OperationType,
        val error: ArchiveError,
    ) : OperationProgress()
}
