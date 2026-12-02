package com.aistudio.sevenzipmobile.data.preview

import android.content.Context
import androidx.core.content.FileProvider
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class PreviewCacheManager(
    private val cacheRootDir: File,
    private val contentUriResolver: (File) -> String,
    private val maxCacheBytes: Long = DEFAULT_MAX_CACHE_BYTES,
) {

    @Inject
    constructor(
        @ApplicationContext context: Context,
    ) : this(
        cacheRootDir = File(context.cacheDir, PREVIEW_DIR_NAME),
        contentUriResolver = { file ->
            FileProvider.getUriForFile(
                context,
                "${context.packageName}.fileprovider",
                file,
            ).toString()
        },
    )

    data class PreviewSlot(
        val cacheToken: String,
        val file: File,
    )

    init {
        cleanupAll()
    }

    @Synchronized
    fun allocateSlot(rawFileName: String): PreviewSlot {
        if (!cacheRootDir.exists()) {
            cacheRootDir.mkdirs()
        }
        enforceCacheBudget()
        val token = UUID.randomUUID().toString()
        val slotDir = File(cacheRootDir, token).apply { mkdirs() }
        val safeName = sanitizeFileName(rawFileName)
        return PreviewSlot(
            cacheToken = token,
            file = File(slotDir, safeName),
        )
    }

    fun resolveContentUri(file: File): String = contentUriResolver(file)

    @Synchronized
    fun deleteSlot(cacheToken: String) {
        if (cacheToken.isBlank()) return
        File(cacheRootDir, cacheToken).deleteRecursively()
    }

    @Synchronized
    fun cleanupAll() {
        if (cacheRootDir.exists()) {
            cacheRootDir.listFiles()?.forEach { child ->
                child.deleteRecursively()
            }
        }
    }

    private fun enforceCacheBudget() {
        val slots = cacheRootDir.listFiles()?.toList().orEmpty()
        if (slots.isEmpty()) return
        var totalSize = slots.sumOf { directorySize(it) }
        if (totalSize <= maxCacheBytes) return
        val sortedByOldest = slots.sortedBy { it.lastModified() }
        for (slot in sortedByOldest) {
            if (totalSize <= maxCacheBytes) break
            val slotBytes = directorySize(slot)
            if (slot.deleteRecursively()) {
                totalSize -= slotBytes
            }
        }
    }

    private fun directorySize(file: File): Long {
        if (!file.exists()) return 0L
        if (file.isFile) return file.length()
        return file.walkTopDown().filter { it.isFile }.sumOf { it.length() }
    }

    private fun sanitizeFileName(raw: String): String {
        val leaf = raw.substringAfterLast('/').substringAfterLast('\\')
            .replace("\u0000", "")
            .trim()
        return if (leaf.isBlank() || leaf == "." || leaf == "..") "preview.bin" else leaf
    }

    companion object {
        const val PREVIEW_DIR_NAME = "preview_cache"
        const val DEFAULT_MAX_CACHE_BYTES: Long = 100L * 1024L * 1024L
    }
}
