package com.aistudio.sevenzipmobile.ui.detail

import com.aistudio.sevenzipmobile.domain.model.ArchiveEntry

/**
 * Pure, stateless hierarchy builder and search filter for archive entries.
 * Kept separate from [ArchiveDetailViewModel] so tree projection and sorting
 * can execute off the main thread and outside StateFlow CAS update blocks.
 */
internal object ArchiveTreeBuilder {

    const val ASYNC_COMPUTE_THRESHOLD: Int = 1_500

    fun resolveExistingFolder(validPaths: Set<String>, currentFolder: String): String {
        var candidate = currentFolder.trim('/')
        while (candidate.isNotEmpty()) {
            val prefix = "$candidate/"
            if (candidate in validPaths || validPaths.any { it.startsWith(prefix) }) {
                return candidate
            }
            candidate = if (candidate.contains('/')) candidate.substringBeforeLast('/') else ""
        }
        return ""
    }

    fun buildVisibleNodes(
        entries: List<ArchiveEntry>,
        currentFolder: String,
        query: String,
    ): List<DisplayArchiveNode> {
        val trimmedQuery = query.trim().lowercase()
        if (trimmedQuery.isNotEmpty()) {
            val deduplicated = LinkedHashMap<String, DisplayArchiveNode>()
            for (entry in entries) {
                val normalizedPath = entry.path.trimEnd('/')
                if (normalizedPath.isEmpty()) continue
                if (normalizedPath.lowercase().contains(trimmedQuery)) {
                    deduplicated[normalizedPath] = DisplayArchiveNode(
                        fullPath = normalizedPath,
                        name = normalizedPath,
                        isDirectory = entry.isDirectory,
                        uncompressedSize = entry.uncompressedSize,
                        compressedSize = entry.compressedSize,
                        lastModifiedMillis = entry.lastModifiedMillis,
                        isEncrypted = entry.isEncrypted,
                    )
                }
            }
            return deduplicated.values.sortedWith(
                compareBy<DisplayArchiveNode> { !it.isDirectory }
                    .thenBy { it.name.substringAfterLast('/').lowercase() },
            )
        }

        val prefix = if (currentFolder.isEmpty()) "" else "$currentFolder/"
        val nodes = LinkedHashMap<String, DisplayArchiveNode>()

        for (entry in entries) {
            val path = entry.path.trimEnd('/')
            if (prefix.isNotEmpty() && !path.startsWith(prefix)) continue
            val remainder = if (prefix.isEmpty()) path else path.removePrefix(prefix)
            if (remainder.isEmpty()) continue

            val slashIdx = remainder.indexOf('/')
            if (slashIdx >= 0) {
                val childFolderName = remainder.substring(0, slashIdx)
                val childFolderPath = if (prefix.isEmpty()) childFolderName else "$prefix$childFolderName"
                if (childFolderPath !in nodes) {
                    nodes[childFolderPath] = DisplayArchiveNode(
                        fullPath = childFolderPath,
                        name = childFolderName,
                        isDirectory = true,
                        uncompressedSize = 0L,
                        compressedSize = 0L,
                        lastModifiedMillis = entry.lastModifiedMillis,
                        isEncrypted = entry.isEncrypted,
                    )
                }
            } else {
                nodes[path] = DisplayArchiveNode(
                    fullPath = path,
                    name = remainder,
                    isDirectory = entry.isDirectory,
                    uncompressedSize = entry.uncompressedSize,
                    compressedSize = entry.compressedSize,
                    lastModifiedMillis = entry.lastModifiedMillis,
                    isEncrypted = entry.isEncrypted,
                )
            }
        }

        return nodes.values.sortedWith(
            compareBy<DisplayArchiveNode> { !it.isDirectory }.thenBy { it.name.lowercase() },
        )
    }
}
