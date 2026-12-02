package com.aistudio.sevenzipmobile.data.engine

import com.aistudio.sevenzipmobile.domain.model.ArchiveEntry
import com.aistudio.sevenzipmobile.domain.model.ArchiveFormat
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
        return withReadArchive(archiveFile, format) { archive ->
            buildList {
                var entryPtr = Archive.readNextHeader(archive)
                while (entryPtr != 0L) {
                    val rawPath = NativeArchiveEntry.pathnameUtf8(entryPtr)
                        ?: NativeArchiveEntry.pathname(entryPtr)?.toString(Charsets.UTF_8)
                        ?: ""
                    if (rawPath.isNotBlank()) {
                        val isDir = NativeArchiveEntry.filetype(entryPtr) == NativeArchiveEntry.AE_IFDIR
                        if (!isArchiveRootDirectoryEntry(rawPath, isDir)) {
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
                            add(
                                ArchiveEntry(
                                    path = safePath,
                                    name = safePath.substringAfterLast('/'),
                                    isDirectory = isDir,
                                    uncompressedSize = size,
                                    compressedSize = -1L,
                                    lastModifiedMillis = mtimeMillis,
                                    isEncrypted = NativeArchiveEntry.isEncrypted(entryPtr),
                                ),
                            )
                        }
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
        val entries = listContents(archiveFile, format, fileName, password)
        val totalBytes = entries
            .filter { matchesArchiveSelection(it.path, selectedPaths) && !it.isDirectory }
            .sumOf { it.uncompressedSize.coerceAtLeast(0L) }
        val totalEntries = entries.count { matchesArchiveSelection(it.path, selectedPaths) }

        var processedBytes = 0L
        var completed = 0

        withReadArchive(archiveFile, format) { archive ->
            val directBuffer = ByteBuffer.allocateDirect(BUFFER_SIZE)
            val transferArray = ByteArray(BUFFER_SIZE)
            var entryPtr = Archive.readNextHeader(archive)
            while (entryPtr != 0L) {
                if (isCancelled()) throw InterruptedOperationException()
                val rawPath = NativeArchiveEntry.pathnameUtf8(entryPtr)
                    ?: NativeArchiveEntry.pathname(entryPtr)?.toString(Charsets.UTF_8)
                    ?: ""
                val isDir = NativeArchiveEntry.filetype(entryPtr) == NativeArchiveEntry.AE_IFDIR
                if (rawPath.isNotBlank() && !isArchiveRootDirectoryEntry(rawPath, isDir)) {
                    val safePath = ZipSlipGuard.sanitizeEntryPath(rawPath)
                    if (matchesArchiveSelection(safePath, selectedPaths)) {
                        if (isDir) {
                            target.ensureDirectory(safePath)
                        } else {
                            target.writeEntry(safePath) { out ->
                                while (true) {
                                    if (isCancelled()) throw InterruptedOperationException()
                                    directBuffer.clear()
                                    Archive.readData(archive, directBuffer)
                                    val bytesRead = directBuffer.position()
                                    if (bytesRead <= 0) break
                                    directBuffer.flip()
                                    directBuffer.get(transferArray, 0, bytesRead)
                                    out.write(transferArray, 0, bytesRead)
                                    processedBytes += bytesRead
                                    observer.onProgress(
                                        processedBytes,
                                        totalBytes,
                                        safePath,
                                        completed,
                                        totalEntries,
                                    )
                                }
                                out.flush()
                            }
                        }
                        completed++
                        observer.onProgress(processedBytes, totalBytes, safePath, completed, totalEntries)
                    } else {
                        Archive.readDataSkip(archive)
                    }
                } else {
                    Archive.readDataSkip(archive)
                }
                entryPtr = Archive.readNextHeader(archive)
            }
        }
        return completed
    }

    private fun <T> withReadArchive(
        archiveFile: File,
        format: ArchiveFormat,
        block: (Long) -> T,
    ): T {
        val archive = Archive.readNew()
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
        } finally {
            runCatching { Archive.readClose(archive) }
            runCatching { Archive.readFree(archive) }
        }
    }

    private companion object {
        const val BUFFER_SIZE = 64 * 1024
    }
}
