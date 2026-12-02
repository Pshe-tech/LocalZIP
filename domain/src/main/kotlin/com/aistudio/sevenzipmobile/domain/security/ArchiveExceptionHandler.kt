package com.aistudio.sevenzipmobile.domain.security

import com.aistudio.sevenzipmobile.domain.model.ArchiveError
import com.aistudio.sevenzipmobile.domain.model.ArchiveResult
import kotlinx.coroutines.CancellationException
import java.io.EOFException
import java.io.FileNotFoundException
import java.io.IOException
import java.nio.file.AccessDeniedException

class ArchiveDomainException(
    val error: ArchiveError,
    cause: Throwable? = null,
) : RuntimeException(error.technicalDetail ?: error.toString(), cause)

object ArchiveExceptionHandler {

    fun handle(throwable: Throwable): ArchiveError {
        if (throwable is CancellationException) {
            throw throwable
        }
        if (throwable is PathTraversalException) {
            return ArchiveError.PathTraversalDetected(
                offendingPath = throwable.offendingPath,
                technicalDetail = formatDetail(throwable),
            )
        }
        if (throwable is ArchiveDomainException) {
            return throwable.error
        }

        val chain = generateSequence(throwable) { it.cause }.toList()
        val combinedMessage = chain.mapNotNull { it.message }.joinToString(" | ").lowercase()
        val technicalDetail = formatDetail(throwable)

        return when {
            combinedMessage.contains("enospc") ||
                combinedMessage.contains("no space left") ||
                combinedMessage.contains("disk full") ||
                combinedMessage.contains("edquot") ->
                ArchiveError.InsufficientSpace(technicalDetail)

            chain.any { it is SecurityException || it is AccessDeniedException } ||
                combinedMessage.contains("permission denied") ||
                combinedMessage.contains("eacces") ||
                combinedMessage.contains("eperm") ||
                combinedMessage.contains("requires") && combinedMessage.contains("permission") ->
                ArchiveError.AccessDenied(technicalDetail)

            combinedMessage.contains("wrong password") ||
                combinedMessage.contains("invalid password") ||
                combinedMessage.contains("bad password") ||
                (combinedMessage.contains("checksum error") && combinedMessage.contains("password")) ||
                combinedMessage.contains("cannot read encrypted") ->
                ArchiveError.InvalidPassword

            chain.any { it::class.java.simpleName == "PasswordRequiredException" } ||
                combinedMessage.contains("password required") ||
                combinedMessage.contains("password is not set") ||
                combinedMessage.contains("empty or null password") ||
                (combinedMessage.contains("encrypted") && combinedMessage.contains("password")) ->
                ArchiveError.PasswordRequired

            chain.any { it is UnsupportedOperationException } ->
                ArchiveError.UnsupportedOperation(
                    reason = throwable.message ?: "Unsupported operation",
                    technicalDetail = technicalDetail,
                )

            chain.any { it is EOFException } ||
                combinedMessage.contains("corrupt") ||
                combinedMessage.contains("truncated") ||
                combinedMessage.contains("not a zip") ||
                combinedMessage.contains("invalid header") ||
                combinedMessage.contains("bad magic") ||
                combinedMessage.contains("crc") ||
                combinedMessage.contains("unexpected end") ||
                combinedMessage.contains("format") && combinedMessage.contains("invalid") ->
                ArchiveError.CorruptedArchive(
                    detail = throwable.message,
                    technicalDetail = technicalDetail,
                )

            chain.any { it is FileNotFoundException } ->
                ArchiveError.AccessDenied(technicalDetail)

            chain.any { it is IOException } ->
                ArchiveError.CorruptedArchive(
                    detail = throwable.message,
                    technicalDetail = technicalDetail,
                )

            else ->
                ArchiveError.IoFailure(
                    detail = throwable.message,
                    technicalDetail = technicalDetail,
                )
        }
    }

    inline fun <T> runCatchingResult(block: () -> T): ArchiveResult<T> = try {
        ArchiveResult.Success(block())
    } catch (c: CancellationException) {
        throw c
    } catch (t: Throwable) {
        ArchiveResult.Error(handle(t))
    }

    suspend inline fun <T> runSuspendCatchingResult(
        crossinline block: suspend () -> T,
    ): ArchiveResult<T> = try {
        ArchiveResult.Success(block())
    } catch (c: CancellationException) {
        throw c
    } catch (t: Throwable) {
        ArchiveResult.Error(handle(t))
    }

    private fun formatDetail(throwable: Throwable): String {
        val rootCause = generateSequence(throwable) { it.cause }.last()
        val msg = rootCause.message?.takeIf { it.isNotBlank() } ?: throwable.message
        return if (msg.isNullOrBlank()) {
            rootCause::class.java.simpleName
        } else {
            "${rootCause::class.java.simpleName}: $msg"
        }
    }
}
