package com.aistudio.sevenzipmobile.domain.security

import java.io.File
import java.io.IOException

class PathTraversalException(val offendingPath: String) :
    SecurityException("Unsafe archive entry path detected: $offendingPath")

/**
 * Validates and normalizes untrusted archive entry paths against Zip Slip (CWE-22),
 * control-character/newline spoofing, multi-dot segment traversal, and canonical escapes.
 * Guaranteed idempotent: `sanitizeEntryPath(sanitizeEntryPath(p)) == sanitizeEntryPath(p)`.
 */
object ZipSlipGuard {

    fun sanitizeEntryPath(rawPath: String): String {
        if (rawPath.any { it.code < 0x20 || it.code == 0x7F }) {
            throw PathTraversalException(rawPath)
        }

        val normalizedSlashes = rawPath.replace('\\', '/')
        val trimmedOverall = normalizedSlashes.trim()
        if (trimmedOverall.isEmpty()) {
            throw PathTraversalException(rawPath)
        }

        if (hasDrivePrefix(trimmedOverall) || normalizedSlashes.trimStart().startsWith("//")) {
            throw PathTraversalException(rawPath)
        }

        val stripped = normalizedSlashes.trimStart('/')
        if (stripped.isBlank()) {
            throw PathTraversalException(rawPath)
        }

        val rawSegments = stripped.split('/')
        val cleanSegments = ArrayList<String>(rawSegments.size)
        for (segment in rawSegments) {
            if (segment.isEmpty() || segment == ".") {
                continue
            }
            val trimmedSegment = segment.trim()
            if (trimmedSegment.isEmpty()) {
                throw PathTraversalException(rawPath)
            }
            if (trimmedSegment.all { it == '.' }) {
                // Blocks "..", "...", and whitespace-padded dot segments like " . " or " .. "
                throw PathTraversalException(rawPath)
            }
            if (hasDrivePrefix(trimmedSegment)) {
                throw PathTraversalException(rawPath)
            }
            cleanSegments.add(segment)
        }

        if (cleanSegments.isEmpty()) {
            throw PathTraversalException(rawPath)
        }

        return cleanSegments.joinToString("/")
    }

    private fun hasDrivePrefix(candidate: String): Boolean =
        candidate.length >= 2 && candidate[1] == ':' && candidate[0].isLetter()

    fun sanitizeSegments(rawPath: String): List<String> =
        sanitizeEntryPath(rawPath).split('/')

    fun resolveWithinTarget(baseDirectory: File, rawEntryPath: String): File {
        val safeRelativePath = sanitizeEntryPath(rawEntryPath)
        val baseCanonical = try {
            baseDirectory.canonicalFile
        } catch (_: IOException) {
            throw PathTraversalException(rawEntryPath)
        }
        val candidate = try {
            File(baseCanonical, safeRelativePath).canonicalFile
        } catch (_: IOException) {
            throw PathTraversalException(rawEntryPath)
        }
        val basePrefix = baseCanonical.path.let { path ->
            if (path.endsWith(File.separator)) path else path + File.separator
        }
        if (candidate.path != baseCanonical.path && !candidate.path.startsWith(basePrefix)) {
            throw PathTraversalException(rawEntryPath)
        }
        return candidate
    }
}
