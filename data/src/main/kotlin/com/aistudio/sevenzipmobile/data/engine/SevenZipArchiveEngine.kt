package com.aistudio.sevenzipmobile.data.engine

import com.aistudio.sevenzipmobile.domain.model.ArchiveEntry
import com.aistudio.sevenzipmobile.domain.model.ArchiveError
import com.aistudio.sevenzipmobile.domain.model.ArchiveFormat
import com.aistudio.sevenzipmobile.domain.security.ArchiveDomainException
import com.aistudio.sevenzipmobile.domain.security.ArchiveExceptionHandler
import com.aistudio.sevenzipmobile.domain.security.ArchiveExtractionGuard
import com.aistudio.sevenzipmobile.domain.security.ZipSlipGuard
import kotlinx.coroutines.CancellationException
import org.apache.commons.compress.PasswordRequiredException
import org.apache.commons.compress.archivers.sevenz.SevenZArchiveEntry
import org.apache.commons.compress.archivers.sevenz.SevenZFile
import org.apache.commons.compress.archivers.sevenz.SevenZMethod
import org.apache.commons.compress.archivers.sevenz.SevenZMethodConfiguration
import org.apache.commons.compress.archivers.sevenz.SevenZOutputFile
import org.tukaani.xz.LZMA2Options
import java.io.File
import java.io.FilterInputStream
import java.io.InputStream
import java.util.Date
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class SevenZipArchiveEngine @Inject constructor() : ArchiveFormatEngine {

    override fun supports(format: ArchiveFormat): Boolean = format == ArchiveFormat.SEVEN_Z

    override fun listContents(
        archiveFile: File,
        format: ArchiveFormat,
        fileName: String,
        password: CharArray?,
    ): List<ArchiveEntry> {
        val passwordProvided = password != null && password.isNotEmpty()
        val headerEncrypted = isHeaderEncrypted(archiveFile)
        val guard = ArchiveExtractionGuard.ExtractionSession(compressedArchiveBytes = archiveFile.length())
        return openSevenZ(archiveFile, password).use { sevenZ ->
            val mapped = mutableListOf<ArchiveEntry>()
            var verifiedEncrypted = false
            var entry = nextEntryChecked(sevenZ)
            while (entry != null) {
                if (Thread.currentThread().isInterrupted) throw InterruptedOperationException()
                if (isArchiveRootDirectoryEntry(entry.name, entry.isDirectory)) {
                    entry = nextEntryChecked(sevenZ)
                    continue
                }
                val cleanPath = ZipSlipGuard.sanitizeEntryPath(entry.name)
                val safeSize = entry.size.coerceAtLeast(0L)
                guard.onEntryStarted(cleanPath, if (entry.isDirectory) 0L else safeSize)
                val encrypted = entry.isEncryptedEntry()
                mapped += ArchiveEntry(
                    path = cleanPath,
                    name = cleanPath.substringAfterLast('/'),
                    isDirectory = entry.isDirectory,
                    uncompressedSize = safeSize,
                    compressedSize = -1L,
                    lastModifiedMillis = if (entry.hasLastModifiedDate) entry.lastModifiedDate.time else 0L,
                    isEncrypted = encrypted || headerEncrypted,
                    isHeaderEncrypted = headerEncrypted,
                )
                if (passwordProvided && encrypted && !entry.isDirectory && !verifiedEncrypted) {
                    openVerifiedEntryStream(sevenZ, entry, passwordProvided = true).use { stream ->
                        drainStreamWithCancellation(
                            input = stream,
                            maxBytes = ArchiveExtractionGuard.MAX_PASSWORD_VERIFY_BYTES,
                            bufferSize = 8192,
                        )
                    }
                    verifiedEncrypted = true
                }
                entry = nextEntryChecked(sevenZ)
            }
            mapped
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
        val passwordProvided = password != null && password.isNotEmpty()
        return openSevenZ(archiveFile, password).use { sevenZ ->
            val allEntries = sevenZ.entries.toList()
            val matchingEntries = allEntries.filter { entry ->
                !isArchiveRootDirectoryEntry(entry.name, entry.isDirectory) &&
                    matchesArchiveSelection(ZipSlipGuard.sanitizeEntryPath(entry.name), selectedPaths)
            }
            val totalBytes = matchingEntries.sumOf { it.size.coerceAtLeast(0L) }
            val totalEntries = matchingEntries.size

            var processedBytes = 0L
            var completed = 0
            val guard = ArchiveExtractionGuard.ExtractionSession(compressedArchiveBytes = archiveFile.length())
            var entry = nextEntryChecked(sevenZ)
            while (entry != null) {
                if (isCancelled()) throw InterruptedOperationException()
                if (isArchiveRootDirectoryEntry(entry.name, entry.isDirectory)) {
                    entry = nextEntryChecked(sevenZ)
                    continue
                }
                val safePath = ZipSlipGuard.sanitizeEntryPath(entry.name)
                if (matchesArchiveSelection(safePath, selectedPaths)) {
                    guard.onEntryStarted(safePath, if (entry.isDirectory) 0L else entry.size.coerceAtLeast(0L))
                    if (entry.isDirectory) {
                        target.ensureDirectory(safePath)
                    } else {
                        openVerifiedEntryStream(sevenZ, entry, passwordProvided).use { entryStream ->
                            target.writeEntry(safePath) { outStream ->
                                copyStreamWithProgress(
                                    input = entryStream,
                                    output = outStream,
                                    isCancelled = isCancelled,
                                    onChunkCopied = { delta ->
                                        guard.onBytesExtracted(delta)
                                        processedBytes += delta
                                        observer.onProgress(
                                            processedBytes,
                                            totalBytes,
                                            safePath,
                                            completed,
                                            totalEntries,
                                        )
                                    },
                                )
                            }
                        }
                    }
                    completed++
                    observer.onProgress(processedBytes, totalBytes, safePath, completed, totalEntries)
                }
                entry = nextEntryChecked(sevenZ)
            }
            completed
        }
    }

    fun create(
        outputArchiveFile: File,
        sources: List<ArchiveInputSource>,
        password: CharArray?,
        isCancelled: () -> Boolean,
        observer: ProgressObserver,
    ): Int = withStagedTempFile(outputArchiveFile, ".7z_create_", isCancelled) { tempFile ->
        val sevenZOut = openSevenZOutput(tempFile, password)
        val completed = sevenZOut.use { out ->
            configureLzma2Compression(out)
            val totalBytes = sources.sumOf { it.sizeBytes.coerceAtLeast(0L) }
            val totalEntries = sources.size
            var processedBytes = 0L
            var done = 0

            for (source in sources) {
                if (isCancelled()) throw InterruptedOperationException()
                val safePath = writeSevenZSource(out, source, isCancelled) { delta, path ->
                    processedBytes += delta
                    observer.onProgress(processedBytes, totalBytes, path, done, totalEntries)
                }
                done++
                observer.onProgress(processedBytes, totalBytes, safePath, done, totalEntries)
            }
            out.finish()
            done
        }
        if (isCancelled()) throw InterruptedOperationException()
        verifyArchive(tempFile, password, isCancelled)
        completed
    }

    fun addEntries(
        archiveFile: File,
        tempOutputFile: File,
        sources: List<ArchiveInputSource>,
        password: CharArray?,
        isCancelled: () -> Boolean,
        observer: ProgressObserver,
    ): Int {
        ensureHeaderEncryptionWritable(archiveFile)
        val newPaths = sources.map { ZipSlipGuard.sanitizeEntryPath(it.archiveRelativePath) }.toSet()
        rewriteSevenZ(
            sourceArchive = archiveFile,
            destArchive = tempOutputFile,
            password = password,
            keepPredicate = { existingPath -> existingPath !in newPaths },
            extraSources = sources,
            isCancelled = isCancelled,
            observer = observer,
        )
        return sources.size
    }

    fun deleteEntries(
        archiveFile: File,
        tempOutputFile: File,
        entryPathsToDelete: Set<String>,
        password: CharArray?,
        isCancelled: () -> Boolean,
        observer: ProgressObserver,
    ): Int {
        ensureHeaderEncryptionWritable(archiveFile)
        val normalizedTargets = entryPathsToDelete.map { ZipSlipGuard.sanitizeEntryPath(it) }.toSet()
        return rewriteSevenZ(
            sourceArchive = archiveFile,
            destArchive = tempOutputFile,
            password = password,
            keepPredicate = { existingPath ->
                normalizedTargets.none { target ->
                    existingPath == target || existingPath.startsWith("$target/")
                }
            },
            extraSources = emptyList(),
            isCancelled = isCancelled,
            observer = observer,
        ).deletedCount
    }

    fun verifyArchive(
        archiveFile: File,
        password: CharArray?,
        isCancelled: () -> Boolean = { Thread.currentThread().isInterrupted },
    ) {
        val passwordProvided = password != null && password.isNotEmpty()
        openSevenZ(archiveFile, password).use { sevenZ ->
            var entry = nextEntryChecked(sevenZ)
            while (entry != null) {
                if (isCancelled()) throw InterruptedOperationException()
                if (!isArchiveRootDirectoryEntry(entry.name, entry.isDirectory)) {
                    ZipSlipGuard.sanitizeEntryPath(entry.name)
                }
                if (!entry.isDirectory) {
                    openVerifiedEntryStream(sevenZ, entry, passwordProvided).use { stream ->
                        drainStreamWithCancellation(stream, isCancelled = isCancelled)
                    }
                }
                entry = nextEntryChecked(sevenZ)
            }
        }
    }

    private data class RewriteResult(
        val writtenCount: Int,
        val deletedCount: Int,
    )

    private fun rewriteSevenZ(
        sourceArchive: File,
        destArchive: File,
        password: CharArray?,
        keepPredicate: (String) -> Boolean,
        extraSources: List<ArchiveInputSource>,
        isCancelled: () -> Boolean,
        observer: ProgressObserver,
    ): RewriteResult {
        ensureHeaderEncryptionWritable(sourceArchive)
        val passwordProvided = password != null && password.isNotEmpty()
        return withStagedTempFile(destArchive, ".7z_mod_", isCancelled) { stagedDest ->
            var writtenCount = 0
            var deletedCount = 0
            var verifiedEncrypted = false
            openSevenZ(sourceArchive, password).use { inSevenZ ->
                val existingEntries = inSevenZ.entries.toList()
                val hasEncryptedExisting = existingEntries.any { it.isEncryptedEntry() && !it.isDirectory }
                if (hasEncryptedExisting && !passwordProvided) {
                    throw ArchiveDomainException(ArchiveError.PasswordRequired)
                }

                openSevenZOutput(stagedDest, password).use { writer ->
                    configureLzma2Compression(writer)
                    val totalEntries = existingEntries.size + extraSources.size
                    val totalBytes = existingEntries.sumOf { it.size.coerceAtLeast(0L) } +
                        extraSources.sumOf { it.sizeBytes.coerceAtLeast(0L) }
                    var processedBytes = 0L

                    var entry = nextEntryChecked(inSevenZ)
                    while (entry != null) {
                        if (isCancelled()) throw InterruptedOperationException()
                        if (isArchiveRootDirectoryEntry(entry.name, entry.isDirectory)) {
                            entry = nextEntryChecked(inSevenZ)
                            continue
                        }
                        val safePath = ZipSlipGuard.sanitizeEntryPath(entry.name)
                        if (keepPredicate(safePath)) {
                            val copyEntry = SevenZArchiveEntry().apply {
                                name = safePath
                                isDirectory = entry.isDirectory
                                if (entry.hasLastModifiedDate) lastModifiedDate = entry.lastModifiedDate
                            }
                            writer.putArchiveEntry(copyEntry)
                            if (!entry.isDirectory) {
                                openVerifiedEntryStream(inSevenZ, entry, passwordProvided).use { entryStream ->
                                    val buffer = ByteArray(TRANSFER_BUFFER_SIZE)
                                    while (true) {
                                        if (isCancelled()) throw InterruptedOperationException()
                                        val read = entryStream.read(buffer)
                                        if (read == -1) break
                                        writer.write(buffer, 0, read)
                                        processedBytes += read
                                        observer.onProgress(processedBytes, totalBytes, safePath, writtenCount, totalEntries)
                                    }
                                }
                                if (entry.isEncryptedEntry()) {
                                    verifiedEncrypted = true
                                }
                            }
                            writer.closeArchiveEntry()
                            writtenCount++
                        } else {
                            if (!entry.isDirectory && entry.isEncryptedEntry() && !verifiedEncrypted) {
                                openVerifiedEntryStream(inSevenZ, entry, passwordProvided).use { entryStream ->
                                    drainStreamWithCancellation(
                                        input = entryStream,
                                        maxBytes = ArchiveExtractionGuard.MAX_PASSWORD_VERIFY_BYTES,
                                        isCancelled = isCancelled,
                                    )
                                }
                                verifiedEncrypted = true
                            }
                            deletedCount++
                        }
                        entry = nextEntryChecked(inSevenZ)
                    }

                    for (source in extraSources) {
                        if (isCancelled()) throw InterruptedOperationException()
                        val safePath = writeSevenZSource(writer, source, isCancelled) { delta, path ->
                            processedBytes += delta
                            observer.onProgress(processedBytes, totalBytes, path, writtenCount, totalEntries)
                        }
                        writtenCount++
                        observer.onProgress(processedBytes, totalBytes, safePath, writtenCount, totalEntries)
                    }
                    writer.finish()
                }
            }
            if (isCancelled()) throw InterruptedOperationException()
            verifyArchive(stagedDest, password, isCancelled)
            RewriteResult(writtenCount = writtenCount, deletedCount = deletedCount)
        }
    }

    private fun writeSevenZSource(
        writer: SevenZOutputFile,
        source: ArchiveInputSource,
        isCancelled: () -> Boolean,
        onChunk: (Long, String) -> Unit,
    ): String {
        val safePath = ZipSlipGuard.sanitizeEntryPath(source.archiveRelativePath)
        val entry = SevenZArchiveEntry().apply {
            name = safePath
            isDirectory = source.isDirectory
            if (source.lastModifiedMillis > 0L) {
                lastModifiedDate = Date(source.lastModifiedMillis)
            }
        }
        writer.putArchiveEntry(entry)
        if (!source.isDirectory) {
            source.openStream().use { srcStream ->
                val buffer = ByteArray(TRANSFER_BUFFER_SIZE)
                while (true) {
                    if (isCancelled()) throw InterruptedOperationException()
                    val read = srcStream.read(buffer)
                    if (read == -1) break
                    writer.write(buffer, 0, read)
                    onChunk(read.toLong(), safePath)
                }
            }
        }
        writer.closeArchiveEntry()
        return safePath
    }

    private fun openSevenZOutput(file: File, password: CharArray?): SevenZOutputFile =
        if (password != null && password.isNotEmpty()) {
            SevenZOutputFile(file, password)
        } else {
            SevenZOutputFile(file)
        }

    private fun configureLzma2Compression(out: SevenZOutputFile) {
        val maxHeapMb = Runtime.getRuntime().maxMemory() / (1024L * 1024L)
        val preset = when {
            maxHeapMb < 192L -> 3
            maxHeapMb < 384L -> 4
            else -> 5
        }
        out.setContentMethods(
            listOf(SevenZMethodConfiguration(SevenZMethod.LZMA2, LZMA2Options(preset))),
        )
    }

    private fun ensureHeaderEncryptionWritable(archiveFile: File) {
        if (isHeaderEncrypted(archiveFile)) {
            throw ArchiveDomainException(
                ArchiveError.UnsupportedOperation(HEADER_ENCRYPTED_READ_ONLY_REASON),
            )
        }
    }

    private fun nextEntryChecked(sevenZ: SevenZFile): SevenZArchiveEntry? = try {
        sevenZ.nextEntry
    } catch (e: PasswordRequiredException) {
        throw ArchiveDomainException(ArchiveError.PasswordRequired, e)
    }

    private fun openVerifiedEntryStream(
        sevenZ: SevenZFile,
        entry: SevenZArchiveEntry,
        passwordProvided: Boolean,
    ): InputStream {
        val encrypted = entry.isEncryptedEntry()
        if (encrypted && !passwordProvided) {
            throw ArchiveDomainException(ArchiveError.PasswordRequired)
        }
        val rawStream = try {
            sevenZ.getInputStream(entry)
        } catch (t: Throwable) {
            throw mapEncryptedStreamFailure(t, encrypted)
        }
        return object : FilterInputStream(rawStream) {
            override fun read(): Int = try {
                super.read()
            } catch (t: Throwable) {
                throw mapEncryptedStreamFailure(t, encrypted)
            }

            override fun read(b: ByteArray): Int = read(b, 0, b.size)

            override fun read(b: ByteArray, off: Int, len: Int): Int = try {
                super.read(b, off, len)
            } catch (t: Throwable) {
                throw mapEncryptedStreamFailure(t, encrypted)
            }
        }
    }

    private fun mapEncryptedStreamFailure(t: Throwable, encrypted: Boolean): Throwable {
        if (t is CancellationException ||
            t is InterruptedOperationException ||
            t is ArchiveDomainException ||
            t is OutOfMemoryError ||
            t::class.java.simpleName == "MemoryLimitException"
        ) {
            return t
        }
        if (t is PasswordRequiredException) {
            return ArchiveDomainException(ArchiveError.PasswordRequired, t)
        }
        if (encrypted) {
            return ArchiveDomainException(ArchiveError.InvalidPassword, t)
        }
        return t
    }

    private fun openSevenZ(file: File, password: CharArray?): SevenZFile {
        val passwordProvided = password != null && password.isNotEmpty()
        return try {
            val builder = SevenZFile.builder().setFile(file)
            if (passwordProvided) {
                builder.setPassword(password)
            }
            builder.get()
        } catch (e: PasswordRequiredException) {
            throw ArchiveDomainException(ArchiveError.PasswordRequired, e)
        } catch (t: Throwable) {
            if (t is CancellationException || t is InterruptedOperationException || t is ArchiveDomainException) {
                throw t
            }
            if (t is OutOfMemoryError || t::class.java.simpleName == "MemoryLimitException") {
                throw ArchiveDomainException(ArchiveExceptionHandler.handle(t), t)
            }
            if (passwordProvided && isHeaderEncrypted(file)) {
                throw ArchiveDomainException(ArchiveError.InvalidPassword, t)
            }
            val mapped = ArchiveExceptionHandler.handle(t)
            if (mapped is ArchiveError.InvalidPassword || mapped is ArchiveError.PasswordRequired) {
                throw ArchiveDomainException(mapped, t)
            }
            throw t
        }
    }

    fun isHeaderEncrypted(file: File): Boolean = try {
        SevenZFile.builder().setFile(file).get().close()
        false
    } catch (_: PasswordRequiredException) {
        true
    } catch (_: Throwable) {
        false
    }

    private fun SevenZArchiveEntry.isEncryptedEntry(): Boolean =
        contentMethods?.any { it.method == SevenZMethod.AES256SHA256 } == true

    companion object {
        const val HEADER_ENCRYPTED_READ_ONLY_REASON =
            "7Z archives with encrypted filenames are read-only to preserve header encryption"
        private const val TRANSFER_BUFFER_SIZE = 64 * 1024
    }
}
