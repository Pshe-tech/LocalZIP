package com.aistudio.sevenzipmobile.domain.security

/**
 * Thrown when an untrusted archive exceeds safe extraction or listing quotas
 * (entry count, single-entry uncompressed size, total extracted volume, or expansion ratio).
 */
class ArchiveQuotaExceededException(
    val reason: String,
    val technicalDetail: String = reason,
) : SecurityException(reason)

/**
 * Enforces deterministic resource limits against decompression bombs (CWE-409)
 * across archive listing, full extraction, and single-entry preview operations.
 */
object ArchiveExtractionGuard {

    const val MAX_ARCHIVE_ENTRIES: Int = 100_000
    const val MAX_SINGLE_ENTRY_BYTES: Long = 8L * 1024L * 1024L * 1024L
    const val MAX_TOTAL_EXTRACTED_BYTES: Long = 16L * 1024L * 1024L * 1024L
    const val MAX_PREVIEW_BINARY_BYTES: Long = 50L * 1024L * 1024L
    const val MAX_PASSWORD_VERIFY_BYTES: Long = 64L * 1024L
    const val COMPRESSION_RATIO_THRESHOLD_BYTES: Long = 64L * 1024L * 1024L
    const val MAX_COMPRESSION_RATIO: Long = 1_000L

    class ExtractionSession(
        private val compressedArchiveBytes: Long = -1L,
        private val maxEntries: Int = MAX_ARCHIVE_ENTRIES,
        private val maxSingleEntryBytes: Long = MAX_SINGLE_ENTRY_BYTES,
        private val maxTotalBytes: Long = MAX_TOTAL_EXTRACTED_BYTES,
        private val maxCompressionRatio: Long = MAX_COMPRESSION_RATIO,
        private val ratioThresholdBytes: Long = COMPRESSION_RATIO_THRESHOLD_BYTES,
    ) {
        var visitedEntries: Int = 0
            private set

        var totalExtractedBytes: Long = 0L
            private set

        private var currentEntryBytes: Long = 0L
        private var currentEntryName: String = ""

        fun onEntryStarted(entryPath: String, declaredUncompressedSize: Long = -1L) {
            visitedEntries++
            if (visitedEntries > maxEntries) {
                throw ArchiveQuotaExceededException(
                    reason = "Archive exceeds maximum safe entry count ($maxEntries)",
                    technicalDetail = "Entry limit exceeded at #$visitedEntries ($entryPath)",
                )
            }
            if (declaredUncompressedSize > maxSingleEntryBytes) {
                throw ArchiveQuotaExceededException(
                    reason = "Archive entry exceeds maximum safe size limit",
                    technicalDetail = "Declared entry size $declaredUncompressedSize > $maxSingleEntryBytes ($entryPath)",
                )
            }
            currentEntryName = entryPath
            currentEntryBytes = 0L
        }

        fun onBytesExtracted(deltaBytes: Long) {
            if (deltaBytes <= 0L) return
            currentEntryBytes += deltaBytes
            if (currentEntryBytes > maxSingleEntryBytes) {
                throw ArchiveQuotaExceededException(
                    reason = "Archive entry exceeds maximum safe size limit",
                    technicalDetail = "Extracted entry bytes $currentEntryBytes > $maxSingleEntryBytes ($currentEntryName)",
                )
            }
            totalExtractedBytes += deltaBytes
            if (totalExtractedBytes > maxTotalBytes) {
                throw ArchiveQuotaExceededException(
                    reason = "Archive extraction exceeds maximum safe output quota",
                    technicalDetail = "Total extracted bytes $totalExtractedBytes > $maxTotalBytes",
                )
            }
            if (compressedArchiveBytes > 0L &&
                maxCompressionRatio > 0L &&
                totalExtractedBytes >= ratioThresholdBytes
            ) {
                val wholeRatio = totalExtractedBytes / compressedArchiveBytes
                val remainder = totalExtractedBytes % compressedArchiveBytes
                val exceedsRatio = wholeRatio > maxCompressionRatio ||
                    (wholeRatio == maxCompressionRatio && remainder > 0L)
                if (exceedsRatio) {
                    val displayRatio = if (remainder > 0L) "${wholeRatio}+" else "$wholeRatio"
                    throw ArchiveQuotaExceededException(
                        reason = "Suspicious archive expansion ratio blocked ($displayRatio:1)",
                        technicalDetail = "Decompression bomb guard triggered: $totalExtractedBytes B from $compressedArchiveBytes B",
                    )
                }
            }
        }
    }
}
