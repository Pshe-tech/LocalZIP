package com.aistudio.sevenzipmobile.data.engine

import com.aistudio.sevenzipmobile.domain.model.ArchiveEntry
import com.aistudio.sevenzipmobile.domain.model.ArchiveError
import com.aistudio.sevenzipmobile.domain.model.ArchiveFormat
import com.aistudio.sevenzipmobile.domain.security.ArchiveDomainException
import com.aistudio.sevenzipmobile.domain.security.ArchiveExtractionGuard
import com.aistudio.sevenzipmobile.domain.security.ZipSlipGuard
import me.zhanghai.android.libarchive.Archive
import me.zhanghai.android.libarchive.ArchiveEntry as NativeArchiveEntry
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class LibarchiveEngine @Inject constructor() : ArchiveFormatEngine {

    override fun supports(format: ArchiveFormat): Boolean =
        format == ArchiveFormat.ISO || format == ArchiveFormat.CAB

    override fun listContents(
        archiveFile: File,
        format: ArchiveFormat,
        fileName: String,
        password: CharArray?,
    ): List<ArchiveEntry> {
        ensureNonEmptyArchiveFile(archiveFile)
        val guard = ArchiveExtractionGuard.ExtractionSession(compressedArchiveBytes = archiveFile.length())
        return withReadArchive(archiveFile, format) { archive ->
            buildList {
                var entryPtr = Archive.readNextHeader(archive)
                while (entryPtr != 0L) {
                    if (Thread.currentThread().isInterrupted) throw InterruptedOperationException()
                    val parsed = parseNativeHeader(entryPtr)
                    if (parsed != null) {
                        guard.onEntryStarted(parsed.path, if (parsed.isDirectory) 0L else parsed.uncompressedSize)
                        add(parsed)
                    }
                    Archive.readDataSkip(archive)
                    entryPtr = Archive.readNextHeader(archive)
                }
            }
        }
    }

    override fun extract(
        archiveFile: File,
        format: ArchiveFormat,
        fileName: String,
        target: ExtractionTarget,
        selectedPaths: Set<String>?,
        password: CharArray?,
        isCancelled: () -> Boolean,
        observer: ProgressObserver,
    ): Int {
        ensureNonEmptyArchiveFile(archiveFile)
        val entries = listContents(archiveFile, format, fileName, password)
        val totalBytes = entries
            .filter { matchesArchiveSelection(it.path, selectedPaths) && !it.isDirectory }
            .sumOf { it.uncompressedSize.coerceAtLeast(0L) }
        val totalEntries = entries.count { matchesArchiveSelection(it.path, selectedPaths) }

        var processedBytes = 0L
        var completed = 0
        val guard = ArchiveExtractionGuard.ExtractionSession(compressedArchiveBytes = archiveFile.length())

        withReadArchive(archiveFile, format) { archive ->
            val directBuffer = ByteBuffer.allocateDirect(BUFFER_SIZE)
            val transferArray = ByteArray(BUFFER_SIZE)
            var entryPtr = Archive.readNextHeader(archive)
            while (entryPtr != 0L) {
                if (isCancelled()) throw InterruptedOperationException()
                val parsed = parseNativeHeader(entryPtr)
                if (parsed != null && matchesArchiveSelection(parsed.path, selectedPaths)) {
                    guard.onEntryStarted(parsed.path, if (parsed.isDirectory) 0L else parsed.uncompressedSize)
                    if (parsed.isDirectory) {
                        target.ensureDirectory(parsed.path)
                    } else {
                        target.writeEntry(parsed.path) { out ->
                            while (true) {
                                if (isCancelled()) throw InterruptedOperationException()
                                directBuffer.clear()
                                Archive.readData(archive, directBuffer)
                                val bytesRead = directBuffer.position()
                                if (bytesRead <= 0) break
                                guard.onBytesExtracted(bytesRead.toLong())
                                directBuffer.flip()
                                directBuffer.get(transferArray, 0, bytesRead)
                                out.write(transferArray, 0, bytesRead)
                                processedBytes += bytesRead
                                observer.onProgress(
                                    processedBytes,
                                    totalBytes,
                                    parsed.path,
                                    completed,
                                    totalEntries,
                                )
                            }
                            out.flush()
                        }
                    }
                    completed++
                    observer.onProgress(processedBytes, totalBytes, parsed.path, completed, totalEntries)
                } else {
                    Archive.readDataSkip(archive)
                }
                entryPtr = Archive.readNextHeader(archive)
            }
        }
        return completed
    }

    private fun ensureNonEmptyArchiveFile(archiveFile: File) {
        if (!archiveFile.exists() || archiveFile.length() <= 0L) {
            throw ArchiveDomainException(
                ArchiveError.CorruptedArchive("Archive file is empty or missing"),
            )
        }
    }

    private fun parseNativeHeader(entryPtr: Long): ArchiveEntry? {
        if (NativeArchiveEntry.hardlinkIsSet(entryPtr) || NativeArchiveEntry.symlinkUtf8(entryPtr) != null) {
            return null
        }
        val fileType = NativeArchiveEntry.filetype(entryPtr)
        if (NativeArchiveEntry.filetypeIsSet(entryPtr) &&
            fileType != NativeArchiveEntry.AE_IFREG &&
            fileType != NativeArchiveEntry.AE_IFDIR
        ) {
            return null
        }
        val rawPath = NativeArchiveEntry.pathnameUtf8(entryPtr)
            ?: NativeArchiveEntry.pathname(entryPtr)?.toString(Charsets.UTF_8)
            ?: return null
        if (rawPath.isBlank()) return null
        val isDir = fileType == NativeArchiveEntry.AE_IFDIR
        if (isArchiveRootDirectoryEntry(rawPath, isDir)) return null
        val safePath = ZipSlipGuard.sanitizeEntryPath(rawPath)
        val size = if (NativeArchiveEntry.sizeIsSet(entryPtr)) {
            NativeArchiveEntry.size(entryPtr).coerceAtLeast(0L)
        } else {
            0L
        }
        val mtimeMillis = if (NativeArchiveEntry.mtimeIsSet(entryPtr)) {
            NativeArchiveEntry.mtime(entryPtr) * 1000L
        } else {
            0L
        }
        return ArchiveEntry(
            path = safePath,
            name = safePath.substringAfterLast('/'),
            isDirectory = isDir,
            uncompressedSize = size,
            compressedSize = -1L,
            lastModifiedMillis = mtimeMillis,
            isEncrypted = NativeArchiveEntry.isEncrypted(entryPtr),
        )
    }

    private fun <T> withReadArchive(
        archiveFile: File,
        format: ArchiveFormat,
        block: (Long) -> T,
    ): T {
        val archive = try {
            Archive.readNew()
        } catch (e: LinkageError) {
            throw ArchiveDomainException(
                ArchiveError.UnsupportedOperation(
                    reason = "Native archive reader is unavailable on this device ABI",
                    technicalDetail = "${e::class.java.simpleName}: ${e.message}",
                ),
                e,
            )
        }
        if (archive == 0L) {
            throw IOException("Failed to allocate native archive reader")
        }
        try {
            Archive.readSupportFilterAll(archive)
            when (format) {
                ArchiveFormat.ISO -> Archive.readSupportFormatIso9660(archive)
                ArchiveFormat.CAB -> Archive.readSupportFormatCab(archive)
                else -> Archive.readSupportFormatAll(archive)
            }
            Archive.readOpenFileName(
                archive,
                archiveFile.absolutePath.toByteArray(Charsets.UTF_8),
                BUFFER_SIZE.toLong(),
            )
            return block(archive)
        } catch (e: LinkageError) {
            throw ArchiveDomainException(
                ArchiveError.UnsupportedOperation(
                    reason = "Native archive reader failed on this device ABI",
                    technicalDetail = "${e::class.java.simpleName}: ${e.message}",
                ),
                e,
            )
        } finally {
            runCatching { Archive.readClose(archive) }
            runCatching { Archive.readFree(archive) }
        }
    }

    private companion object {
        const val BUFFER_SIZE = 64 * 1024
    }
}
