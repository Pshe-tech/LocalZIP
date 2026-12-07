package com.aistudio.sevenzipmobile.domain.security

import com.aistudio.sevenzipmobile.domain.model.ArchiveError
import com.aistudio.sevenzipmobile.domain.model.ArchiveResult
import kotlinx.coroutines.CancellationException
import java.io.EOFException
import java.io.FileNotFoundException
import java.io.IOException
import java.nio.file.AccessDeniedException
import java.util.zip.DataFormatException
import java.util.zip.ZipError
import java.util.zip.ZipException

class ArchiveDomainException(
    val error: ArchiveError,
    cause: Throwable? = null,
) : RuntimeException(error.technicalDetail ?: error.toString(), cause)

object ArchiveExceptionHandler {

    private val codecPackagePrefixes = listOf(
        "net.lingala.zip4j.",
        "org.apache.commons.compress.",
        "org.tukaani.xz.",
        "net.jpountz.",
        "com.github.luben.zstd.",
        "me.zhanghai.android.libarchive.",
        "java.util.zip.",
    )

    private val spaceTokens = listOf(
        "enospc",
        "edquot",
        "no space left",
        "disk full",
        "not enough space",
        "storage full",
    )

    private val accessTokens = listOf(
        "permission denied",
        "permission denial",
        "access denied",
        "eacces",
        "eperm",
        "erofs",
        "read-only file system",
    )

    private val corruptionTokens = listOf(
        "corrupt",
        "truncated",
        "not a zip",
        "invalid header",
        "bad header",
        "bad magic",
        "crc",
        "checksum",
        "unexpected end",
        "premature end",
        "malformed",
        "damaged",
        "bad block",
        "invalid block",
        "invalid central directory",
    )

    private const val LINUX_EPERM = 1
    private const val LINUX_ENOENT = 2
    private const val LINUX_EIO = 5
    private const val LINUX_ENOMEM = 12
    private const val LINUX_EACCES = 13
    private const val LINUX_EFBIG = 27
    private const val LINUX_ENOSPC = 28
    private const val LINUX_EROFS = 30
    private const val LINUX_EDQUOT = 122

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
        if (throwable is ArchiveQuotaExceededException) {
            return ArchiveError.UnsupportedOperation(
                reason = throwable.reason,
                technicalDetail = throwable.technicalDetail,
            )
        }
        if (throwable is ArchiveDomainException) {
            return throwable.error
        }

        val chain = generateSequence(throwable) { it.cause }.toList()
        chain.firstOrNull { it is CancellationException }?.let { throw it as CancellationException }
        chain.filterIsInstance<PathTraversalException>().firstOrNull()?.let { slip ->
            return ArchiveError.PathTraversalDetected(
                offendingPath = slip.offendingPath,
                technicalDetail = formatDetail(throwable),
            )
        }
        chain.filterIsInstance<ArchiveQuotaExceededException>().firstOrNull()?.let { quota ->
            return ArchiveError.UnsupportedOperation(
                reason = quota.reason,
                technicalDetail = quota.technicalDetail,
            )
        }
        chain.filterIsInstance<ArchiveDomainException>().firstOrNull()?.let { domainEx ->
            return domainEx.error
        }

        val combinedMessage = chain.mapNotNull { it.message }.joinToString(" | ").lowercase()
        val technicalDetail = formatDetail(throwable)
        val errnoCode = extractErrnoCode(chain)

        return when {
            errnoCode == LINUX_ENOSPC ||
                errnoCode == LINUX_EDQUOT ||
                errnoCode == LINUX_EFBIG ||
                spaceTokens.any { combinedMessage.contains(it) } ->
                ArchiveError.InsufficientSpace(technicalDetail)

            chain.any { it is OutOfMemoryError || it::class.java.simpleName == "MemoryLimitException" } ||
                errnoCode == LINUX_ENOMEM ->
                ArchiveError.UnsupportedOperation(
                    reason = "Archive dictionary or stream exceeds available device memory",
                    technicalDetail = technicalDetail,
                )

            chain.any { it is LinkageError } ->
                ArchiveError.UnsupportedOperation(
                    reason = "Native archive codec is unavailable on this device architecture",
                    technicalDetail = technicalDetail,
                )

            errnoCode == LINUX_EACCES ||
                errnoCode == LINUX_EPERM ||
                errnoCode == LINUX_EROFS ||
                errnoCode == LINUX_ENOENT ||
                chain.any { it is SecurityException || it is AccessDeniedException } ||
                accessTokens.any { combinedMessage.contains(it) } ||
                (combinedMessage.contains("requires") && combinedMessage.contains("permission")) ->
                ArchiveError.AccessDenied(technicalDetail)

            isInvalidPasswordMessage(combinedMessage) ->
                ArchiveError.InvalidPassword

            isPasswordRequired(chain, combinedMessage) ->
                ArchiveError.PasswordRequired

            chain.any {
                it is UnsupportedOperationException ||
                    it::class.java.simpleName == "UnsupportedZipFeatureException"
            } ->
                ArchiveError.UnsupportedOperation(
                    reason = throwable.message ?: "Unsupported operation",
                    technicalDetail = technicalDetail,
                )

            isArchiveCorruption(chain, combinedMessage, errnoCode) ->
                ArchiveError.CorruptedArchive(
                    detail = throwable.message,
                    technicalDetail = technicalDetail,
                )

            chain.any { it is FileNotFoundException } ->
                ArchiveError.AccessDenied(technicalDetail)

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

    private fun isInvalidPasswordMessage(combinedMessage: String): Boolean =
        combinedMessage.contains("wrong password") ||
            combinedMessage.contains("invalid password") ||
            combinedMessage.contains("bad password") ||
            combinedMessage.contains("incorrect password") ||
            (combinedMessage.contains("checksum") && combinedMessage.contains("password")) ||
            combinedMessage.contains("cannot read encrypted")

    private fun isPasswordRequired(chain: List<Throwable>, combinedMessage: String): Boolean =
        chain.any { it::class.java.simpleName == "PasswordRequiredException" } ||
            combinedMessage.contains("password required") ||
            combinedMessage.contains("password is not set") ||
            combinedMessage.contains("empty or null password") ||
            (combinedMessage.contains("encrypted") && combinedMessage.contains("password"))

    private fun isArchiveCorruption(
        chain: List<Throwable>,
        combinedMessage: String,
        errnoCode: Int?,
    ): Boolean {
        if (errnoCode == LINUX_EIO) return false
        if (chain.any { it is EOFException || it is ZipException || it is ZipError || it is DataFormatException }) {
            return true
        }
        if (corruptionTokens.any { combinedMessage.contains(it) }) {
            return true
        }
        if (combinedMessage.contains("format") && combinedMessage.contains("invalid")) {
            return true
        }
        return chain.any { cause ->
            val className = cause.javaClass.name
            (cause is IOException || cause is RuntimeException) &&
                codecPackagePrefixes.any { prefix -> className.startsWith(prefix) }
        }
    }

    private fun extractErrnoCode(chain: List<Throwable>): Int? {
        for (cause in chain) {
            if (cause.javaClass.name == "android.system.ErrnoException") {
                val value = runCatching {
                    cause.javaClass.getField("errno").getInt(cause)
                }.getOrNull()
                if (value != null) return value
            }
        }
        return null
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
