package com.aistudio.sevenzipmobile.data.engine

import com.aistudio.sevenzipmobile.domain.model.ArchiveEntry
import com.aistudio.sevenzipmobile.domain.model.ArchiveError
import com.aistudio.sevenzipmobile.domain.model.ArchiveFormat
import com.aistudio.sevenzipmobile.domain.security.ArchiveDomainException
import com.aistudio.sevenzipmobile.domain.security.ArchiveExtractionGuard
import com.aistudio.sevenzipmobile.domain.security.ZipSlipGuard
import net.lingala.zip4j.ZipFile
import net.lingala.zip4j.exception.ZipException
import net.lingala.zip4j.model.FileHeader
import net.lingala.zip4j.model.ZipParameters
import net.lingala.zip4j.model.enums.AesKeyStrength
import net.lingala.zip4j.model.enums.CompressionLevel
import net.lingala.zip4j.model.enums.CompressionMethod
import net.lingala.zip4j.model.enums.EncryptionMethod
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FilterInputStream
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction
import java.util.zip.CRC32
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class ZipArchiveEngine @Inject constructor() : ArchiveFormatEngine {

    override fun supports(format: ArchiveFormat): Boolean = format == ArchiveFormat.ZIP

    override fun listContents(
        archiveFile: File,
        format: ArchiveFormat,
        fileName: String,
        password: CharArray?,
    ): List<ArchiveEntry> {
        val nameResolution = inspectZipNames(archiveFile)
        val passwordProvided = password != null && password.isNotEmpty()
        val guard = ArchiveExtractionGuard.ExtractionSession(compressedArchiveBytes = archiveFile.length())
        return try {
            openZipFile(archiveFile, nameResolution.charset, password).use { zipFile ->
                val headers = zipFile.fileHeaders
                if (passwordProvided) {
                    verifyPasswordAgainstEncryptedHeader(zipFile, headers)
                }
                headers.mapIndexedNotNull { index, header ->
                    val cleanPath = resolveEntryPathOrNull(index, header, nameResolution) ?: return@mapIndexedNotNull null
                    val safeSize = header.uncompressedSize.coerceAtLeast(0L)
                    guard.onEntryStarted(cleanPath, if (header.isDirectory) 0L else safeSize)
                    ArchiveEntry(
                        path = cleanPath,
                        name = cleanPath.substringAfterLast('/'),
                        isDirectory = header.isDirectory,
                        uncompressedSize = safeSize,
                        compressedSize = header.compressedSize.coerceAtLeast(0L),
                        lastModifiedMillis = header.lastModifiedTimeEpoch,
                        isEncrypted = header.isEncrypted,
                    )
                }
            }
        } catch (e: ZipException) {
            throw mapZipException(e, isEncryptedEntry = false, passwordProvided = passwordProvided)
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
        val nameResolution = inspectZipNames(archiveFile)
        val passwordProvided = password != null && password.isNotEmpty()
        return openZipFile(archiveFile, nameResolution.charset, password).use { zipFile ->
            val headers = try {
                zipFile.fileHeaders
            } catch (e: ZipException) {
                throw mapZipException(e, isEncryptedEntry = false, passwordProvided = passwordProvided)
            }
            val matchingHeaders = headers.mapIndexedNotNull { index, header ->
                val sanitized = resolveEntryPathOrNull(index, header, nameResolution) ?: return@mapIndexedNotNull null
                if (matchesArchiveSelection(sanitized, selectedPaths)) Pair(header, sanitized) else null
            }

            if (matchingHeaders.any { (h, _) -> h.isEncrypted && !h.isDirectory } && !passwordProvided) {
                throw ArchiveDomainException(ArchiveError.PasswordRequired)
            }

            val totalBytes = matchingHeaders.sumOf { (h, _) -> h.uncompressedSize.coerceAtLeast(0L) }
            val totalEntries = matchingHeaders.size
            var processedBytes = 0L
            var completed = 0
            val guard = ArchiveExtractionGuard.ExtractionSession(compressedArchiveBytes = archiveFile.length())

            for ((header, sanitizedPath) in matchingHeaders) {
                if (isCancelled()) throw InterruptedOperationException()
                guard.onEntryStarted(sanitizedPath, if (header.isDirectory) 0L else header.uncompressedSize.coerceAtLeast(0L))
                if (header.isDirectory) {
                    target.ensureDirectory(sanitizedPath)
                    completed++
                    observer.onProgress(processedBytes, totalBytes, sanitizedPath, completed, totalEntries)
                    continue
                }

                try {
                    zipFile.getInputStream(header).use { entryStream ->
                        target.writeEntry(sanitizedPath) { outStream ->
                            copyStreamWithProgress(
                                input = entryStream,
                                output = outStream,
                                isCancelled = isCancelled,
                                onChunkCopied = { chunk ->
                                    guard.onBytesExtracted(chunk)
                                    processedBytes += chunk
                                    observer.onProgress(
                                        processedBytes,
                                        totalBytes,
                                        sanitizedPath,
                                        completed,
                                        totalEntries,
                                    )
                                },
                            )
                        }
                    }
                } catch (e: ZipException) {
                    throw mapZipException(
                        e = e,
                        isEncryptedEntry = header.isEncrypted,
                        passwordProvided = passwordProvided,
                    )
                }
                completed++
                observer.onProgress(processedBytes, totalBytes, sanitizedPath, completed, totalEntries)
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
    ): Int = withStagedTempFile(outputArchiveFile, ".zip_create_", isCancelled) { tempFile ->
        val count = if (sources.isEmpty()) {
            writeEmptyZip(tempFile)
            0
        } else {
            createZipWriter(tempFile, password).use { zipFile ->
                writeEntries(zipFile, sources, password, isCancelled, observer)
            }
        }
        if (isCancelled()) throw InterruptedOperationException()
        verifyArchive(tempFile, password, isCancelled = isCancelled)
        count
    }

    fun addEntries(
        archiveFile: File,
        sources: List<ArchiveInputSource>,
        password: CharArray?,
        isCancelled: () -> Boolean,
        observer: ProgressObserver,
    ): Int {
        val newPaths = sources.map { ZipSlipGuard.sanitizeEntryPath(it.archiveRelativePath) }.toSet()
        rebuildZipSafely(
            archiveFile = archiveFile,
            keepPredicate = { existingPath -> existingPath !in newPaths },
            extraSources = sources,
            password = password,
            isCancelled = isCancelled,
            observer = observer,
        )
        return sources.size
    }

    fun deleteEntries(
        archiveFile: File,
        entryPaths: Set<String>,
        password: CharArray?,
        isCancelled: () -> Boolean,
        observer: ProgressObserver,
    ): Int {
        val normalizedTargets = entryPaths.map { ZipSlipGuard.sanitizeEntryPath(it) }.toSet()
        return rebuildZipSafely(
            archiveFile = archiveFile,
            keepPredicate = { existingPath ->
                normalizedTargets.none { target ->
                    existingPath == target || existingPath.startsWith("$target/")
                }
            },
            extraSources = emptyList(),
            password = password,
            isCancelled = isCancelled,
            observer = observer,
        ).removedCount
    }

    fun verifyArchive(
        archiveFile: File,
        password: CharArray?,
        expectedPaths: Set<String>? = null,
        isCancelled: () -> Boolean = { Thread.currentThread().isInterrupted },
    ) {
        val nameResolution = inspectZipNames(archiveFile)
        val passwordProvided = password != null && password.isNotEmpty()
        openZipFile(archiveFile, nameResolution.charset, password).use { zipFile ->
            val headers = try {
                zipFile.fileHeaders
            } catch (e: ZipException) {
                throw mapZipException(e, isEncryptedEntry = false, passwordProvided = passwordProvided)
            }
            val actualPaths = headers.mapIndexedNotNull { index, header ->
                resolveEntryPathOrNull(index, header, nameResolution)
            }.toSet()
            if (expectedPaths != null && actualPaths != expectedPaths) {
                throw ArchiveDomainException(
                    ArchiveError.CorruptedArchive("ZIP verification failed: entry list mismatch"),
                )
            }
            for (header in headers) {
                if (isCancelled()) throw InterruptedOperationException()
                if (header.isDirectory) continue
                if (header.isEncrypted && !passwordProvided) continue
                try {
                    zipFile.getInputStream(header).use { stream ->
                        drainStreamWithCancellation(stream, isCancelled = isCancelled)
                    }
                } catch (e: ZipException) {
                    throw mapZipException(
                        e = e,
                        isEncryptedEntry = header.isEncrypted,
                        passwordProvided = passwordProvided,
                    )
                }
            }
        }
    }

    private data class RebuildResult(
        val removedCount: Int,
        val totalRemaining: Int,
    )

    private fun rebuildZipSafely(
        archiveFile: File,
        keepPredicate: (String) -> Boolean,
        extraSources: List<ArchiveInputSource>,
        password: CharArray?,
        isCancelled: () -> Boolean,
        observer: ProgressObserver,
    ): RebuildResult {
        val nameResolution = inspectZipNames(archiveFile)
        val passwordProvided = password != null && password.isNotEmpty()
        return withStagedTempFile(archiveFile, ".zip_mod_", isCancelled) { tempFile ->
            val expectedPaths = LinkedHashSet<String>()
            var removedCount = 0
            var totalRemaining = 0

            openZipFile(archiveFile, nameResolution.charset, password).use { sourceZip ->
                val allHeaders = try {
                    sourceZip.fileHeaders
                } catch (e: ZipException) {
                    throw mapZipException(e, isEncryptedEntry = false, passwordProvided = passwordProvided)
                }
                val survivingHeaders = mutableListOf<Pair<FileHeader, String>>()
                val headersToRemove = mutableListOf<FileHeader>()

                for ((index, header) in allHeaders.withIndex()) {
                    val safePath = resolveEntryPathOrNull(index, header, nameResolution) ?: continue
                    if (keepPredicate(safePath)) {
                        survivingHeaders += Pair(header, safePath)
                        expectedPaths += safePath
                    } else {
                        headersToRemove += header
                    }
                }
                removedCount = headersToRemove.size

                for (src in extraSources) {
                    expectedPaths += ZipSlipGuard.sanitizeEntryPath(src.archiveRelativePath)
                }

                val hasEncryptedExisting = allHeaders.any { it.isEncrypted && !it.isDirectory }
                if (hasEncryptedExisting) {
                    if (!passwordProvided) {
                        throw ArchiveDomainException(ArchiveError.PasswordRequired)
                    }
                    verifyPasswordAgainstEncryptedHeader(sourceZip, allHeaders, isCancelled)
                }

                if (survivingHeaders.isEmpty() && extraSources.isEmpty()) {
                    writeEmptyZip(tempFile)
                    observer.onProgress(
                        removedCount.toLong(),
                        removedCount.toLong(),
                        "",
                        removedCount,
                        removedCount,
                    )
                } else {
                    val totalBytes = survivingHeaders.sumOf { (h, _) -> h.uncompressedSize.coerceAtLeast(0L) } +
                        extraSources.sumOf { it.sizeBytes.coerceAtLeast(0L) }
                    val totalEntries = survivingHeaders.size + extraSources.size
                    var processedBytes = 0L
                    var completed = 0

                    createZipWriter(tempFile, password).use { destZip ->
                        for ((header, safePath) in survivingHeaders) {
                            if (isCancelled()) throw InterruptedOperationException()
                            if (header.isDirectory) {
                                addDirectoryEntry(destZip, safePath, header.lastModifiedTimeEpoch)
                            } else {
                                val encryptEntry = header.isEncrypted && passwordProvided
                                val params = buildFileParameters(
                                    safePath = safePath,
                                    lastModifiedMillis = header.lastModifiedTimeEpoch,
                                    encrypt = encryptEntry,
                                )
                                try {
                                    sourceZip.getInputStream(header).use { rawIn ->
                                        val counted = CountingInputStream(rawIn) { delta ->
                                            if (isCancelled()) throw InterruptedOperationException()
                                            processedBytes += delta
                                            observer.onProgress(processedBytes, totalBytes, safePath, completed, totalEntries)
                                        }
                                        destZip.addStream(counted, params)
                                    }
                                } catch (e: ZipException) {
                                    throw mapZipException(
                                        e = e,
                                        isEncryptedEntry = header.isEncrypted,
                                        passwordProvided = passwordProvided,
                                    )
                                }
                            }
                            completed++
                            totalRemaining++
                            observer.onProgress(processedBytes, totalBytes, safePath, completed, totalEntries)
                        }

                        for (source in extraSources) {
                            if (isCancelled()) throw InterruptedOperationException()
                            val safePath = ZipSlipGuard.sanitizeEntryPath(source.archiveRelativePath)
                            if (source.isDirectory) {
                                addDirectoryEntry(destZip, safePath, source.lastModifiedMillis)
                            } else {
                                val params = buildFileParameters(
                                    safePath = safePath,
                                    lastModifiedMillis = source.lastModifiedMillis,
                                    encrypt = passwordProvided,
                                )
                                source.openStream().use { rawIn ->
                                    val counted = CountingInputStream(rawIn) { delta ->
                                        if (isCancelled()) throw InterruptedOperationException()
                                        processedBytes += delta
                                        observer.onProgress(processedBytes, totalBytes, safePath, completed, totalEntries)
                                    }
                                    destZip.addStream(counted, params)
                                }
                            }
                            completed++
                            totalRemaining++
                            observer.onProgress(processedBytes, totalBytes, safePath, completed, totalEntries)
                        }
                    }
                }
            }

            if (isCancelled()) throw InterruptedOperationException()
            verifyArchive(tempFile, password, expectedPaths, isCancelled)
            RebuildResult(removedCount = removedCount, totalRemaining = totalRemaining)
        }
    }

    private fun writeEntries(
        zipFile: ZipFile,
        sources: List<ArchiveInputSource>,
        password: CharArray?,
        isCancelled: () -> Boolean,
        observer: ProgressObserver,
    ): Int {
        val totalBytes = sources.sumOf { it.sizeBytes.coerceAtLeast(0L) }
        val totalEntries = sources.size
        var processedBytes = 0L
        var completed = 0
        val encrypt = password != null && password.isNotEmpty()

        for (source in sources) {
            if (isCancelled()) throw InterruptedOperationException()
            val safePath = ZipSlipGuard.sanitizeEntryPath(source.archiveRelativePath)
            if (source.isDirectory) {
                addDirectoryEntry(zipFile, safePath, source.lastModifiedMillis)
            } else {
                val params = buildFileParameters(
                    safePath = safePath,
                    lastModifiedMillis = source.lastModifiedMillis,
                    encrypt = encrypt,
                )
                source.openStream().use { rawIn ->
                    val counted = CountingInputStream(rawIn) { delta ->
                        if (isCancelled()) throw InterruptedOperationException()
                        processedBytes += delta
                        observer.onProgress(processedBytes, totalBytes, safePath, completed, totalEntries)
                    }
                    zipFile.addStream(counted, params)
                }
            }
            completed++
            observer.onProgress(processedBytes, totalBytes, safePath, completed, totalEntries)
        }
        return completed
    }

    private fun addDirectoryEntry(zipFile: ZipFile, safePath: String, lastModifiedMillis: Long) {
        val params = ZipParameters().apply {
            compressionMethod = CompressionMethod.STORE
            fileNameInZip = if (safePath.endsWith("/")) safePath else "$safePath/"
            if (lastModifiedMillis > 0L) {
                lastModifiedFileTime = lastModifiedMillis
            }
            isEncryptFiles = false
        }
        zipFile.addStream(ByteArrayInputStream(ByteArray(0)), params)
    }

    private fun buildFileParameters(
        safePath: String,
        lastModifiedMillis: Long,
        encrypt: Boolean,
    ): ZipParameters = ZipParameters().apply {
        compressionMethod = CompressionMethod.DEFLATE
        compressionLevel = CompressionLevel.NORMAL
        fileNameInZip = safePath
        if (lastModifiedMillis > 0L) {
            lastModifiedFileTime = lastModifiedMillis
        }
        if (encrypt) {
            isEncryptFiles = true
            encryptionMethod = EncryptionMethod.AES
            aesKeyStrength = AesKeyStrength.KEY_STRENGTH_256
        }
    }

    private fun createZipWriter(file: File, password: CharArray?): ZipFile {
        val zipFile = if (password != null && password.isNotEmpty()) {
            ZipFile(file, password)
        } else {
            ZipFile(file)
        }
        zipFile.charset = Charsets.UTF_8
        return zipFile
    }

    private fun openZipFile(file: File, charset: Charset, password: CharArray?): ZipFile {
        val zipFile = ZipFile(file)
        zipFile.charset = charset
        val valid = try {
            zipFile.isValidZipFile
        } catch (_: Exception) {
            false
        }
        if (!valid) {
            runCatching { zipFile.close() }
            throw ArchiveDomainException(ArchiveError.CorruptedArchive("Invalid ZIP archive"))
        }
        if (password != null && password.isNotEmpty()) {
            zipFile.setPassword(password)
        }
        return zipFile
    }

    private fun verifyPasswordAgainstEncryptedHeader(
        zipFile: ZipFile,
        headers: List<FileHeader>,
        isCancelled: () -> Boolean = { Thread.currentThread().isInterrupted },
    ) {
        val encryptedHeader = headers
            .filter { it.isEncrypted && !it.isDirectory }
            .minByOrNull { it.compressedSize.coerceAtLeast(0L) }
            ?: return
        try {
            zipFile.getInputStream(encryptedHeader).use { stream ->
                drainStreamWithCancellation(
                    input = stream,
                    maxBytes = MAX_PASSWORD_VERIFY_BYTES,
                    bufferSize = 4096,
                    isCancelled = isCancelled,
                )
            }
        } catch (e: ZipException) {
            throw mapZipException(e, isEncryptedEntry = true, passwordProvided = true)
        }
    }

    private fun mapZipException(
        e: ZipException,
        isEncryptedEntry: Boolean,
        passwordProvided: Boolean,
    ): Throwable {
        val msg = e.message.orEmpty()
        if (e.type == ZipException.Type.WRONG_PASSWORD ||
            msg.contains("Wrong password", ignoreCase = true)
        ) {
            return ArchiveDomainException(ArchiveError.InvalidPassword, e)
        }
        if (isEncryptedEntry && !passwordProvided) {
            return ArchiveDomainException(ArchiveError.PasswordRequired, e)
        }
        if (isEncryptedEntry && passwordProvided && (
            e.type == ZipException.Type.CHECKSUM_MISMATCH ||
                msg.contains("CRC", ignoreCase = true) ||
                msg.contains("Mac", ignoreCase = true) ||
                e.cause is java.util.zip.ZipException
            )
        ) {
            return ArchiveDomainException(ArchiveError.InvalidPassword, e)
        }
        return ArchiveDomainException(
            ArchiveError.CorruptedArchive(
                detail = e.message,
                technicalDetail = "ZipException: ${e.message ?: e.type.name}",
            ),
            e,
        )
    }

    private fun writeEmptyZip(file: File) {
        val eocd = byteArrayOf(
            0x50, 0x4B, 0x05, 0x06,
            0x00, 0x00, 0x00, 0x00,
            0x00, 0x00, 0x00, 0x00,
            0x00, 0x00, 0x00, 0x00,
            0x00, 0x00, 0x00, 0x00,
            0x00, 0x00,
        )
        file.writeBytes(eocd)
    }

    private data class ZipNameResolution(
        val charset: Charset,
        val unicodePathsByIndex: Map<Int, String>,
    )

    private fun resolveEntryPathOrNull(
        index: Int,
        header: FileHeader,
        resolution: ZipNameResolution,
    ): String? {
        val rawName = resolution.unicodePathsByIndex[index] ?: header.fileName
        if (isArchiveRootDirectoryEntry(rawName, header.isDirectory)) {
            return null
        }
        return ZipSlipGuard.sanitizeEntryPath(rawName)
    }

    private fun inspectZipNames(archiveFile: File): ZipNameResolution {
        val rawNonUtf8Names = mutableListOf<ByteArray>()
        val unicodePaths = LinkedHashMap<Int, String>()
        try {
            ZipFile(archiveFile).use { probe ->
                probe.charset = Charsets.ISO_8859_1
                if (!probe.isValidZipFile) {
                    return ZipNameResolution(Charsets.UTF_8, emptyMap())
                }
                for ((index, header) in probe.fileHeaders.withIndex()) {
                    val rawBytes = if (header.isFileNameUTF8Encoded) {
                        header.fileName.toByteArray(Charsets.UTF_8)
                    } else {
                        header.fileName.toByteArray(Charsets.ISO_8859_1)
                    }
                    val unicodeExtra = extractUnicodePathExtra(header, rawBytes)
                    if (unicodeExtra != null) {
                        unicodePaths[index] = unicodeExtra
                    } else if (!header.isFileNameUTF8Encoded && rawBytes.any { (it.toInt() and 0xFF) >= 0x80 }) {
                        rawNonUtf8Names += rawBytes
                    }
                }
            }
        } catch (_: Throwable) {
            return ZipNameResolution(Charsets.UTF_8, emptyMap())
        }

        val charset = resolveFallbackCharset(rawNonUtf8Names)
        return ZipNameResolution(charset = charset, unicodePathsByIndex = unicodePaths)
    }

    private fun extractUnicodePathExtra(header: FileHeader, rawNameBytes: ByteArray): String? {
        val records = header.extraDataRecords ?: return null
        val record = records.firstOrNull { it.header == UNICODE_PATH_EXTRA_HEADER_ID } ?: return null
        val data = record.data ?: return null
        if (data.size <= 5) return null
        if ((data[0].toInt() and 0xFF) != 1) return null
        val expectedCrc = (data[1].toLong() and 0xFFL) or
            ((data[2].toLong() and 0xFFL) shl 8) or
            ((data[3].toLong() and 0xFFL) shl 16) or
            ((data[4].toLong() and 0xFFL) shl 24)
        val crc = CRC32().apply { update(rawNameBytes) }.value
        if (crc != expectedCrc) return null
        val utf8Bytes = data.copyOfRange(5, data.size)
        if (!isValidUtf8(utf8Bytes)) return null
        val decoded = String(utf8Bytes, Charsets.UTF_8)
        return decoded.takeIf { it.isNotBlank() }
    }

    private fun resolveFallbackCharset(rawNonUtf8Names: List<ByteArray>): Charset {
        if (rawNonUtf8Names.isEmpty() || rawNonUtf8Names.all { isValidUtf8(it) }) {
            return Charsets.UTF_8
        }

        val candidates = buildList {
            findCharset("IBM866", "CP866")?.let(::add)
            findCharset("windows-1251", "CP1251")?.let(::add)
            findCharset("IBM437", "CP437")?.let(::add)
            findCharset("windows-1252")?.let(::add)
        }
        if (candidates.isEmpty()) {
            return Charsets.UTF_8
        }

        var bestCharset = candidates.first()
        var bestScore = Int.MIN_VALUE
        for (candidate in candidates) {
            val score = rawNonUtf8Names.sumOf { raw ->
                scoreDecodedFileName(String(raw, candidate))
            }
            if (score > bestScore) {
                bestScore = score
                bestCharset = candidate
            }
        }
        return bestCharset
    }

    private fun findCharset(vararg names: String): Charset? {
        for (name in names) {
            val found = runCatching { Charset.forName(name) }.getOrNull()
            if (found != null) return found
        }
        return null
    }

    private fun isValidUtf8(bytes: ByteArray): Boolean {
        val decoder = Charsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
        return try {
            decoder.decode(ByteBuffer.wrap(bytes))
            true
        } catch (_: Exception) {
            false
        }
    }

    private fun scoreDecodedFileName(decoded: String): Int {
        var score = 0
        for (ch in decoded) {
            when {
                ch in 'а'..'я' || ch == 'ё' -> score += 5
                ch in 'А'..'Я' || ch == 'Ё' -> score += 3
                ch in 'a'..'z' || ch in 'A'..'Z' || ch in '0'..'9' -> score += 1
                ch == '/' || ch == '.' || ch == '_' || ch == '-' || ch == ' ' -> score += 1
                ch in '\u00C0'..'\u00FF' && ch != '\u00D7' && ch != '\u00F7' -> score += 1
                ch in '\u0400'..'\u04FF' -> score -= 2
                ch in '\u2500'..'\u259F' -> score -= 8
                ch == '\uFFFD' || ch.code < 0x20 || ch in '\u0080'..'\u009F' -> score -= 10
                else -> score -= 4
            }
        }
        return score
    }

    private companion object {
        const val UNICODE_PATH_EXTRA_HEADER_ID = 0x7075L
        const val MAX_PASSWORD_VERIFY_BYTES = 8L * 1024L * 1024L
    }
}

internal class CountingInputStream(
    delegate: InputStream,
    private val onBytesRead: (Long) -> Unit,
) : FilterInputStream(delegate) {
    override fun read(): Int {
        val b = super.read()
        if (b != -1) onBytesRead(1L)
        return b
    }

    override fun read(b: ByteArray, off: Int, len: Int): Int {
        val count = super.read(b, off, len)
        if (count > 0) onBytesRead(count.toLong())
        return count
    }
}
