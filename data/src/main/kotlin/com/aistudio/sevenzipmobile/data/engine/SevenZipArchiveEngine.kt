package com.aistudio.sevenzipmobile.data.engine

import com.aistudio.sevenzipmobile.domain.model.ArchiveEntry
import com.aistudio.sevenzipmobile.domain.model.ArchiveError
import com.aistudio.sevenzipmobile.domain.model.ArchiveFormat
import com.aistudio.sevenzipmobile.domain.security.ArchiveDomainException
import com.aistudio.sevenzipmobile.domain.security.ArchiveExceptionHandler
import com.aistudio.sevenzipmobile.domain.security.ZipSlipGuard
import org.apache.commons.compress.PasswordRequiredException
import org.apache.commons.compress.archivers.sevenz.SevenZArchiveEntry
import org.apache.commons.compress.archivers.sevenz.SevenZFile
import org.apache.commons.compress.archivers.sevenz.SevenZMethod
import org.apache.commons.compress.archivers.sevenz.SevenZOutputFile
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
        return openSevenZ(archiveFile, password).use { sevenZ ->
            val mapped = mutableListOf<ArchiveEntry>()
            var verifiedEncrypted = false
            var entry = nextEntryChecked(sevenZ)
            while (entry != null) {
                if (isArchiveRootDirectoryEntry(entry.name, entry.isDirectory)) {
                    entry = nextEntryChecked(sevenZ)
                    continue
                }
                val cleanPath = ZipSlipGuard.sanitizeEntryPath(entry.name)
                val encrypted = entry.isEncryptedEntry()
                mapped += ArchiveEntry(
                    path = cleanPath,
                    name = cleanPath.substringAfterLast('/'),
                    isDirectory = entry.isDirectory,
                    uncompressedSize = entry.size.coerceAtLeast(0L),
                    compressedSize = -1L,
                    lastModifiedMillis = if (entry.hasLastModifiedDate) entry.lastModifiedDate.time else 0L,
                    isEncrypted = encrypted || headerEncrypted,
                    isHeaderEncrypted = headerEncrypted,
                )
                if (passwordProvided && encrypted && !entry.isDirectory && !verifiedEncrypted) {
                    openVerifiedEntryStream(sevenZ, entry, passwordProvided = true).use { stream ->
                        val buffer = ByteArray(8192)
                        while (stream.read(buffer) != -1) {
                            continue
                        }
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
            var entry = nextEntryChecked(sevenZ)
            while (entry != null) {
                if (isCancelled()) throw InterruptedOperationException()
                if (isArchiveRootDirectoryEntry(entry.name, entry.isDirectory)) {
                    entry = nextEntryChecked(sevenZ)
                    continue
                }
                val safePath = ZipSlipGuard.sanitizeEntryPath(entry.name)
                if (matchesArchiveSelection(safePath, selectedPaths)) {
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
    ): Int {
        val parentDir = outputArchiveFile.parentFile?.apply { mkdirs() }
        val tempFile = File.createTempFile(".7z_create_", ".tmp", parentDir)
        try {
            if (tempFile.exists()) tempFile.delete()
            val sevenZOut = if (password != null && password.isNotEmpty()) {
                SevenZOutputFile(tempFile, password)
            } else {
                SevenZOutputFile(tempFile)
            }

            val completed = sevenZOut.use { out ->
                out.setContentCompression(SevenZMethod.LZMA2)
                val totalBytes = sources.sumOf { it.sizeBytes.coerceAtLeast(0L) }
                val totalEntries = sources.size
                var processedBytes = 0L
                var done = 0

                for (source in sources) {
                    if (isCancelled()) throw InterruptedOperationException()
                    val safePath = ZipSlipGuard.sanitizeEntryPath(source.archiveRelativePath)
                    val entry = SevenZArchiveEntry().apply {
                        name = safePath
                        isDirectory = source.isDirectory
                        if (source.lastModifiedMillis > 0L) {
                            lastModifiedDate = Date(source.lastModifiedMillis)
                        }
                    }
                    out.putArchiveEntry(entry)
                    if (!source.isDirectory) {
                        source.openStream().use { input ->
                            val buffer = ByteArray(64 * 1024)
                            while (true) {
                                if (isCancelled()) throw InterruptedOperationException()
                                val read = input.read(buffer)
                                if (read == -1) break
                                out.write(buffer, 0, read)
                                processedBytes += read
                                observer.onProgress(processedBytes, totalBytes, safePath, done, totalEntries)
                            }
                        }
                    }
                    out.closeArchiveEntry()
                    done++
                    observer.onProgress(processedBytes, totalBytes, safePath, done, totalEntries)
                }
                out.finish()
                done
            }
            if (isCancelled()) throw InterruptedOperationException()
            verifyArchive(tempFile, password)
            replaceFileAtomically(tempFile, outputArchiveFile)
            return completed
        } finally {
            if (tempFile.exists()) {
                tempFile.delete()
            }
        }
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

    fun verifyArchive(archiveFile: File, password: CharArray?) {
        val passwordProvided = password != null && password.isNotEmpty()
        openSevenZ(archiveFile, password).use { sevenZ ->
            val buffer = ByteArray(16 * 1024)
            var entry = nextEntryChecked(sevenZ)
            while (entry != null) {
                if (!isArchiveRootDirectoryEntry(entry.name, entry.isDirectory)) {
                    ZipSlipGuard.sanitizeEntryPath(entry.name)
                }
                if (!entry.isDirectory) {
                    openVerifiedEntryStream(sevenZ, entry, passwordProvided).use { stream ->
                        while (stream.read(buffer) != -1) {
                            continue
                        }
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
        val parentDir = destArchive.parentFile?.apply { mkdirs() }
        val stagedDest = File.createTempFile(".7z_mod_", ".tmp", parentDir)
        try {
            if (stagedDest.exists()) stagedDest.delete()
            val passwordProvided = password != null && password.isNotEmpty()
            val out = if (passwordProvided) {
                SevenZOutputFile(stagedDest, password)
            } else {
                SevenZOutputFile(stagedDest)
            }

            var writtenCount = 0
            var deletedCount = 0
            var verifiedEncrypted = false
            openSevenZ(sourceArchive, password).use { inSevenZ ->
                val existingEntries = inSevenZ.entries.toList()
                val hasEncryptedExisting = existingEntries.any { it.isEncryptedEntry() && !it.isDirectory }
                if (hasEncryptedExisting && !passwordProvided) {
                    throw ArchiveDomainException(ArchiveError.PasswordRequired)
                }

                out.use { writer ->
                    writer.setContentCompression(SevenZMethod.LZMA2)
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
                                    val buffer = ByteArray(64 * 1024)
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
                                    val buffer = ByteArray(16 * 1024)
                                    while (entryStream.read(buffer) != -1) {
                                        if (isCancelled()) throw InterruptedOperationException()
                                    }
                                }
                                verifiedEncrypted = true
                            }
                            deletedCount++
                        }
                        entry = nextEntryChecked(inSevenZ)
                    }

                    for (source in extraSources) {
                        if (isCancelled()) throw InterruptedOperationException()
                        val safePath = ZipSlipGuard.sanitizeEntryPath(source.archiveRelativePath)
                        val newEntry = SevenZArchiveEntry().apply {
                            name = safePath
                            isDirectory = source.isDirectory
                            if (source.lastModifiedMillis > 0L) lastModifiedDate = Date(source.lastModifiedMillis)
                        }
                        writer.putArchiveEntry(newEntry)
                        if (!source.isDirectory) {
                            source.openStream().use { srcStream ->
                                val buffer = ByteArray(64 * 1024)
                                while (true) {
                                    if (isCancelled()) throw InterruptedOperationException()
                                    val read = srcStream.read(buffer)
                                    if (read == -1) break
                                    writer.write(buffer, 0, read)
                                    processedBytes += read
                                    observer.onProgress(processedBytes, totalBytes, safePath, writtenCount, totalEntries)
                                }
                            }
                        }
                        writer.closeArchiveEntry()
                        writtenCount++
                        observer.onProgress(processedBytes, totalBytes, safePath, writtenCount, totalEntries)
                    }
                    writer.finish()
                }
            }
            if (isCancelled()) throw InterruptedOperationException()
            verifyArchive(stagedDest, password)
            replaceFileAtomically(stagedDest, destArchive)
            return RewriteResult(writtenCount = writtenCount, deletedCount = deletedCount)
        } finally {
            if (stagedDest.exists()) {
                stagedDest.delete()
            }
        }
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
        } catch (e: PasswordRequiredException) {
            throw ArchiveDomainException(ArchiveError.PasswordRequired, e)
        } catch (e: Exception) {
            if (encrypted) {
                throw ArchiveDomainException(ArchiveError.InvalidPassword, e)
            }
            throw e
        }
        return object : FilterInputStream(rawStream) {
            override fun read(): Int = try {
                super.read()
            } catch (e: PasswordRequiredException) {
                throw ArchiveDomainException(ArchiveError.PasswordRequired, e)
            } catch (e: Exception) {
                if (encrypted) {
                    throw ArchiveDomainException(ArchiveError.InvalidPassword, e)
                }
                throw e
            }

            override fun read(b: ByteArray): Int = read(b, 0, b.size)

            override fun read(b: ByteArray, off: Int, len: Int): Int = try {
                super.read(b, off, len)
            } catch (e: PasswordRequiredException) {
                throw ArchiveDomainException(ArchiveError.PasswordRequired, e)
            } catch (e: Exception) {
                if (encrypted) {
                    throw ArchiveDomainException(ArchiveError.InvalidPassword, e)
                }
                throw e
            }
        }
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
        } catch (e: Exception) {
            if (passwordProvided && isHeaderEncrypted(file)) {
                throw ArchiveDomainException(ArchiveError.InvalidPassword, e)
            }
            val mapped = ArchiveExceptionHandler.handle(e)
            if (mapped is ArchiveError.InvalidPassword || mapped is ArchiveError.PasswordRequired) {
                throw ArchiveDomainException(mapped, e)
            }
            throw e
        }
    }

    fun isHeaderEncrypted(file: File): Boolean = try {
        SevenZFile.builder().setFile(file).get().close()
        false
    } catch (_: PasswordRequiredException) {
        true
    } catch (_: Exception) {
        false
    }

    private fun SevenZArchiveEntry.isEncryptedEntry(): Boolean =
        contentMethods?.any { it.method == SevenZMethod.AES256SHA256 } == true

    companion object {
        const val HEADER_ENCRYPTED_READ_ONLY_REASON =
            "7Z archives with encrypted filenames are read-only to preserve header encryption"
    }
}
