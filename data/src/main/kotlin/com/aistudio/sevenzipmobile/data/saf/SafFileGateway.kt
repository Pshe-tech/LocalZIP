package com.aistudio.sevenzipmobile.data.saf

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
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

    fun tryTakePersistablePermission(uriString: String, writeable: Boolean = false) {
        val uri = Uri.parse(uriString)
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
        val uri = Uri.parse(uriString)
        if (uri.scheme == "file") {
            val path = uri.path ?: return false
            val file = File(path)
            return !file.exists() || file.delete()
        }
        val doc = DocumentFile.fromSingleUri(context, uri) ?: return false
        return !doc.exists() || doc.delete()
    }

    fun inspectArchiveMetadata(uriString: String): ArchiveMetadata? {
        openInputStream(uriString).close()
        val uri = Uri.parse(uriString)
        val (queriedName, size) = queryNameAndSize(uri)
        val formatFromName = ArchiveFormat.fromFileName(queriedName)
        val format = formatFromName ?: runCatching { formatFromMimeType(resolver.getType(uri)) }.getOrNull()
            ?: return null
        val displayName = when {
            queriedName.isNotBlank() && formatFromName != null -> queriedName
            queriedName.isNotBlank() -> "$queriedName.${format.primaryExtension}"
            else -> "archive.${format.primaryExtension}"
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
            val uri = Uri.parse(uriStr)
            if (isTree) {
                val doc = DocumentFile.fromTreeUri(context, uri) ?: return@mapNotNull null
                SafSourceItem(
                    uriString = uriStr,
                    displayName = doc.name ?: "folder",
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
            val uri = Uri.parse(source.uriString)
            if (source.isDirectory) {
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
            } else {
                val (name, size) = queryNameAndSize(uri)
                val safeName = deduplicateRootName(
                    rawName = name.ifBlank { source.displayName },
                    isDirectory = false,
                    usedNamesLower = usedRootNames,
                )
                val doc = DocumentFile.fromSingleUri(context, uri)
                expanded += ArchiveInputSource(
                    archiveRelativePath = safeName,
                    isDirectory = false,
                    sizeBytes = if (size > 0L) size else source.sizeBytes,
                    lastModifiedMillis = doc?.lastModified() ?: System.currentTimeMillis(),
                    openStream = {
                        openInputStream(source.uriString)
                    },
                )
            }
        }
        return expanded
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

    fun openInputStream(uriString: String): InputStream {
        val uri = Uri.parse(uriString)
        if (uri.scheme == "file") {
            val path = uri.path ?: throw ArchiveDomainException(ArchiveError.AccessDenied("Invalid file path: $uriString"))
            return File(path).inputStream()
        }
        return resolver.openInputStream(uri)
            ?: throw ArchiveDomainException(ArchiveError.AccessDenied("Cannot open input stream: $uriString"))
    }

    fun openOutputStream(uriString: String): OutputStream =
        openTruncatedOutputStream(Uri.parse(uriString), uriString)

    private fun openTruncatedOutputStream(uri: Uri, errorContext: String): OutputStream {
        if (uri.scheme == "file") {
            val path = uri.path
                ?: throw ArchiveDomainException(ArchiveError.AccessDenied("Invalid file path: $errorContext"))
            val file = File(path)
            file.parentFile?.mkdirs()
            return file.outputStream()
        }
        runCatching { resolver.openOutputStream(uri, "rwt") }
            .onFailure { if (it is SecurityException) throw it }
            .getOrNull()?.let { return it }
        runCatching { resolver.openOutputStream(uri, "wt") }
            .onFailure { if (it is SecurityException) throw it }
            .getOrNull()?.let { return it }
        runCatching { resolver.openFileDescriptor(uri, "rw") }
            .onFailure { if (it is SecurityException) throw it }
            .getOrNull()?.let { pfd ->
            try {
                val fos = FileOutputStream(pfd.fileDescriptor)
                runCatching { fos.channel.truncate(0L) }
                return object : FilterOutputStream(fos) {
                    override fun write(b: ByteArray, off: Int, len: Int) {
                        out.write(b, off, len)
                    }

                    override fun close() {
                        try {
                            super.close()
                        } finally {
                            runCatching { pfd.close() }
                        }
                    }
                }
            } catch (t: Throwable) {
                runCatching { pfd.close() }
                throw t
            }
        }
        return resolver.openOutputStream(uri)
            ?: throw ArchiveDomainException(ArchiveError.AccessDenied("Cannot open output stream: $errorContext"))
    }

    fun createWorkTempFile(prefix: String, suffix: String): File {
        val dir = File(context.cacheDir, "archive_work").apply { mkdirs() }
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
            throw t
        }
    }

    fun copyTempFileToUri(
        tempFile: File,
        destinationUriString: String,
        isCancelled: () -> Boolean = { false },
    ) {
        if (isCancelled()) throw InterruptedOperationException()
        val uri = Uri.parse(destinationUriString)
        if (uri.scheme == "file") {
            val path = uri.path
                ?: throw ArchiveDomainException(ArchiveError.AccessDenied("Invalid file path: $destinationUriString"))
            val destFile = File(path)
            val staged = File.createTempFile(".commit_", ".tmp", destFile.parentFile?.apply { mkdirs() })
            try {
                tempFile.copyTo(staged, overwrite = true)
                replaceFileAtomically(staged, destFile)
            } finally {
                if (staged.exists()) staged.delete()
            }
            return
        }
        tempFile.inputStream().use { input ->
            openTruncatedOutputStream(uri, destinationUriString).use { output ->
                copyStreamWithProgress(
                    input = input,
                    output = output,
                    isCancelled = { false },
                    onChunkCopied = {},
                )
            }
        }
    }

    fun createExtractionTarget(destinationTreeUri: String): ExtractionTarget {
        val rootDoc = DocumentFile.fromTreeUri(context, Uri.parse(destinationTreeUri))
            ?: throw ArchiveDomainException(ArchiveError.AccessDenied("Invalid destination tree URI"))
        if (!rootDoc.canWrite()) {
            throw ArchiveDomainException(ArchiveError.AccessDenied("Destination folder is not writable"))
        }
        return SafExtractionTarget(rootDoc)
    }

    private fun queryNameAndSize(uri: Uri): Pair<String, Long> {
        if (uri.scheme == "file") {
            val file = uri.path?.let { File(it) }
            if (file != null) {
                return file.name to file.length().coerceAtLeast(0L)
            }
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
            name = uri.lastPathSegment?.substringAfterLast('/').orEmpty()
        }
        return name to size
    }

    private fun formatFromMimeType(mimeType: String?): ArchiveFormat? = when (mimeType?.lowercase()) {
        "application/zip",
        "application/x-zip-compressed" -> ArchiveFormat.ZIP
        "application/x-7z-compressed" -> ArchiveFormat.SEVEN_Z
        "application/x-tar" -> ArchiveFormat.TAR
        "application/gzip",
        "application/x-gzip",
        "application/x-gtar",
        "application/x-tgz" -> ArchiveFormat.GZIP
        "application/x-bzip2",
        "application/x-bzip" -> ArchiveFormat.BZIP2
        "application/x-xz" -> ArchiveFormat.XZ
        "application/x-lz4" -> ArchiveFormat.LZ4
        "application/zstd",
        "application/x-zstd" -> ArchiveFormat.ZSTD
        "application/x-iso9660-image" -> ArchiveFormat.ISO
        "application/vnd.ms-cab-compressed" -> ArchiveFormat.CAB
        else -> null
    }

    private inner class SafExtractionTarget(
        private val rootDoc: DocumentFile,
    ) : ExtractionTarget {
        private val dirCache = HashMap<String, DocumentFile>()

        override fun ensureDirectory(relativePath: String) {
            val segments = ZipSlipGuard.sanitizeSegments(relativePath)
            resolveOrCreateDirectory(segments)
        }

        override fun openOutputStream(relativePath: String): OutputStream {
            val segments = ZipSlipGuard.sanitizeSegments(relativePath)
            val fileName = segments.last()
            val parentSegments = segments.dropLast(1)
            val parentDir = if (parentSegments.isEmpty()) {
                rootDoc
            } else {
                resolveOrCreateDirectory(parentSegments)
            }
            val extension = fileName.substringAfterLast('.', "").lowercase()
            val mimeType = MimeTypeMap.getSingleton()
                .getMimeTypeFromExtension(extension)
                ?: "application/octet-stream"
            val tempFile = createWorkTempFile("saf_extract_", ".tmp")
            return StagedOutputStream(tempFile) { stagedFile ->
                commitStagedFileToSaf(
                    stagedFile = stagedFile,
                    parentDir = parentDir,
                    fileName = fileName,
                    mimeType = mimeType,
                    relativePath = relativePath,
                )
            }
        }

        private fun commitStagedFileToSaf(
            stagedFile: File,
            parentDir: DocumentFile,
            fileName: String,
            mimeType: String,
            relativePath: String,
        ) {
            val existing = parentDir.findFile(fileName)?.takeIf { !it.isDirectory }
            val targetDoc = existing
                ?: parentDir.createFile(mimeType, fileName)
                ?: throw IOException("Failed to create SAF file: $relativePath")
            val out = openTruncatedOutputStream(targetDoc.uri, relativePath)
            stagedFile.inputStream().use { input ->
                out.use { output ->
                    copyStreamWithProgress(
                        input = input,
                        output = output,
                        isCancelled = { false },
                        onChunkCopied = {},
                    )
                }
            }
        }

        private fun resolveOrCreateDirectory(segments: List<String>): DocumentFile {
            var current = rootDoc
            val keyBuilder = StringBuilder()
            for (segment in segments) {
                if (keyBuilder.isNotEmpty()) keyBuilder.append('/')
                keyBuilder.append(segment)
                val key = keyBuilder.toString()
                val cached = dirCache[key]
                if (cached != null) {
                    current = cached
                    continue
                }
                val existing = current.findFile(segment)
                val next = when {
                    existing != null && existing.isDirectory -> existing
                    else -> current.createDirectory(segment)
                        ?: throw IOException("Failed to create SAF directory: $key")
                }
                dirCache[key] = next
                current = next
            }
            return current
        }
    }
}
