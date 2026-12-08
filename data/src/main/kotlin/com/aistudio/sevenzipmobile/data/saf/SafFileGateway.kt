package com.aistudio.sevenzipmobile.data.saf

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import androidx.core.net.toUri
import android.system.ErrnoException
import android.system.OsConstants
import android.webkit.MimeTypeMap
import androidx.documentfile.provider.DocumentFile
import com.aistudio.sevenzipmobile.data.engine.ArchiveInputSource
import com.aistudio.sevenzipmobile.data.engine.ExtractionTarget
import com.aistudio.sevenzipmobile.data.engine.InterruptedOperationException
import com.aistudio.sevenzipmobile.data.engine.StagedOutputStream
import com.aistudio.sevenzipmobile.data.engine.copyStreamWithProgress
import com.aistudio.sevenzipmobile.data.engine.replaceFileAtomically
import com.aistudio.sevenzipmobile.domain.model.ArchiveError
import com.aistudio.sevenzipmobile.domain.model.ArchiveFormat
import com.aistudio.sevenzipmobile.domain.model.ArchiveMetadata
import com.aistudio.sevenzipmobile.domain.model.SafSourceItem
import com.aistudio.sevenzipmobile.domain.security.ArchiveDomainException
import com.aistudio.sevenzipmobile.domain.security.ZipSlipGuard
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileOutputStream
import java.io.FilterOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class SafFileGateway @Inject constructor(
    @ApplicationContext private val context: Context,
) {
    private val resolver = context.contentResolver

    private val protectedAppDirs: List<File> by lazy {
        buildList<File> {
            context.applicationInfo?.dataDir?.takeIf { it.isNotBlank() }?.let { add(File(it)) }
            add(context.dataDir)
            add(context.filesDir)
            add(context.noBackupFilesDir)
            add(context.cacheDir)
            add(context.codeCacheDir)
            runCatching { context.createDeviceProtectedStorageContext()?.dataDir }
                .getOrNull()
                ?.let(::add)
        }.mapNotNull { dir -> runCatching { dir.canonicalFile }.getOrNull() }.distinct()
    }

    /**
     * Resolves a local `file://` URI and blocks confused-deputy access into the app's own
     * private data directories (Keystore fallback keys, WorkManager payloads, private caches).
     */
    internal fun resolveSafeLocalFile(uri: Uri, errorContext: String): File {
        val path = uri.path?.takeIf { it.isNotBlank() }
            ?: throw ArchiveDomainException(ArchiveError.AccessDenied("Invalid file path: $errorContext"))
        val canonical = try {
            File(path).canonicalFile
        } catch (e: IOException) {
            throw ArchiveDomainException(ArchiveError.AccessDenied("Cannot resolve file path: $errorContext"), e)
        }
        val blocked = protectedAppDirs.any { protectedDir ->
            val prefix = if (protectedDir.path.endsWith(File.separator)) {
                protectedDir.path
            } else {
                protectedDir.path + File.separator
            }
            canonical.path == protectedDir.path || canonical.path.startsWith(prefix)
        }
        if (blocked) {
            throw ArchiveDomainException(
                ArchiveError.AccessDenied("Access to internal application storage via file URI is blocked"),
            )
        }
        return canonical
    }

    /**
     * Removes stale temporary work files left behind after an OS process kill or crash.
     */
    fun cleanupStaleWorkFiles(maxAgeMs: Long = STALE_WORK_TEMP_MAX_AGE_MS) {
        runCatching {
            val dir = File(context.cacheDir, WORK_TEMP_DIR_NAME)
            val files = dir.listFiles() ?: return
            val cutoff = System.currentTimeMillis() - maxAgeMs
            for (file in files) {
                if (file.lastModified() < cutoff) {
                    file.deleteRecursively()
                }
            }
        }
    }

    fun tryTakePersistablePermission(uriString: String, writeable: Boolean = false) {
        val uri = uriString.toUri()
        if (uri.scheme == "file") return
        runCatching {
            resolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        if (writeable) {
            runCatching {
                resolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
                )
            }
        }
    }

    fun deleteSafDocument(uriString: String): Boolean {
        val uri = uriString.toUri()
        if (uri.scheme == "file") {
            val file = resolveSafeLocalFile(uri, uriString)
            return !file.exists() || file.delete()
        }
        val doc = DocumentFile.fromSingleUri(context, uri) ?: return false
        return !doc.exists() || doc.delete()
    }

    fun inspectArchiveMetadata(uriString: String): ArchiveMetadata? {
        val headerSample = readHeaderSample(uriString, ArchiveFormat.MAX_SIGNATURE_SNIFF_BYTES)
        val uri = uriString.toUri()
        val (queriedName, size) = queryNameAndSize(uri)
        val mimeType = runCatching { resolver.getType(uri) }.getOrNull()
        val formatFromName = ArchiveFormat.fromFileName(queriedName)
        val format = formatFromName
            ?: ArchiveFormat.fromMimeType(mimeType)
            ?: ArchiveFormat.detectByHeader(headerSample)
            ?: return null
        val preferredExt = ArchiveFormat.preferredExtensionForMimeType(mimeType, format)
        val displayName = when {
            queriedName.isNotBlank() && formatFromName != null -> queriedName
            queriedName.isNotBlank() -> "$queriedName.$preferredExt"
            else -> "archive.$preferredExt"
        }
        return ArchiveMetadata(
            uriString = uriString,
            displayName = displayName,
            sizeBytes = size,
            format = format,
            lastOpenedMillis = System.currentTimeMillis(),
        )
    }

    fun resolveSafSources(uris: List<String>, isTree: Boolean): List<SafSourceItem> {
        return uris.mapNotNull { uriStr ->
            val uri = uriStr.toUri()
            if (isTree) {
                val doc = DocumentFile.fromTreeUri(context, uri) ?: return@mapNotNull null
                SafSourceItem(
                    uriString = uriStr,
                    displayName = doc.name?.takeIf { it.isNotBlank() } ?: "folder",
                    isDirectory = true,
                    sizeBytes = 0L,
                )
            } else {
                val (name, size) = queryNameAndSize(uri)
                SafSourceItem(
                    uriString = uriStr,
                    displayName = name.ifBlank { "file" },
                    isDirectory = false,
                    sizeBytes = size,
                )
            }
        }
    }

    fun expandInputSources(
        sources: List<SafSourceItem>,
        isCancelled: () -> Boolean = { false },
    ): List<ArchiveInputSource> {
        val expanded = ArrayList<ArchiveInputSource>()
        val usedRootNames = HashSet<String>()
        for (source in sources) {
            if (isCancelled()) throw InterruptedOperationException()
            val uri = source.uriString.toUri()
            if (source.isDirectory) {
                if (uri.scheme == "file") {
                    val dirFile = resolveSafeLocalFile(uri, source.uriString).takeIf { it.isDirectory } ?: continue
                    val rootName = deduplicateRootName(
                        rawName = dirFile.name.ifBlank { source.displayName },
                        isDirectory = true,
                        usedNamesLower = usedRootNames,
                    )
                    expanded += ArchiveInputSource(
                        archiveRelativePath = rootName,
                        isDirectory = true,
                        sizeBytes = 0L,
                        lastModifiedMillis = dirFile.lastModified(),
                        openStream = { ByteArrayInputStream(ByteArray(0)) },
                    )
                    walkFileDirectory(dirFile, rootName, expanded, isCancelled)
                } else {
                    val treeDoc = DocumentFile.fromTreeUri(context, uri) ?: continue
                    val rawRootName = treeDoc.name?.takeIf { it.isNotBlank() } ?: source.displayName
                    val rootName = deduplicateRootName(rawRootName, isDirectory = true, usedRootNames)
                    expanded += ArchiveInputSource(
                        archiveRelativePath = rootName,
                        isDirectory = true,
                        sizeBytes = 0L,
                        lastModifiedMillis = treeDoc.lastModified(),
                        openStream = { ByteArrayInputStream(ByteArray(0)) },
                    )
                    walkDocumentTree(treeDoc, rootName, expanded, isCancelled)
                }
            } else {
                val (name, size) = queryNameAndSize(uri)
                val safeName = deduplicateRootName(
                    rawName = name.ifBlank { source.displayName },
                    isDirectory = false,
                    usedNamesLower = usedRootNames,
                )
                val lastMod = if (uri.scheme == "file") {
                    resolveSafeLocalFile(uri, source.uriString).lastModified()
                } else {
                    DocumentFile.fromSingleUri(context, uri)?.lastModified() ?: System.currentTimeMillis()
                }
                expanded += ArchiveInputSource(
                    archiveRelativePath = safeName,
                    isDirectory = false,
                    sizeBytes = if (size > 0L) size else source.sizeBytes,
                    lastModifiedMillis = lastMod,
                    openStream = {
                        openInputStream(source.uriString)
                    },
                )
            }
        }
        return expanded
    }

    fun openInputStream(uriString: String): InputStream {
        val uri = uriString.toUri()
        return try {
            if (uri.scheme == "file") {
                resolveSafeLocalFile(uri, uriString).inputStream()
            } else {
                resolver.openInputStream(uri)
                    ?: throw ArchiveDomainException(ArchiveError.AccessDenied("Cannot open input stream: $uriString"))
            }
        } catch (t: Throwable) {
            throw translatePlatformIoThrowable(t)
        }
    }

    fun openOutputStream(uriString: String): OutputStream =
        openTruncatedOutputStream(uriString.toUri(), uriString)

    fun createWorkTempFile(prefix: String, suffix: String): File {
        val dir = File(context.cacheDir, WORK_TEMP_DIR_NAME).apply { mkdirs() }
        return File.createTempFile(prefix, suffix, dir)
    }

    fun copyUriToTempFile(
        uriString: String,
        suffix: String,
        isCancelled: () -> Boolean = { false },
    ): File {
        val tempFile = createWorkTempFile("in_", suffix)
        try {
            openInputStream(uriString).use { input ->
                tempFile.outputStream().use { output ->
                    copyStreamWithProgress(
                        input = input,
                        output = output,
                        isCancelled = isCancelled,
                        onChunkCopied = {},
                    )
                }
            }
            return tempFile
        } catch (t: Throwable) {
            tempFile.delete()
            throw translatePlatformIoThrowable(t)
        }
    }

    /**
     * Commits a verified temporary archive file to a SAF or file destination URI.
     * When [allowCancelAfterTruncate] is false (default for modifying an existing user archive),
     * cancellation is checked before truncating the target URI, and once truncation starts the
     * commit completes atomically to prevent corrupting or zeroing the user's archive.
     */
    fun copyTempFileToUri(
        tempFile: File,
        destinationUriString: String,
        isCancelled: () -> Boolean = { false },
        allowCancelAfterTruncate: Boolean = false,
    ) {
        if (isCancelled()) throw InterruptedOperationException()
        val uri = destinationUriString.toUri()
        try {
            if (uri.scheme == "file") {
                val destFile = resolveSafeLocalFile(uri, destinationUriString)
                val staged = File.createTempFile(".commit_", ".tmp", destFile.parentFile?.apply { mkdirs() })
                try {
                    tempFile.inputStream().use { input ->
                        staged.outputStream().use { output ->
                            copyStreamWithProgress(
                                input = input,
                                output = output,
                                isCancelled = isCancelled,
                                onChunkCopied = {},
                            )
                        }
                    }
                    replaceFileAtomically(staged, destFile)
                } finally {
                    if (staged.exists()) staged.delete()
                }
                return
            }
            val commitCancellationCheck: () -> Boolean = if (allowCancelAfterTruncate) {
                isCancelled
            } else {
                { false }
            }
            tempFile.inputStream().use { input ->
                openTruncatedOutputStream(uri, destinationUriString).use { output ->
                    copyStreamWithProgress(
                        input = input,
                        output = output,
                        isCancelled = commitCancellationCheck,
                        onChunkCopied = {},
                    )
                }
            }
        } catch (t: Throwable) {
            throw translatePlatformIoThrowable(t)
        }
    }

    fun createExtractionTarget(
        destinationTreeUri: String,
        isCancelled: () -> Boolean = { false },
    ): ExtractionTarget {
        val uri = destinationTreeUri.toUri()
        if (uri.scheme == "file") {
            val dir = resolveSafeLocalFile(uri, destinationTreeUri)
            return com.aistudio.sevenzipmobile.data.engine.FileExtractionTarget(dir)
        }
        val rootDoc = DocumentFile.fromTreeUri(context, uri)
            ?: throw ArchiveDomainException(ArchiveError.AccessDenied("Invalid destination tree URI"))
        if (!rootDoc.canWrite()) {
            throw ArchiveDomainException(ArchiveError.AccessDenied("Destination folder is not writable"))
        }
        return SafExtractionTarget(rootDoc, isCancelled)
    }

    private fun readHeaderSample(uriString: String, maxBytes: Int): ByteArray {
        val buffer = ByteArray(maxBytes)
        var offset = 0
        openInputStream(uriString).use { input ->
            while (offset < maxBytes) {
                val read = input.read(buffer, offset, maxBytes - offset)
                if (read <= 0) break
                offset += read
            }
        }
        return if (offset == buffer.size) buffer else buffer.copyOf(offset)
    }

    private fun deduplicateRootName(
        rawName: String,
        isDirectory: Boolean,
        usedNamesLower: MutableSet<String>,
    ): String {
        val baseCandidate = rawName.trim().ifBlank { if (isDirectory) "folder" else "file" }
        if (usedNamesLower.add(baseCandidate.lowercase())) {
            return baseCandidate
        }
        val dotIndex = if (!isDirectory) baseCandidate.lastIndexOf('.') else -1
        val stem = if (dotIndex > 0) baseCandidate.substring(0, dotIndex) else baseCandidate
        val ext = if (dotIndex > 0) baseCandidate.substring(dotIndex) else ""
        var counter = 1
        while (true) {
            val candidate = "$stem ($counter)$ext"
            if (usedNamesLower.add(candidate.lowercase())) {
                return candidate
            }
            counter++
        }
    }

    private fun walkFileDirectory(
        dir: File,
        prefix: String,
        out: MutableList<ArchiveInputSource>,
        isCancelled: () -> Boolean,
    ) {
        if (isCancelled()) throw InterruptedOperationException()
        val children = dir.listFiles().orEmpty()
        for (child in children) {
            if (isCancelled()) throw InterruptedOperationException()
            val relPath = "$prefix/${child.name}"
            if (child.isDirectory) {
                out += ArchiveInputSource(
                    archiveRelativePath = relPath,
                    isDirectory = true,
                    sizeBytes = 0L,
                    lastModifiedMillis = child.lastModified(),
                    openStream = { ByteArrayInputStream(ByteArray(0)) },
                )
                walkFileDirectory(child, relPath, out, isCancelled)
            } else {
                out += ArchiveInputSource(
                    archiveRelativePath = relPath,
                    isDirectory = false,
                    sizeBytes = child.length().coerceAtLeast(0L),
                    lastModifiedMillis = child.lastModified(),
                    openStream = { child.inputStream() },
                )
            }
        }
    }

    private fun walkDocumentTree(
        dir: DocumentFile,
        prefix: String,
        out: MutableList<ArchiveInputSource>,
        isCancelled: () -> Boolean,
    ) {
        if (isCancelled()) throw InterruptedOperationException()
        val children = dir.listFiles()
        for (child in children) {
            if (isCancelled()) throw InterruptedOperationException()
            val childName = child.name ?: continue
            val relPath = "$prefix/$childName"
            if (child.isDirectory) {
                out += ArchiveInputSource(
                    archiveRelativePath = relPath,
                    isDirectory = true,
                    sizeBytes = 0L,
                    lastModifiedMillis = child.lastModified(),
                    openStream = { ByteArrayInputStream(ByteArray(0)) },
                )
                walkDocumentTree(child, relPath, out, isCancelled)
            } else {
                val size = child.length().coerceAtLeast(0L)
                val childUri = child.uri
                out += ArchiveInputSource(
                    archiveRelativePath = relPath,
                    isDirectory = false,
                    sizeBytes = size,
                    lastModifiedMillis = child.lastModified(),
                    openStream = {
                        resolver.openInputStream(childUri)
                            ?: throw ArchiveDomainException(ArchiveError.AccessDenied("Cannot read tree item: $childUri"))
                    },
                )
            }
        }
    }

    private fun openTruncatedOutputStream(uri: Uri, errorContext: String): OutputStream {
        try {
            if (uri.scheme == "file") {
                val file = resolveSafeLocalFile(uri, errorContext)
                file.parentFile?.mkdirs()
                return FileOutputStream(file, false)
            }

            val descriptor = openWritableDescriptor(uri)
            if (descriptor != null) {
                try {
                    val fos = FileOutputStream(descriptor.fileDescriptor)
                    runCatching {
                        fos.channel.truncate(0L)
                        fos.channel.position(0L)
                    }
                    return object : FilterOutputStream(fos) {
                        override fun write(b: ByteArray, off: Int, len: Int) {
                            try {
                                out.write(b, off, len)
                            } catch (t: Throwable) {
                                throw translatePlatformIoThrowable(t)
                            }
                        }

                        override fun close() {
                            try {
                                runCatching { fos.fd.sync() }
                                super.close()
                            } finally {
                                runCatching { descriptor.close() }
                            }
                        }
                    }
                } catch (t: Throwable) {
                    runCatching { descriptor.close() }
                    throw t
                }
            }

            for (mode in listOf("wt", "rwt", "w")) {
                val stream = runCatching { resolver.openOutputStream(uri, mode) }
                    .onFailure { if (it is SecurityException) throw it }
                    .getOrNull()
                if (stream != null) return stream
            }

            return resolver.openOutputStream(uri)
                ?: throw ArchiveDomainException(ArchiveError.AccessDenied("Cannot open output stream: $errorContext"))
        } catch (t: Throwable) {
            throw translatePlatformIoThrowable(t)
        }
    }

    private fun openWritableDescriptor(uri: Uri) =
        runCatching { resolver.openFileDescriptor(uri, "rwt") }
            .onFailure { if (it is SecurityException) throw it }
            .getOrNull()
            ?: runCatching { resolver.openFileDescriptor(uri, "rw") }
                .onFailure { if (it is SecurityException) throw it }
                .getOrNull()

    private fun translatePlatformIoThrowable(throwable: Throwable): Throwable {
        if (throwable is ArchiveDomainException || throwable is InterruptedOperationException) {
            return throwable
        }
        val errnoEx = generateSequence(throwable) { it.cause }
            .filterIsInstance<ErrnoException>()
            .firstOrNull()
            ?: return throwable
        val detail = "${errnoEx::class.java.simpleName}: ${errnoEx.message ?: "errno=${errnoEx.errno}"}"
        return when (errnoEx.errno) {
            OsConstants.ENOSPC,
            OsConstants.EDQUOT,
            OsConstants.EFBIG -> ArchiveDomainException(ArchiveError.InsufficientSpace(detail), throwable)
            OsConstants.EACCES,
            OsConstants.EPERM,
            OsConstants.EROFS -> ArchiveDomainException(ArchiveError.AccessDenied(detail), throwable)
            OsConstants.EIO -> ArchiveDomainException(ArchiveError.IoFailure(errnoEx.message, detail), throwable)
            else -> throwable
        }
    }

    private fun queryNameAndSize(uri: Uri): Pair<String, Long> {
        if (uri.scheme == "file") {
            val file = resolveSafeLocalFile(uri, uri.toString())
            return file.name to file.length().coerceAtLeast(0L)
        }
        var name = ""
        var size = 0L
        runCatching {
            resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)
                ?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                        val sizeIdx = cursor.getColumnIndex(OpenableColumns.SIZE)
                        if (nameIdx >= 0) name = cursor.getString(nameIdx).orEmpty()
                        if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) size = cursor.getLong(sizeIdx)
                    }
                }
        }
        if (name.isBlank()) {
            name = DocumentFile.fromSingleUri(context, uri)?.name.orEmpty()
        }
        if (name.isBlank()) {
            name = Uri.decode(uri.lastPathSegment.orEmpty()).substringAfterLast('/').substringAfterLast(':')
        }
        return name.trim() to size.coerceAtLeast(0L)
    }

    private inner class SafExtractionTarget(
        private val rootDoc: DocumentFile,
        private val isCancelled: () -> Boolean,
    ) : ExtractionTarget {
        private val dirCache = HashMap<String, DocumentFile>()
        private val childCacheByDirKey = HashMap<String, MutableMap<String, DocumentFile>>()

        override fun ensureDirectory(relativePath: String) {
            if (isCancelled()) throw InterruptedOperationException()
            val segments = ZipSlipGuard.sanitizeSegments(relativePath)
            resolveOrCreateDirectory(segments)
        }

        override fun openOutputStream(relativePath: String): OutputStream {
            if (isCancelled()) throw InterruptedOperationException()
            val segments = ZipSlipGuard.sanitizeSegments(relativePath)
            val fileName = segments.last()
            val parentSegments = segments.dropLast(1)
            val parentKey = parentSegments.joinToString("/")
            val parentDir = if (parentSegments.isEmpty()) {
                rootDoc
            } else {
                resolveOrCreateDirectory(parentSegments)
            }
            val extension = fileName.substringAfterLast('.', "").lowercase()
            val mimeType = MimeTypeMap.getSingleton()
                .getMimeTypeFromExtension(extension)
                ?: DEFAULT_BINARY_MIME
            val tempFile = createWorkTempFile("saf_extract_", ".tmp")
            return StagedOutputStream(tempFile) { stagedFile ->
                commitStagedFileToSaf(
                    stagedFile = stagedFile,
                    parentDir = parentDir,
                    parentKey = parentKey,
                    fileName = fileName,
                    mimeType = mimeType,
                    relativePath = relativePath,
                )
            }
        }

        private fun commitStagedFileToSaf(
            stagedFile: File,
            parentDir: DocumentFile,
            parentKey: String,
            fileName: String,
            mimeType: String,
            relativePath: String,
        ) {
            if (isCancelled()) throw InterruptedOperationException()
            val childrenMap = getOrLoadChildren(parentKey, parentDir)
            val safeLeaf = sanitizeSafLeafName(fileName)
            val existing = (childrenMap[fileName] ?: childrenMap[safeLeaf])?.takeIf { !it.isDirectory }
            val targetDoc = existing
                ?: createDocumentResilient(parentDir, mimeType, fileName, safeLeaf)
                ?: throw IOException("Failed to create SAF file: $relativePath")
            childrenMap[targetDoc.name ?: safeLeaf] = targetDoc
            val out = openTruncatedOutputStream(targetDoc.uri, relativePath)
            stagedFile.inputStream().use { input ->
                out.use { output ->
                    copyStreamWithProgress(
                        input = input,
                        output = output,
                        isCancelled = isCancelled,
                        onChunkCopied = {},
                    )
                }
            }
        }

        private fun createDocumentResilient(
            parentDir: DocumentFile,
            mimeType: String,
            originalName: String,
            sanitizedName: String,
        ): DocumentFile? =
            parentDir.createFile(DEFAULT_BINARY_MIME, originalName)
                ?: parentDir.createFile(mimeType, originalName)
                ?: if (sanitizedName != originalName) {
                    parentDir.createFile(DEFAULT_BINARY_MIME, sanitizedName)
                        ?: parentDir.createFile(mimeType, sanitizedName)
                } else {
                    null
                }

        private fun resolveOrCreateDirectory(segments: List<String>): DocumentFile {
            var current = rootDoc
            var parentKey = ""
            val keyBuilder = StringBuilder()
            for (segment in segments) {
                if (isCancelled()) throw InterruptedOperationException()
                if (keyBuilder.isNotEmpty()) keyBuilder.append('/')
                keyBuilder.append(segment)
                val currentKey = keyBuilder.toString()
                val cached = dirCache[currentKey]
                if (cached != null) {
                    current = cached
                    parentKey = currentKey
                    continue
                }
                val children = getOrLoadChildren(parentKey, current)
                val safeSegment = sanitizeSafLeafName(segment)
                val existing = (children[segment] ?: children[safeSegment])?.takeIf { it.isDirectory }
                val next = existing
                    ?: current.createDirectory(segment)
                    ?: (if (safeSegment != segment) current.createDirectory(safeSegment) else null)
                    ?: throw IOException("Failed to create SAF directory: $currentKey")
                children[next.name ?: safeSegment] = next
                dirCache[currentKey] = next
                current = next
                parentKey = currentKey
            }
            return current
        }

        private fun getOrLoadChildren(
            dirKey: String,
            dir: DocumentFile,
        ): MutableMap<String, DocumentFile> =
            childCacheByDirKey.getOrPut(dirKey) {
                val map = HashMap<String, DocumentFile>()
                for (child in dir.listFiles()) {
                    val childName = child.name ?: continue
                    map[childName] = child
                }
                map
            }

        private fun sanitizeSafLeafName(name: String): String {
            val cleaned = buildString(name.length) {
                for (ch in name) {
                    if (ch in FAT_RESERVED_CHARS || ch.code < 0x20) {
                        append('_')
                    } else {
                        append(ch)
                    }
                }
            }.trimEnd('.', ' ')
            return cleaned.ifBlank { "item" }
        }
    }

    private companion object {
        const val WORK_TEMP_DIR_NAME = "archive_work"
        const val DEFAULT_BINARY_MIME = "application/octet-stream"
        const val FAT_RESERVED_CHARS = ":*?\"<>|"
        const val STALE_WORK_TEMP_MAX_AGE_MS = 6L * 60L * 60L * 1000L
    }
}
