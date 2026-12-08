package com.aistudio.sevenzipmobile.data.engine

import com.aistudio.sevenzipmobile.domain.model.ArchiveEntry
import com.aistudio.sevenzipmobile.domain.model.ArchiveError
import com.aistudio.sevenzipmobile.domain.model.ArchiveFormat
import com.aistudio.sevenzipmobile.domain.security.ArchiveDomainException
import com.aistudio.sevenzipmobile.domain.security.ArchiveExtractionGuard
import com.aistudio.sevenzipmobile.domain.security.ZipSlipGuard
import org.apache.commons.compress.archivers.tar.TarArchiveEntry
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorOutputStream
import org.apache.commons.compress.compressors.gzip.GzipCompressorInputStream
import org.apache.commons.compress.compressors.gzip.GzipCompressorOutputStream
import org.apache.commons.compress.compressors.lz4.FramedLZ4CompressorInputStream
import org.apache.commons.compress.compressors.lz4.FramedLZ4CompressorOutputStream
import org.apache.commons.compress.compressors.xz.XZCompressorInputStream
import org.apache.commons.compress.compressors.xz.XZCompressorOutputStream
import org.apache.commons.compress.compressors.zstandard.ZstdCompressorInputStream
import org.apache.commons.compress.compressors.zstandard.ZstdCompressorOutputStream
import org.tukaani.xz.LZMA2Options
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class StreamArchiveEngine @Inject constructor() : ArchiveFormatEngine {

    private val supportedFormats = setOf(
        ArchiveFormat.TAR,
        ArchiveFormat.GZIP,
        ArchiveFormat.BZIP2,
        ArchiveFormat.XZ,
        ArchiveFormat.LZ4,
        ArchiveFormat.ZSTD,
    )

    override fun supports(format: ArchiveFormat): Boolean = format in supportedFormats

    override fun listContents(
        archiveFile: File,
        format: ArchiveFormat,
        fileName: String,
        password: CharArray?,
    ): List<ArchiveEntry> = listContentsFromStream(
        openStream = { archiveFile.inputStream() },
        compressedSizeBytes = archiveFile.length(),
        lastModifiedMillis = archiveFile.lastModified(),
        format = format,
        fileName = fileName,
    )

    fun listContentsFromStream(
        openStream: () -> InputStream,
        compressedSizeBytes: Long,
        lastModifiedMillis: Long = 0L,
        format: ArchiveFormat,
        fileName: String,
        isCancelled: () -> Boolean = { Thread.currentThread().isInterrupted },
    ): List<ArchiveEntry> {
        if (shouldTreatAsTarStream(openStream, format, fileName)) {
            val guard = ArchiveExtractionGuard.ExtractionSession(compressedArchiveBytes = compressedSizeBytes)
            return openTarInputStream(openStream, format).use { tar ->
                buildList {
                    var entry = tar.nextEntry
                    while (entry != null) {
                        if (isCancelled()) throw InterruptedOperationException()
                        if (isSafeTarEntry(entry) && !isArchiveRootDirectoryEntry(entry.name, entry.isDirectory)) {
                            val cleanPath = ZipSlipGuard.sanitizeEntryPath(entry.name)
                            val safeSize = entry.size.coerceAtLeast(0L)
                            guard.onEntryStarted(cleanPath, if (entry.isDirectory) 0L else safeSize)
                            add(
                                ArchiveEntry(
                                    path = cleanPath,
                                    name = cleanPath.substringAfterLast('/'),
                                    isDirectory = entry.isDirectory,
                                    uncompressedSize = safeSize,
                                    compressedSize = -1L,
                                    lastModifiedMillis = entry.lastModifiedDate?.time ?: 0L,
                                    isEncrypted = false,
                                ),
                            )
                        }
                        entry = tar.nextEntry
                    }
                }
            }
        }

        val innerName = stripSingleStreamExtension(fileName, format)
        val cleanInner = ZipSlipGuard.sanitizeEntryPath(innerName)
        return listOf(
            ArchiveEntry(
                path = cleanInner,
                name = cleanInner,
                isDirectory = false,
                uncompressedSize = -1L,
                compressedSize = compressedSizeBytes,
                lastModifiedMillis = lastModifiedMillis,
                isEncrypted = false,
            ),
        )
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
    ): Int = extractFromStream(
        openStream = { archiveFile.inputStream() },
        compressedSizeBytes = archiveFile.length(),
        format = format,
        fileName = fileName,
        target = target,
        selectedPaths = selectedPaths,
        isCancelled = isCancelled,
        observer = observer,
    )

    fun extractFromStream(
        openStream: () -> InputStream,
        compressedSizeBytes: Long,
        format: ArchiveFormat,
        fileName: String,
        target: ExtractionTarget,
        selectedPaths: Set<String>?,
        isCancelled: () -> Boolean,
        observer: ProgressObserver,
    ): Int {
        val guard = ArchiveExtractionGuard.ExtractionSession(compressedArchiveBytes = compressedSizeBytes)
        if (shouldTreatAsTarStream(openStream, format, fileName)) {
            val totalCompressed = compressedSizeBytes.coerceAtLeast(1L)
            var extractedCount = 0
            openTarInputStream(openStream, format).use { tar ->
                var entry = tar.nextEntry
                while (entry != null) {
                    if (isCancelled()) throw InterruptedOperationException()
                    if (!isSafeTarEntry(entry) || isArchiveRootDirectoryEntry(entry.name, entry.isDirectory)) {
                        entry = tar.nextEntry
                        continue
                    }
                    val safePath = ZipSlipGuard.sanitizeEntryPath(entry.name)
                    if (matchesArchiveSelection(safePath, selectedPaths)) {
                        guard.onEntryStarted(safePath, if (entry.isDirectory) 0L else entry.size.coerceAtLeast(0L))
                        if (entry.isDirectory) {
                            target.ensureDirectory(safePath)
                        } else {
                            target.writeEntry(safePath) { out ->
                                copyStreamWithProgress(
                                    input = tar,
                                    output = out,
                                    isCancelled = isCancelled,
                                    onChunkCopied = { delta ->
                                        guard.onBytesExtracted(delta)
                                        observer.onProgress(
                                            processedBytes = tar.bytesRead.coerceAtMost(totalCompressed),
                                            totalBytes = totalCompressed,
                                            currentEntry = safePath,
                                            completedEntries = extractedCount,
                                            totalEntries = 0,
                                        )
                                    },
                                )
                            }
                        }
                        extractedCount++
                    }
                    entry = tar.nextEntry
                }
            }
            observer.onProgress(totalCompressed, totalCompressed, "", extractedCount, extractedCount)
            return extractedCount
        }

        val innerName = ZipSlipGuard.sanitizeEntryPath(stripSingleStreamExtension(fileName, format))
        if (selectedPaths != null && innerName !in selectedPaths) return 0
        guard.onEntryStarted(innerName)
        val totalSize = compressedSizeBytes.coerceAtLeast(1L)
        var processed = 0L
        BufferedInputStream(openStream(), BUFFER_SIZE).use { rawIn ->
            wrapDecompressor(rawIn, format).use { decompressed ->
                target.writeEntry(innerName) { out ->
                    copyStreamWithProgress(
                        input = decompressed,
                        output = out,
                        isCancelled = isCancelled,
                        onChunkCopied = { chunk ->
                            guard.onBytesExtracted(chunk)
                            processed += chunk
                            observer.onProgress(processed, totalSize, innerName, 0, 1)
                        },
                    )
                }
            }
        }
        observer.onProgress(totalSize, totalSize, innerName, 1, 1)
        return 1
    }

    fun create(
        outputStream: OutputStream,
        format: ArchiveFormat,
        sources: List<ArchiveInputSource>,
        isCancelled: () -> Boolean,
        observer: ProgressObserver,
    ): Int {
        if (format == ArchiveFormat.TAR) {
            return writeTar(outputStream, sources, isCancelled, observer)
        }

        val fileSources = sources.filter { !it.isDirectory }
        if (fileSources.size != 1) {
            throw ArchiveDomainException(
                ArchiveError.UnsupportedOperation(
                    "Single-stream format ${format.displayName} compresses 1 file; use TAR/ZIP/7Z for multiple items",
                ),
            )
        }

        val source = fileSources.first()
        val totalBytes = source.sizeBytes.coerceAtLeast(1L)
        var processed = 0L
        BufferedOutputStream(outputStream, BUFFER_SIZE).use { bufferedOut ->
            wrapCompressor(bufferedOut, format).use { compressedOut ->
                source.openStream().use { input ->
                    copyStreamWithProgress(
                        input = input,
                        output = compressedOut,
                        isCancelled = isCancelled,
                        onChunkCopied = { chunk ->
                            processed += chunk
                            observer.onProgress(processed, totalBytes, source.archiveRelativePath, 0, 1)
                        },
                    )
                }
            }
        }
        observer.onProgress(totalBytes, totalBytes, source.archiveRelativePath, 1, 1)
        return 1
    }

    fun addTarEntries(
        sourceTarFile: File,
        destTarFile: File,
        sources: List<ArchiveInputSource>,
        isCancelled: () -> Boolean,
        observer: ProgressObserver,
    ): Int {
        val replacedPaths = sources.map { ZipSlipGuard.sanitizeEntryPath(it.archiveRelativePath) }.toSet()
        rewriteTar(
            sourceTar = sourceTarFile,
            destTar = destTarFile,
            keepPredicate = { existing -> existing !in replacedPaths },
            extraSources = sources,
            isCancelled = isCancelled,
            observer = observer,
        )
        return sources.size
    }

    fun deleteTarEntries(
        sourceTarFile: File,
        destTarFile: File,
        entryPathsToDelete: Set<String>,
        isCancelled: () -> Boolean,
        observer: ProgressObserver,
    ): Int {
        val targets = entryPathsToDelete.map { ZipSlipGuard.sanitizeEntryPath(it) }.toSet()
        return rewriteTar(
            sourceTar = sourceTarFile,
            destTar = destTarFile,
            keepPredicate = { existing ->
                targets.none { target -> existing == target || existing.startsWith("$target/") }
            },
            extraSources = emptyList(),
            isCancelled = isCancelled,
            observer = observer,
        ).deletedCount
    }

    fun verifyTarArchive(
        tarFile: File,
        isCancelled: () -> Boolean = { Thread.currentThread().isInterrupted },
    ) {
        createTarInputStream(BufferedInputStream(tarFile.inputStream(), BUFFER_SIZE)).use { tarIn ->
            var entry = tarIn.nextEntry
            while (entry != null) {
                if (isCancelled()) throw InterruptedOperationException()
                if (isSafeTarEntry(entry) && !isArchiveRootDirectoryEntry(entry.name, entry.isDirectory)) {
                    ZipSlipGuard.sanitizeEntryPath(entry.name)
                }
                if (entry.isFile && !entry.isDirectory) {
                    drainStreamWithCancellation(tarIn, isCancelled = isCancelled)
                }
                entry = tarIn.nextEntry
            }
        }
    }

    internal fun hasCompressedTarHeader(archiveFile: File, format: ArchiveFormat): Boolean =
        hasCompressedTarHeader({ archiveFile.inputStream() }, format)

    internal fun hasCompressedTarHeader(openStream: () -> InputStream, format: ArchiveFormat): Boolean {
        if (format == ArchiveFormat.TAR || format !in supportedFormats) return false
        return runCatching {
            BufferedInputStream(openStream(), 4096).use { rawIn ->
                wrapDecompressor(rawIn, format).use { decompressed ->
                    val probe = ByteArray(TAR_HEADER_PROBE_BYTES)
                    var totalRead = 0
                    while (totalRead < probe.size) {
                        val read = decompressed.read(probe, totalRead, probe.size - totalRead)
                        if (read <= 0) break
                        totalRead += read
                    }
                    ArchiveFormat.hasTarUstarSignature(probe, totalRead)
                }
            }
        }.getOrDefault(false)
    }

    private fun shouldTreatAsTarStream(
        openStream: () -> InputStream,
        format: ArchiveFormat,
        fileName: String,
    ): Boolean = format == ArchiveFormat.TAR ||
        ArchiveFormat.isCompoundTar(fileName) ||
        hasCompressedTarHeader(openStream, format)

    private fun isSafeTarEntry(entry: TarArchiveEntry): Boolean =
        !entry.isSymbolicLink &&
            !entry.isLink &&
            !entry.isCharacterDevice &&
            !entry.isBlockDevice &&
            !entry.isFIFO &&
            (entry.isDirectory || entry.isFile)

    private data class TarRewriteResult(
        val writtenCount: Int,
        val deletedCount: Int,
    )

    private fun rewriteTar(
        sourceTar: File,
        destTar: File,
        keepPredicate: (String) -> Boolean,
        extraSources: List<ArchiveInputSource>,
        isCancelled: () -> Boolean,
        observer: ProgressObserver,
    ): TarRewriteResult {
        val totalBytes = sourceTar.length() + extraSources.sumOf { it.sizeBytes.coerceAtLeast(0L) }
        var processed = 0L
        var writtenCount = 0
        var deletedCount = 0
        createTarInputStream(BufferedInputStream(sourceTar.inputStream(), BUFFER_SIZE)).use { tarIn ->
            createTarOutputStream(BufferedOutputStream(destTar.outputStream(), BUFFER_SIZE)).use { tarOut ->
                var existing = tarIn.nextEntry
                while (existing != null) {
                    if (isCancelled()) throw InterruptedOperationException()
                    if (!isSafeTarEntry(existing) || isArchiveRootDirectoryEntry(existing.name, existing.isDirectory)) {
                        existing = tarIn.nextEntry
                        continue
                    }
                    val safePath = ZipSlipGuard.sanitizeEntryPath(existing.name)
                    if (keepPredicate(safePath)) {
                        val cloned = TarArchiveEntry(
                            if (existing.isDirectory && !safePath.endsWith("/")) "$safePath/" else safePath,
                        ).apply {
                            if (!existing.isDirectory) size = existing.size
                            modTime = existing.modTime
                        }
                        tarOut.putArchiveEntry(cloned)
                        if (!existing.isDirectory) {
                            copyStreamWithProgress(
                                input = tarIn,
                                output = tarOut,
                                isCancelled = isCancelled,
                                onChunkCopied = { delta ->
                                    processed += delta
                                    observer.onProgress(processed, totalBytes, safePath, writtenCount, 0)
                                },
                            )
                        }
                        tarOut.closeArchiveEntry()
                        writtenCount++
                    } else {
                        deletedCount++
                    }
                    existing = tarIn.nextEntry
                }

                for (src in extraSources) {
                    if (isCancelled()) throw InterruptedOperationException()
                    writeTarSource(tarOut, src, isCancelled) { delta, path ->
                        processed += delta
                        observer.onProgress(processed, totalBytes, path, writtenCount, 0)
                    }
                    writtenCount++
                }
                tarOut.finish()
            }
        }
        return TarRewriteResult(writtenCount = writtenCount, deletedCount = deletedCount)
    }

    private fun writeTar(
        outputStream: OutputStream,
        sources: List<ArchiveInputSource>,
        isCancelled: () -> Boolean,
        observer: ProgressObserver,
    ): Int {
        val totalBytes = sources.sumOf { it.sizeBytes.coerceAtLeast(0L) }
        val totalEntries = sources.size
        var processed = 0L
        var completed = 0
        createTarOutputStream(BufferedOutputStream(outputStream, BUFFER_SIZE)).use { tarOut ->
            for (source in sources) {
                if (isCancelled()) throw InterruptedOperationException()
                writeTarSource(tarOut, source, isCancelled) { delta, path ->
                    processed += delta
                    observer.onProgress(processed, totalBytes, path, completed, totalEntries)
                }
                completed++
                observer.onProgress(
                    processed,
                    totalBytes,
                    source.archiveRelativePath,
                    completed,
                    totalEntries,
                )
            }
            tarOut.finish()
        }
        return completed
    }

    private fun writeTarSource(
        tarOut: TarArchiveOutputStream,
        source: ArchiveInputSource,
        isCancelled: () -> Boolean,
        onProgress: (Long, String) -> Unit,
    ) {
        val safePath = ZipSlipGuard.sanitizeEntryPath(source.archiveRelativePath)
        val entryName = if (source.isDirectory && !safePath.endsWith("/")) "$safePath/" else safePath
        val entry = TarArchiveEntry(entryName).apply {
            if (!source.isDirectory) {
                size = source.sizeBytes
            }
            if (source.lastModifiedMillis > 0L) {
                setModTime(source.lastModifiedMillis)
            }
        }
        tarOut.putArchiveEntry(entry)
        if (!source.isDirectory) {
            source.openStream().use { input ->
                copyStreamWithProgress(
                    input = input,
                    output = tarOut,
                    isCancelled = isCancelled,
                    onChunkCopied = { delta -> onProgress(delta, safePath) },
                )
            }
        }
        tarOut.closeArchiveEntry()
    }

    private fun createTarInputStream(input: InputStream): TarArchiveInputStream =
        TarArchiveInputStream(input, Charsets.UTF_8.name())

    private fun createTarOutputStream(output: OutputStream): TarArchiveOutputStream =
        TarArchiveOutputStream(output, Charsets.UTF_8.name()).apply {
            setLongFileMode(TarArchiveOutputStream.LONGFILE_POSIX)
            setBigNumberMode(TarArchiveOutputStream.BIGNUMBER_POSIX)
            setAddPaxHeadersForNonAsciiNames(true)
        }

    private fun openTarInputStream(openStream: () -> InputStream, format: ArchiveFormat): TarArchiveInputStream {
        val raw = BufferedInputStream(openStream(), BUFFER_SIZE)
        try {
            val inner = if (format == ArchiveFormat.TAR) raw else wrapDecompressor(raw, format)
            return createTarInputStream(inner)
        } catch (t: Throwable) {
            runCatching { raw.close() }
            throw t
        }
    }

    private fun wrapDecompressor(input: InputStream, format: ArchiveFormat): InputStream = when (format) {
        ArchiveFormat.GZIP -> GzipCompressorInputStream.builder()
            .setInputStream(input)
            .setDecompressConcatenated(true)
            .get()
        ArchiveFormat.BZIP2 -> BZip2CompressorInputStream(input, true)
        ArchiveFormat.XZ -> XZCompressorInputStream.builder()
            .setInputStream(input)
            .setDecompressConcatenated(true)
            .setMemoryLimitKiB(computeXzMemoryLimitKb())
            .get()
        ArchiveFormat.LZ4 -> FramedLZ4CompressorInputStream(input, true)
        ArchiveFormat.ZSTD -> ZstdCompressorInputStream(input)
        else -> input
    }

    private fun wrapCompressor(output: OutputStream, format: ArchiveFormat): OutputStream = when (format) {
        ArchiveFormat.GZIP -> GzipCompressorOutputStream(output)
        ArchiveFormat.BZIP2 -> BZip2CompressorOutputStream(output)
        ArchiveFormat.XZ -> {
            val maxHeapMb = Runtime.getRuntime().maxMemory() / (1024L * 1024L)
            val preset = when {
                maxHeapMb < 192L -> 3
                maxHeapMb < 384L -> 4
                else -> 5
            }
            XZCompressorOutputStream.builder()
                .setOutputStream(output)
                .setLzma2Options(LZMA2Options(preset))
                .get()
        }
        ArchiveFormat.LZ4 -> FramedLZ4CompressorOutputStream(output)
        ArchiveFormat.ZSTD -> ZstdCompressorOutputStream(output)
        else -> output
    }

    private fun computeXzMemoryLimitKb(): Int {
        val maxHeapKb = (Runtime.getRuntime().maxMemory() / 1024L).coerceAtLeast(65_536L)
        return ((maxHeapKb * 3L) / 4L).coerceIn(65_536L, 262_144L).toInt()
    }

    private fun stripSingleStreamExtension(fileName: String, format: ArchiveFormat): String {
        val lower = fileName.lowercase()
        val matchedExt = format.extensions.firstOrNull { lower.endsWith(".$it") }
        val stripped = if (matchedExt != null) {
            fileName.dropLast(matchedExt.length + 1)
        } else {
            fileName
        }
        return stripped.ifBlank { "extracted_${format.primaryExtension}_data" }
    }

    private companion object {
        const val BUFFER_SIZE = 64 * 1024
        const val TAR_HEADER_PROBE_BYTES = 512
    }
}
