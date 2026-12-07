package com.aistudio.sevenzipmobile.data.repository

import android.content.Context
import android.webkit.MimeTypeMap
import com.aistudio.sevenzipmobile.data.engine.ArchiveFormatEngine
import com.aistudio.sevenzipmobile.data.engine.ExtractionTarget
import com.aistudio.sevenzipmobile.data.engine.InterruptedOperationException
import com.aistudio.sevenzipmobile.data.engine.LibarchiveEngine
import com.aistudio.sevenzipmobile.data.engine.NoOpOutputStream
import com.aistudio.sevenzipmobile.data.engine.ProgressObserver
import com.aistudio.sevenzipmobile.data.engine.SevenZipArchiveEngine
import com.aistudio.sevenzipmobile.data.engine.StagedOutputStream
import com.aistudio.sevenzipmobile.data.engine.StreamArchiveEngine
import com.aistudio.sevenzipmobile.data.engine.ZipArchiveEngine
import com.aistudio.sevenzipmobile.data.engine.replaceFileAtomically
import com.aistudio.sevenzipmobile.data.preview.PreviewCacheManager
import com.aistudio.sevenzipmobile.data.saf.SafFileGateway
import com.aistudio.sevenzipmobile.domain.model.ArchiveEntry
import com.aistudio.sevenzipmobile.domain.model.ArchiveError
import com.aistudio.sevenzipmobile.domain.model.ArchiveFormat
import com.aistudio.sevenzipmobile.domain.model.ArchiveMetadata
import com.aistudio.sevenzipmobile.domain.model.ArchivePreviewContent
import com.aistudio.sevenzipmobile.domain.model.ArchiveResult
import com.aistudio.sevenzipmobile.domain.model.BulkDeleteResult
import com.aistudio.sevenzipmobile.domain.model.OperationProgress
import com.aistudio.sevenzipmobile.domain.model.OperationType
import com.aistudio.sevenzipmobile.domain.model.SafSourceItem
import com.aistudio.sevenzipmobile.domain.preview.PreviewContentClassifier
import com.aistudio.sevenzipmobile.domain.repository.ArchiveRepository
import com.aistudio.sevenzipmobile.domain.security.ArchiveDomainException
import com.aistudio.sevenzipmobile.domain.security.ArchiveExceptionHandler
import com.aistudio.sevenzipmobile.domain.security.ZipSlipGuard
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.SendChannel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.OutputStream
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class ArchiveRepositoryImpl @Inject constructor(
    @ApplicationContext private val context: Context,
    private val safGateway: SafFileGateway,
    private val zipEngine: ZipArchiveEngine,
    private val sevenZipEngine: SevenZipArchiveEngine,
    private val streamEngine: StreamArchiveEngine,
    private val libarchiveEngine: LibarchiveEngine,
    private val previewCacheManager: PreviewCacheManager,
) : ArchiveRepository {

    private val recentMutex = Mutex()
    private val recentFile = File(context.filesDir, RECENT_ARCHIVES_FILE)
    private val recentState = MutableStateFlow(loadRecentFromDisk())

    override suspend fun listContents(
        archiveUri: String,
        password: CharArray?,
    ): ArchiveResult<List<ArchiveEntry>> = withContext(Dispatchers.IO) {
        val opContext = currentCoroutineContext()
        val isCancelled = { !opContext.isActive }
        ArchiveExceptionHandler.runCatchingResult {
            try {
                val metadata = safGateway.inspectArchiveMetadata(archiveUri)
                    ?: throw ArchiveDomainException(ArchiveError.UnsupportedFormat(archiveUri))
                val tempFile = safGateway.copyUriToTempFile(
                    uriString = archiveUri,
                    suffix = ".${metadata.format.primaryExtension}",
                    isCancelled = isCancelled,
                )
                try {
                    val engine = selectEngine(metadata.format)
                    engine.listContents(tempFile, metadata.format, metadata.displayName, password)
                } finally {
                    tempFile.delete()
                }
            } catch (e: InterruptedOperationException) {
                throw CancellationException(e.message).apply { initCause(e) }
            }
        }
    }

    override suspend fun prepareEntryPreview(
        archiveUri: String,
        archiveName: String,
        entryPath: String,
        password: CharArray?,
        maxTextBytes: Long,
    ): ArchiveResult<ArchivePreviewContent> = withContext(Dispatchers.IO) {
        val opContext = currentCoroutineContext()
        val isCancelled = { !opContext.isActive }
        ArchiveExceptionHandler.runCatchingResult {
            try {
                val safePath = ZipSlipGuard.sanitizeEntryPath(entryPath)
                val entryFileName = safePath.substringAfterLast('/')
                val format = resolveFormat(archiveName, archiveUri)

                val tempArchive = safGateway.copyUriToTempFile(
                    uriString = archiveUri,
                    suffix = ".${format.primaryExtension}",
                    isCancelled = isCancelled,
                )
                val slot = previewCacheManager.allocateSlot(entryFileName)
                var keepSlot = false
                try {
                    val engine = selectEngine(format)
                    val target = SingleEntryPreviewTarget(safePath, slot.file)
                    val extractedCount = engine.extract(
                        archiveFile = tempArchive,
                        format = format,
                        fileName = archiveName,
                        target = target,
                        selectedPaths = setOf(safePath),
                        password = password,
                        isCancelled = isCancelled,
                        observer = ProgressObserver { _, _, _, _, _ -> },
                    )
                    if (extractedCount == 0 || !target.matchedFile || !slot.file.exists()) {
                        throw ArchiveDomainException(
                            ArchiveError.CorruptedArchive("Entry not found: $safePath"),
                        )
                    }

                    val mimeType = PreviewContentClassifier.detectMimeType(entryFileName) { ext ->
                        MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext)
                    }
                    val contentUri = previewCacheManager.resolveContentUri(slot.file)
                    val totalBytes = slot.file.length()

                    val previewContent = when (PreviewContentClassifier.classify(entryFileName, slot.file)) {
                        PreviewContentClassifier.PreviewKind.TEXT -> {
                            val readResult = PreviewContentClassifier.readBoundedUtf8Text(slot.file, maxTextBytes)
                            ArchivePreviewContent.Text(
                                entryPath = safePath,
                                fileName = entryFileName,
                                mimeType = mimeType,
                                totalBytes = totalBytes,
                                contentUriString = contentUri,
                                cacheToken = slot.cacheToken,
                                text = readResult.text,
                                isTruncated = readResult.isTruncated,
                                displayedBytes = readResult.displayedBytes,
                            )
                        }
                        PreviewContentClassifier.PreviewKind.IMAGE -> ArchivePreviewContent.Image(
                            entryPath = safePath,
                            fileName = entryFileName,
                            mimeType = mimeType,
                            totalBytes = totalBytes,
                            contentUriString = contentUri,
                            cacheToken = slot.cacheToken,
                            cachedFilePath = slot.file.absolutePath,
                        )
                        PreviewContentClassifier.PreviewKind.EXTERNAL_ONLY -> ArchivePreviewContent.ExternalOnly(
                            entryPath = safePath,
                            fileName = entryFileName,
                            mimeType = mimeType,
                            totalBytes = totalBytes,
                            contentUriString = contentUri,
                            cacheToken = slot.cacheToken,
                        )
                    }
                    if (isCancelled()) {
                        throw InterruptedOperationException()
                    }
                    keepSlot = true
                    previewContent
                } finally {
                    tempArchive.delete()
                    if (!keepSlot) {
                        previewCacheManager.deleteSlot(slot.cacheToken)
                    }
                }
            } catch (e: InterruptedOperationException) {
                throw CancellationException(e.message).apply { initCause(e) }
            }
        }
    }

    override suspend fun releasePreviewCache(cacheToken: String?) {
        withContext(Dispatchers.IO) {
            if (cacheToken == null) {
                previewCacheManager.cleanupAll()
            } else {
                previewCacheManager.deleteSlot(cacheToken)
            }
        }
    }

    override fun createArchive(
        sources: List<SafSourceItem>,
        destinationUri: String,
        destinationName: String,
        format: ArchiveFormat,
        password: CharArray?,
    ): Flow<OperationProgress> = channelFlow {
        val flowContext = currentCoroutineContext()
        val isCancelled = { !flowContext.isActive }
        val observer = channel.asProgressObserver(OperationType.CREATE)

        var tempOut: File? = null
        try {
            val expandedSources = safGateway.expandInputSources(sources, isCancelled)
            val createdCount = when (format) {
                ArchiveFormat.ZIP -> {
                    tempOut = safGateway.createWorkTempFile("create_", ".zip")
                    val count = zipEngine.create(tempOut, expandedSources, password, isCancelled, observer)
                    safGateway.copyTempFileToUri(tempOut, destinationUri, isCancelled)
                    count
                }
                ArchiveFormat.SEVEN_Z -> {
                    tempOut = safGateway.createWorkTempFile("create_", ".7z")
                    val count = sevenZipEngine.create(tempOut, expandedSources, password, isCancelled, observer)
                    safGateway.copyTempFileToUri(tempOut, destinationUri, isCancelled)
                    count
                }
                ArchiveFormat.TAR,
                ArchiveFormat.GZIP,
                ArchiveFormat.BZIP2,
                ArchiveFormat.XZ,
                ArchiveFormat.LZ4,
                ArchiveFormat.ZSTD -> {
                    tempOut = safGateway.createWorkTempFile("create_", ".${format.primaryExtension}")
                    val count = tempOut.outputStream().use { out ->
                        streamEngine.create(out, format, expandedSources, isCancelled, observer)
                    }
                    safGateway.copyTempFileToUri(tempOut, destinationUri, isCancelled)
                    count
                }
                ArchiveFormat.ISO,
                ArchiveFormat.CAB -> throw ArchiveDomainException(
                    ArchiveError.UnsupportedOperation("${format.displayName} is read-only"),
                )
            }
            safGateway.tryTakePersistablePermission(destinationUri, writeable = true)
            refreshRecentMetadataSafely(destinationUri)
            send(OperationProgress.Succeeded(OperationType.CREATE, destinationName, createdCount))
        } catch (_: InterruptedOperationException) {
            runCatching { safGateway.deleteSafDocument(destinationUri) }
            send(OperationProgress.Cancelled)
        } catch (c: CancellationException) {
            runCatching { safGateway.deleteSafDocument(destinationUri) }
            throw c
        } catch (t: Throwable) {
            send(OperationProgress.Failed(OperationType.CREATE, ArchiveExceptionHandler.handle(t)))
        } finally {
            tempOut?.delete()
        }
    }.flowOn(Dispatchers.IO)

    override fun extractArchive(
        archiveUri: String,
        archiveName: String,
        destinationTreeUri: String,
        selectedPaths: Set<String>?,
        password: CharArray?,
    ): Flow<OperationProgress> = channelFlow {
        val flowContext = currentCoroutineContext()
        val isCancelled = { !flowContext.isActive }
        val observer = channel.asProgressObserver(OperationType.EXTRACT)

        var tempArchive: File? = null
        try {
            val format = resolveFormat(archiveName, archiveUri)
            val target = safGateway.createExtractionTarget(destinationTreeUri, isCancelled)
            tempArchive = safGateway.copyUriToTempFile(
                uriString = archiveUri,
                suffix = ".${format.primaryExtension}",
                isCancelled = isCancelled,
            )
            val engine = selectEngine(format)
            val extractedCount = engine.extract(
                archiveFile = tempArchive,
                format = format,
                fileName = archiveName,
                target = target,
                selectedPaths = selectedPaths,
                password = password,
                isCancelled = isCancelled,
                observer = observer,
            )
            send(OperationProgress.Succeeded(OperationType.EXTRACT, archiveName, extractedCount))
        } catch (_: InterruptedOperationException) {
            send(OperationProgress.Cancelled)
        } catch (c: CancellationException) {
            throw c
        } catch (t: Throwable) {
            send(OperationProgress.Failed(OperationType.EXTRACT, ArchiveExceptionHandler.handle(t)))
        } finally {
            tempArchive?.delete()
        }
    }.flowOn(Dispatchers.IO)

    override fun addEntries(
        archiveUri: String,
        archiveName: String,
        sources: List<SafSourceItem>,
        password: CharArray?,
    ): Flow<OperationProgress> = modifyArchiveFlow(
        operationType = OperationType.ADD_ENTRIES,
        archiveUri = archiveUri,
        archiveName = archiveName,
        unsupportedVerb = "Adding files",
    ) { format, tempIn, isCancelled, observer ->
        val expanded = safGateway.expandInputSources(sources, isCancelled)
        when (format) {
            ArchiveFormat.ZIP -> {
                val added = zipEngine.addEntries(tempIn, expanded, password, isCancelled, observer)
                zipEngine.verifyArchive(tempIn, password, isCancelled = isCancelled)
                safGateway.copyTempFileToUri(tempIn, archiveUri, isCancelled)
                added
            }
            ArchiveFormat.SEVEN_Z -> {
                if (sevenZipEngine.isHeaderEncrypted(tempIn)) {
                    throw ArchiveDomainException(
                        ArchiveError.UnsupportedOperation(SevenZipArchiveEngine.HEADER_ENCRYPTED_READ_ONLY_REASON),
                    )
                }
                val tempOut = safGateway.createWorkTempFile("add_", ".7z")
                try {
                    val added = sevenZipEngine.addEntries(tempIn, tempOut, expanded, password, isCancelled, observer)
                    sevenZipEngine.verifyArchive(tempOut, password, isCancelled)
                    safGateway.copyTempFileToUri(tempOut, archiveUri, isCancelled)
                    added
                } finally {
                    tempOut.delete()
                }
            }
            ArchiveFormat.TAR -> {
                val tempOut = safGateway.createWorkTempFile("add_", ".tar")
                try {
                    val added = streamEngine.addTarEntries(tempIn, tempOut, expanded, isCancelled, observer)
                    streamEngine.verifyTarArchive(tempOut, isCancelled)
                    safGateway.copyTempFileToUri(tempOut, archiveUri, isCancelled)
                    added
                } finally {
                    tempOut.delete()
                }
            }
            else -> throw ArchiveDomainException(ArchiveError.UnsupportedOperation(format.displayName))
        }
    }

    override fun deleteEntries(
        archiveUri: String,
        archiveName: String,
        entryPaths: Set<String>,
        password: CharArray?,
    ): Flow<OperationProgress> = modifyArchiveFlow(
        operationType = OperationType.DELETE_ENTRIES,
        archiveUri = archiveUri,
        archiveName = archiveName,
        unsupportedVerb = "Deleting entries",
    ) { format, tempIn, isCancelled, observer ->
        when (format) {
            ArchiveFormat.ZIP -> {
                val removed = zipEngine.deleteEntries(tempIn, entryPaths, password, isCancelled, observer)
                zipEngine.verifyArchive(tempIn, password, isCancelled = isCancelled)
                safGateway.copyTempFileToUri(tempIn, archiveUri, isCancelled)
                removed
            }
            ArchiveFormat.SEVEN_Z -> {
                if (sevenZipEngine.isHeaderEncrypted(tempIn)) {
                    throw ArchiveDomainException(
                        ArchiveError.UnsupportedOperation(SevenZipArchiveEngine.HEADER_ENCRYPTED_READ_ONLY_REASON),
                    )
                }
                val tempOut = safGateway.createWorkTempFile("del_", ".7z")
                try {
                    val removed = sevenZipEngine.deleteEntries(tempIn, tempOut, entryPaths, password, isCancelled, observer)
                    sevenZipEngine.verifyArchive(tempOut, password, isCancelled)
                    safGateway.copyTempFileToUri(tempOut, archiveUri, isCancelled)
                    removed
                } finally {
                    tempOut.delete()
                }
            }
            ArchiveFormat.TAR -> {
                val tempOut = safGateway.createWorkTempFile("del_", ".tar")
                try {
                    val removed = streamEngine.deleteTarEntries(tempIn, tempOut, entryPaths, isCancelled, observer)
                    streamEngine.verifyTarArchive(tempOut, isCancelled)
                    safGateway.copyTempFileToUri(tempOut, archiveUri, isCancelled)
                    removed
                } finally {
                    tempOut.delete()
                }
            }
            else -> throw ArchiveDomainException(ArchiveError.UnsupportedOperation(format.displayName))
        }
    }

    override fun observeRecentArchives(): Flow<List<ArchiveMetadata>> = recentState.asStateFlow()

    override suspend fun addRecentArchive(metadata: ArchiveMetadata) {
        withContext(Dispatchers.IO) {
            recentMutex.withLock {
                val updated = (listOf(metadata) + recentState.value.filterNot { it.uriString == metadata.uriString })
                    .take(MAX_RECENT_ITEMS)
                recentState.value = updated
                saveRecentToDisk(updated)
            }
        }
    }

    override suspend fun removeRecentArchive(uriString: String) {
        withContext(Dispatchers.IO) {
            recentMutex.withLock {
                val updated = recentState.value.filterNot { it.uriString == uriString }
                recentState.value = updated
                saveRecentToDisk(updated)
            }
        }
    }

    override suspend fun bulkRemoveRecentArchives(
        uriStrings: Set<String>,
        deleteBackingFiles: Boolean,
    ): ArchiveResult<BulkDeleteResult> = withContext(Dispatchers.IO) {
        if (uriStrings.isEmpty()) {
            return@withContext ArchiveResult.Success(BulkDeleteResult(0, 0, emptyList()))
        }
        var deletedCount = 0
        val failedUris = mutableListOf<String>()
        var firstFailure: Throwable? = null

        if (deleteBackingFiles) {
            for (uriString in uriStrings) {
                try {
                    if (safGateway.deleteSafDocument(uriString)) {
                        deletedCount++
                    } else {
                        failedUris += uriString
                    }
                } catch (t: Throwable) {
                    if (t is CancellationException) throw t
                    if (firstFailure == null) firstFailure = t
                    failedUris += uriString
                }
            }
        }

        val failedSet = failedUris.toSet()
        val removedCount = recentMutex.withLock {
            val before = recentState.value
            val urisToRemove = if (deleteBackingFiles) uriStrings - failedSet else uriStrings
            val updated = before.filterNot { it.uriString in urisToRemove }
            val removed = before.size - updated.size
            recentState.value = updated
            saveRecentToDisk(updated)
            removed
        }

        if (deleteBackingFiles && failedUris.isNotEmpty()) {
            val detail = buildString {
                append("Failed to delete ${failedUris.size} of ${uriStrings.size} SAF archive file(s)")
                firstFailure?.let { append(": ${it::class.java.simpleName}: ${it.message}") }
            }
            ArchiveResult.Error(ArchiveError.AccessDenied(detail))
        } else {
            ArchiveResult.Success(
                BulkDeleteResult(
                    removedFromListCount = removedCount,
                    deletedBackingFilesCount = deletedCount,
                    failedBackingUris = failedUris,
                ),
            )
        }
    }

    override suspend fun inspectArchiveMetadata(uriString: String): ArchiveResult<ArchiveMetadata> =
        withContext(Dispatchers.IO) {
            ArchiveExceptionHandler.runCatchingResult {
                safGateway.tryTakePersistablePermission(uriString, writeable = true)
                safGateway.inspectArchiveMetadata(uriString)
                    ?: throw ArchiveDomainException(ArchiveError.UnsupportedFormat(uriString))
            }
        }

    override suspend fun resolveSafSources(uris: List<String>, isTree: Boolean): ArchiveResult<List<SafSourceItem>> =
        withContext(Dispatchers.IO) {
            ArchiveExceptionHandler.runCatchingResult {
                safGateway.resolveSafSources(uris, isTree)
            }
        }

    private fun modifyArchiveFlow(
        operationType: OperationType,
        archiveUri: String,
        archiveName: String,
        unsupportedVerb: String,
        block: suspend (
            format: ArchiveFormat,
            tempIn: File,
            isCancelled: () -> Boolean,
            observer: ProgressObserver,
        ) -> Int,
    ): Flow<OperationProgress> = channelFlow {
        val flowContext = currentCoroutineContext()
        val isCancelled = { !flowContext.isActive }
        val observer = channel.asProgressObserver(operationType)

        var tempIn: File? = null
        try {
            val format = resolveFormat(archiveName, archiveUri)
            if (!format.canModifyEntries) {
                throw ArchiveDomainException(
                    ArchiveError.UnsupportedOperation("$unsupportedVerb is not supported for ${format.displayName}"),
                )
            }
            tempIn = safGateway.copyUriToTempFile(archiveUri, ".${format.primaryExtension}", isCancelled)
            val count = block(format, tempIn, isCancelled, observer)
            refreshRecentMetadataSafely(archiveUri)
            send(OperationProgress.Succeeded(operationType, archiveName, count))
        } catch (_: InterruptedOperationException) {
            send(OperationProgress.Cancelled)
        } catch (c: CancellationException) {
            throw c
        } catch (t: Throwable) {
            send(OperationProgress.Failed(operationType, ArchiveExceptionHandler.handle(t)))
        } finally {
            tempIn?.delete()
        }
    }.flowOn(Dispatchers.IO)

    private fun resolveFormat(archiveName: String, archiveUri: String): ArchiveFormat =
        ArchiveFormat.fromFileName(archiveName)
            ?: safGateway.inspectArchiveMetadata(archiveUri)?.format
            ?: throw ArchiveDomainException(ArchiveError.UnsupportedFormat(archiveName.ifBlank { archiveUri }))

    private suspend fun refreshRecentMetadataSafely(uriString: String) {
        runCatching { safGateway.inspectArchiveMetadata(uriString) }
            .getOrNull()
            ?.let { addRecentArchive(it) }
    }

    private fun SendChannel<OperationProgress>.asProgressObserver(
        operationType: OperationType,
    ): ProgressObserver = ProgressObserver { processed, total, entry, completed, totalEntries ->
        trySend(
            OperationProgress.Running(
                operationType = operationType,
                processedBytes = processed,
                totalBytes = total,
                currentEntry = entry,
                completedEntries = completed,
                totalEntries = totalEntries,
            ),
        )
    }

    private fun selectEngine(format: ArchiveFormat): ArchiveFormatEngine = when {
        zipEngine.supports(format) -> zipEngine
        sevenZipEngine.supports(format) -> sevenZipEngine
        streamEngine.supports(format) -> streamEngine
        libarchiveEngine.supports(format) -> libarchiveEngine
        else -> throw ArchiveDomainException(ArchiveError.UnsupportedFormat(format.displayName))
    }

    private fun loadRecentFromDisk(): List<ArchiveMetadata> {
        if (!recentFile.exists()) return emptyList()
        return runCatching {
            val arr = JSONArray(recentFile.readText(Charsets.UTF_8))
            buildList {
                for (i in 0 until arr.length()) {
                    val obj = arr.getJSONObject(i)
                    val formatName = obj.getString("format")
                    val format = ArchiveFormat.entries.firstOrNull { it.name == formatName } ?: continue
                    add(
                        ArchiveMetadata(
                            uriString = obj.getString("uri"),
                            displayName = obj.getString("name"),
                            sizeBytes = obj.optLong("size", 0L),
                            format = format,
                            lastOpenedMillis = obj.optLong("openedAt", 0L),
                        ),
                    )
                }
            }
        }.getOrDefault(emptyList())
    }

    private fun saveRecentToDisk(items: List<ArchiveMetadata>) {
        runCatching {
            val arr = JSONArray()
            items.forEach { item ->
                arr.put(
                    JSONObject().apply {
                        put("uri", item.uriString)
                        put("name", item.displayName)
                        put("size", item.sizeBytes)
                        put("format", item.format.name)
                        put("openedAt", item.lastOpenedMillis)
                    },
                )
            }
            val parentDir = recentFile.parentFile?.apply { mkdirs() }
            val stagedFile = File.createTempFile(".recent_", ".tmp", parentDir)
            try {
                stagedFile.writeText(arr.toString(), Charsets.UTF_8)
                replaceFileAtomically(stagedFile, recentFile)
            } finally {
                if (stagedFile.exists()) {
                    stagedFile.delete()
                }
            }
        }
    }

    private class SingleEntryPreviewTarget(
        private val expectedPath: String,
        private val destinationFile: File,
    ) : ExtractionTarget {
        var matchedFile: Boolean = false
            private set

        override fun ensureDirectory(relativePath: String) {
            val safe = ZipSlipGuard.sanitizeEntryPath(relativePath)
            if (safe == expectedPath) {
                throw ArchiveDomainException(
                    ArchiveError.UnsupportedOperation("Cannot preview directory: $safe"),
                )
            }
        }

        override fun openOutputStream(relativePath: String): OutputStream {
            val safe = ZipSlipGuard.sanitizeEntryPath(relativePath)
            if (safe != expectedPath) {
                return NoOpOutputStream
            }
            matchedFile = true
            val parentDir = destinationFile.parentFile?.apply { mkdirs() }
            val tempFile = File.createTempFile(".preview_", ".tmp", parentDir)
            return StagedOutputStream(tempFile) { staged ->
                replaceFileAtomically(staged, destinationFile)
            }
        }
    }

    private companion object {
        const val RECENT_ARCHIVES_FILE = "recent_archives.json"
        const val MAX_RECENT_ITEMS = 25
    }
}
