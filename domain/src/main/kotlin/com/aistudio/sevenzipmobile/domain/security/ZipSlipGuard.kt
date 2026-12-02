package com.aistudio.sevenzipmobile.domain.security

import java.io.File

class PathTraversalException(val offendingPath: String) :
    SecurityException("Unsafe archive entry path detected: $offendingPath")

object ZipSlipGuard {

    fun sanitizeEntryPath(rawPath: String): String {
        if (rawPath.indexOf('\u0000') >= 0) {
            throw PathTraversalException(rawPath)
        }

        val normalizedSlashes = rawPath.replace('\\', '/').trim()
        if (normalizedSlashes.isEmpty()) {
            throw PathTraversalException(rawPath)
        }

        if (normalizedSlashes.length >= 2 && normalizedSlashes[1] == ':' && normalizedSlashes[0].isLetter()) {
            throw PathTraversalException(rawPath)
        }
        if (normalizedSlashes.startsWith("//")) {
            throw PathTraversalException(rawPath)
        }

        val stripped = normalizedSlashes.trimStart('/')
        if (stripped.isEmpty()) {
            throw PathTraversalException(rawPath)
        }

        val rawSegments = stripped.split('/')
        val cleanSegments = ArrayList<String>(rawSegments.size)
        for (segment in rawSegments) {
            when (segment) {
                "", "." -> Unit
                ".." -> throw PathTraversalException(rawPath)
                else -> cleanSegments.add(segment)
            }
        }

        if (cleanSegments.isEmpty()) {
            throw PathTraversalException(rawPath)
        }

        return cleanSegments.joinToString("/")
    }

    fun sanitizeSegments(rawPath: String): List<String> =
        sanitizeEntryPath(rawPath).split('/')

    fun resolveWithinTarget(baseDirectory: File, rawEntryPath: String): File {
        val safeRelativePath = sanitizeEntryPath(rawEntryPath)
        val baseCanonical = baseDirectory.canonicalFile
        val candidate = File(baseCanonical, safeRelativePath).canonicalFile
        val basePrefix = baseCanonical.path.let { path ->
            if (path.endsWith(File.separator)) path else path + File.separator
        }
        if (candidate.path != baseCanonical.path && !candidate.path.startsWith(basePrefix)) {
            throw PathTraversalException(rawEntryPath)
        }
        return candidate
    }
}
