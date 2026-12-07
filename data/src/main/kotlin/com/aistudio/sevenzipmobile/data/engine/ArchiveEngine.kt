package com.aistudio.sevenzipmobile.data.engine

import com.aistudio.sevenzipmobile.domain.model.ArchiveEntry
import com.aistudio.sevenzipmobile.domain.model.ArchiveFormat
import com.aistudio.sevenzipmobile.domain.security.ZipSlipGuard
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption

data class ArchiveInputSource(
    val archiveRelativePath: String,
    val isDirectory: Boolean,
    val sizeBytes: Long,
    val lastModifiedMillis: Long,
    val openStream: () -> InputStream,
)

fun interface ProgressObserver {
    fun onProgress(
        processedBytes: Long,
        totalBytes: Long,
        currentEntry: String,
        completedEntries: Int,
        totalEntries: Int,
    )
}

class StagedOutputStream(
    private val tempFile: File,
    private val onCommit: (File) -> Unit,
) : OutputStream() {
    private val delegate = tempFile.outputStream()
    private var delegateClosed = false
    private var committed = false
    private var aborted = false

    override fun write(b: Int) {
        delegate.write(b)
    }

    override fun write(b: ByteArray) {
        delegate.write(b)
    }

    override fun write(b: ByteArray, off: Int, len: Int) {
        delegate.write(b, off, len)
    }

    override fun flush() {
        if (!delegateClosed) {
            delegate.flush()
        }
    }

    fun abort() {
        aborted = true
        closeDelegateQuietly()
        if (tempFile.exists()) {
            tempFile.delete()
        }
    }

    fun commit() {
        if (aborted || committed) return
        delegate.flush()
        closeDelegateQuietly()
        try {
            onCommit(tempFile)
            committed = true
        } finally {
            if (tempFile.exists()) {
                tempFile.delete()
            }
        }
    }

    override fun close() {
        try {
            if (!aborted && !committed) {
                commit()
            } else {
                closeDelegateQuietly()
            }
        } finally {
            if (tempFile.exists()) {
                tempFile.delete()
            }
        }
    }

    private fun closeDelegateQuietly() {
        if (!delegateClosed) {
            delegateClosed = true
            runCatching { delegate.close() }
        }
    }
}

interface ExtractionTarget {
    fun ensureDirectory(relativePath: String)
    fun openOutputStream(relativePath: String): OutputStream

    fun writeEntry(relativePath: String, writer: (OutputStream) -> Unit) {
        val out = openOutputStream(relativePath)
        var succeeded = false
        try {
            writer(out)
            if (out is StagedOutputStream) {
                out.commit()
            } else {
                out.flush()
            }
            succeeded = true
        } finally {
            if (!succeeded && out is StagedOutputStream) {
                out.abort()
            }
            runCatching { out.close() }
        }
    }
}

class FileExtractionTarget(private val rootDir: File) : ExtractionTarget {
    init {
        if (!rootDir.exists()) {
            rootDir.mkdirs()
        }
    }

    override fun ensureDirectory(relativePath: String) {
        val targetDir = ZipSlipGuard.resolveWithinTarget(rootDir, relativePath)
        if (targetDir.exists()) {
            if (!targetDir.isDirectory) {
                throw IOException("Cannot create directory over existing file: ${targetDir.path}")
            }
            return
        }
        if (!targetDir.mkdirs() && !targetDir.isDirectory) {
            throw IOException("Cannot create directory: ${targetDir.path}")
        }
    }

    override fun openOutputStream(relativePath: String): OutputStream {
        val targetFile = ZipSlipGuard.resolveWithinTarget(rootDir, relativePath)
        val parentDir = targetFile.parentFile ?: rootDir
        if (!parentDir.exists() && !parentDir.mkdirs()) {
            throw IOException("Cannot create parent directory: ${parentDir.path}")
        }
        val tempFile = File.createTempFile(".extract_", ".tmp", parentDir)
        return StagedOutputStream(tempFile) { staged ->
            replaceFileAtomically(staged, targetFile)
        }
    }
}

internal fun replaceFileAtomically(stagedFile: File, targetFile: File) {
    try {
        Files.move(
            stagedFile.toPath(),
            targetFile.toPath(),
            StandardCopyOption.REPLACE_EXISTING,
            StandardCopyOption.ATOMIC_MOVE,
        )
    } catch (_: Exception) {
        try {
            Files.move(
                stagedFile.toPath(),
                targetFile.toPath(),
                StandardCopyOption.REPLACE_EXISTING,
            )
        } catch (_: Exception) {
            stagedFile.copyTo(targetFile, overwrite = true)
            stagedFile.delete()
        }
    }
}

internal inline fun <R> withStagedTempFile(
    targetFile: File,
    prefix: String,
    isCancelled: () -> Boolean,
    block: (File) -> R,
): R {
    val parentDir = targetFile.parentFile?.apply { mkdirs() }
    val tempFile = File.createTempFile(prefix, ".tmp", parentDir)
    try {
        if (tempFile.exists()) {
            tempFile.delete()
        }
        val result = block(tempFile)
        if (isCancelled()) {
            throw InterruptedOperationException()
        }
        replaceFileAtomically(tempFile, targetFile)
        return result
    } finally {
        if (tempFile.exists()) {
            tempFile.delete()
        }
    }
}

internal fun copyStreamWithProgress(
    input: InputStream,
    output: OutputStream,
    bufferSize: Int = 64 * 1024,
    isCancelled: () -> Boolean,
    onChunkCopied: (Long) -> Unit,
) {
    try {
        val buffer = ByteArray(bufferSize)
        while (true) {
            if (isCancelled()) throw InterruptedOperationException()
            val read = input.read(buffer)
            if (read == -1) break
            output.write(buffer, 0, read)
            onChunkCopied(read.toLong())
        }
        output.flush()
    } catch (t: Throwable) {
        if (output is StagedOutputStream) {
            output.abort()
        }
        throw t
    }
}

internal fun drainStreamWithCancellation(
    input: InputStream,
    maxBytes: Long = Long.MAX_VALUE,
    bufferSize: Int = 16 * 1024,
    isCancelled: () -> Boolean = { Thread.currentThread().isInterrupted },
) {
    val buffer = ByteArray(bufferSize)
    var remaining = maxBytes
    while (remaining > 0L) {
        if (isCancelled()) throw InterruptedOperationException()
        val toRead = minOf(buffer.size.toLong(), remaining).toInt()
        val read = input.read(buffer, 0, toRead)
        if (read == -1) break
        remaining -= read.toLong()
    }
}

class InterruptedOperationException : RuntimeException("Archive operation was cancelled")

internal object NoOpOutputStream : OutputStream() {
    override fun write(b: Int) = Unit
    override fun write(b: ByteArray) = Unit
    override fun write(b: ByteArray, off: Int, len: Int) = Unit
}

internal fun matchesArchiveSelection(path: String, selectedPaths: Set<String>?): Boolean =
    selectedPaths == null || selectedPaths.any { sel -> path == sel || path.startsWith("$sel/") }

internal fun isArchiveRootDirectoryEntry(rawPath: String, isDirectory: Boolean): Boolean {
    if (!isDirectory || rawPath.indexOf('\u0000') >= 0) return false
    val normalized = rawPath.replace('\\', '/').trim()
    if (normalized.isEmpty() || normalized.startsWith("//")) return false
    if (normalized.length >= 2 && normalized[1] == ':' && normalized[0].isLetter()) return false
    val segments = normalized.trim('/').split('/')
    return segments.all { it.isEmpty() || it == "." }
}

interface ArchiveFormatEngine {
    fun supports(format: ArchiveFormat): Boolean

    fun listContents(
        archiveFile: File,
        format: ArchiveFormat,
        fileName: String,
        password: CharArray?,
    ): List<ArchiveEntry>

    fun extract(
        archiveFile: File,
        format: ArchiveFormat,
        fileName: String,
        target: ExtractionTarget,
        selectedPaths: Set<String>?,
        password: CharArray?,
        isCancelled: () -> Boolean,
        observer: ProgressObserver,
    ): Int
}
