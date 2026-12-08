package com.aistudio.sevenzipmobile.domain

import com.aistudio.sevenzipmobile.domain.model.ArchiveFormat
import com.aistudio.sevenzipmobile.domain.preview.PreviewContentClassifier
import com.aistudio.sevenzipmobile.domain.security.ArchiveExtractionGuard
import com.aistudio.sevenzipmobile.domain.security.ArchiveQuotaExceededException
import com.aistudio.sevenzipmobile.domain.security.PathTraversalException
import com.aistudio.sevenzipmobile.domain.security.ZipSlipGuard
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.math.BigInteger
import java.util.Random

/**
 * Deterministic seeded property-based and adversarial fuzz tests for `:domain` security guards
 * and binary signature classifiers. No third-party PBT library is required; every run logs its
 * deterministic seed for 100% reproduction.
 */
class PropertyAndFuzzSecurityTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `property - ZipSlipGuard is idempotent, canonical-contained, and blocks all traversal mutations`() {
        val seed = 0x5EED_2026_1208L
        val rng = Random(seed)
        val baseDir = tempFolder.newFolder("zipslip_sandbox").canonicalFile
        val basePrefix = if (baseDir.path.endsWith(File.separator)) baseDir.path else baseDir.path + File.separator

        val pinnedAdversarial = listOf(
            "", " ", "/", "\\", "///", "\\\\\\", ".", "..", "./..", "../.", "a/../../b",
            "a\\..\\..\\b", "C:\\Windows\\win.ini", "d:/secret", "//unc/share/x",
            "valid/name\u0000.txt", "\u0000", "dir/.../ok.txt", "dir/..hidden/file.txt",
            "кириллица/подпапка/файл.txt", "/leading/slash/file.bin", "a//b///c/./d.txt",
            "\\ log.txt.....//log.txt", "/ C:/Windows/win.ini", "/ .. /etc/passwd", "/ . /a.txt",
        )

        val atoms = arrayOf(
            "/", "\\", ".", "..", "...", "a", "dir", "файл", "space name",
            "\u0000", ":", "C:", "//", ".hidden", "sub_1", "log.txt", " ",
        )

        val candidates = ArrayList<String>(2_100)
        candidates.addAll(pinnedAdversarial)
        repeat(2_000) {
            val parts = 1 + rng.nextInt(8)
            val sb = StringBuilder()
            repeat(parts) {
                sb.append(atoms[rng.nextInt(atoms.size)])
            }
            candidates.add(sb.toString())
        }

        var acceptedCount = 0
        var rejectedCount = 0

        for (raw in candidates) {
            val sanitized = try {
                ZipSlipGuard.sanitizeEntryPath(raw)
            } catch (_: PathTraversalException) {
                rejectedCount++
                continue
            } catch (unexpected: Throwable) {
                fail("Unexpected exception (seed=$seed, input='$raw'): $unexpected")
                return
            }

            acceptedCount++
            // Property 1: Idempotence f(f(x)) == f(x)
            assertEquals("Idempotence violated (seed=$seed, raw='$raw')", sanitized, ZipSlipGuard.sanitizeEntryPath(sanitized))

            // Property 2: Structural invariants on sanitized relative path
            assertTrue(sanitized.isNotEmpty())
            assertFalse(sanitized.contains('\\'))
            assertFalse(sanitized.contains('\u0000'))
            assertFalse(sanitized.startsWith('/'))
            assertFalse(sanitized.endsWith('/'))
            val segments = sanitized.split('/')
            assertTrue(segments.none { it.isEmpty() || it == "." || it == ".." })
            assertEquals(segments, ZipSlipGuard.sanitizeSegments(raw))

            // Property 3: Filesystem canonical containment within target directory (or explicit PathTraversalException if host OS forbids characters like ':')
            val resolved = try {
                ZipSlipGuard.resolveWithinTarget(baseDir, raw)
            } catch (_: PathTraversalException) {
                continue
            }
            assertTrue(
                "Canonical escape detected (seed=$seed, raw='$raw', resolved='${resolved.path}')",
                resolved.path.startsWith(basePrefix),
            )
        }

        assertTrue("Expected non-trivial accepted & rejected coverage", acceptedCount > 200 && rejectedCount > 200)
    }

    @Test
    fun `property - ArchiveExtractionGuard matches exact BigInteger mathematical specification without overflow`() {
        val seed = 0xB04B_9911_2026L
        val rng = Random(seed)

        val compressedSamples = longArrayOf(
            -1L, 0L, 1L, 7L, 100L, 4096L, 65_536L,
            Int.MAX_VALUE.toLong(), Long.MAX_VALUE / 8,
        )

        repeat(2_000) { iter ->
            val compressed = compressedSamples[rng.nextInt(compressedSamples.size)]
            val maxEntries = 1 + rng.nextInt(6)
            val maxSingle = 100L + rng.nextInt(5_000)
            val maxTotal = 300L + rng.nextInt(12_000)
            val maxRatio = (1 + rng.nextInt(25)).toLong()
            val threshold = (100 + rng.nextInt(2_000)).toLong()

            val session = ArchiveExtractionGuard.ExtractionSession(
                compressedArchiveBytes = compressed,
                maxEntries = maxEntries,
                maxSingleEntryBytes = maxSingle,
                maxTotalBytes = maxTotal,
                maxCompressionRatio = maxRatio,
                ratioThresholdBytes = threshold,
            )

            var oracleEntries = 0
            var oracleTotal = BigInteger.ZERO
            val entryCountToTry = 1 + rng.nextInt(maxEntries + 2)

            for (e in 1..entryCountToTry) {
                oracleEntries++
                val declared = if (rng.nextBoolean()) -1L else rng.nextInt((maxSingle * 2).toInt()).toLong()
                val oracleRejectStart = oracleEntries > maxEntries || declared > maxSingle

                var actualRejectStart = false
                try {
                    session.onEntryStarted("e_$e.bin", declared)
                } catch (_: ArchiveQuotaExceededException) {
                    actualRejectStart = true
                }
                assertEquals(
                    "Entry-start oracle mismatch at iter=$iter (seed=$seed, entries=$oracleEntries/$maxEntries, declared=$declared/$maxSingle)",
                    oracleRejectStart,
                    actualRejectStart,
                )
                if (actualRejectStart) break

                var oracleEntryBytes = BigInteger.ZERO
                val chunks = 1 + rng.nextInt(5)
                var aborted = false
                for (c in 1..chunks) {
                    val delta = rng.nextInt(maxSingle.toInt() + 500).toLong()
                    if (delta > 0L) {
                        oracleEntryBytes = oracleEntryBytes.add(BigInteger.valueOf(delta))
                        oracleTotal = oracleTotal.add(BigInteger.valueOf(delta))
                    }
                    val exceedsSingle = oracleEntryBytes > BigInteger.valueOf(maxSingle)
                    val exceedsTotal = oracleTotal > BigInteger.valueOf(maxTotal)
                    val exceedsRatio = compressed > 0L &&
                        maxRatio > 0L &&
                        oracleTotal >= BigInteger.valueOf(threshold) &&
                        oracleTotal > BigInteger.valueOf(compressed).multiply(BigInteger.valueOf(maxRatio))
                    val oracleRejectChunk = exceedsSingle || exceedsTotal || exceedsRatio

                    var actualRejectChunk = false
                    try {
                        session.onBytesExtracted(delta)
                    } catch (_: ArchiveQuotaExceededException) {
                        actualRejectChunk = true
                    }
                    assertEquals(
                        "Chunk oracle mismatch at iter=$iter (seed=$seed, compressed=$compressed, ratio=$maxRatio, total=$oracleTotal)",
                        oracleRejectChunk,
                        actualRejectChunk,
                    )
                    if (actualRejectChunk) {
                        aborted = true
                        break
                    }
                }
                if (aborted) break
            }
        }
    }

    @Test
    fun `fuzz - ArchiveFormat detectByHeader and PreviewContentClassifier survive arbitrary byte streams and boundary lengths`() {
        val seed = 0xCAFE_7788_1234L
        val rng = Random(seed)

        val boundarySizes = intArrayOf(
            0, 1, 2, 3, 4, 5, 6, 7, 8, 256, 257, 261, 262, 263, 512,
            0x8000, 0x8001, 0x8005, 0x8006, 0x8806, 0x9006, ArchiveFormat.MAX_SIGNATURE_SNIFF_BYTES,
        )

        for (len in boundarySizes) {
            val buf = ByteArray(len)
            rng.nextBytes(buf)
            // Must never throw IndexOutOfBoundsException across sub-lengths or out-of-range length args
            ArchiveFormat.detectByHeader(buf)
            ArchiveFormat.detectByHeader(buf, length = -5)
            ArchiveFormat.detectByHeader(buf, length = len + 100)
            ArchiveFormat.hasTarUstarSignature(buf, length = len + 50)
            PreviewContentClassifier.isLikelyTextBytes(buf, length = len + 50)
        }

        // Null-byte invariant: any buffer containing 0x00 without UTF-16 BOM must NOT be classified as likely text
        repeat(500) {
            val len = 4 + rng.nextInt(512)
            val buf = ByteArray(len) { (0x20 + rng.nextInt(0x5F)).toByte() }
            buf[2 + rng.nextInt(len - 2)] = 0x00
            assertFalse(PreviewContentClassifier.isLikelyTextBytes(buf))
        }

        // Pure printable ASCII without control characters must ALWAYS be classified as likely text
        repeat(500) {
            val len = rng.nextInt(1024)
            val buf = ByteArray(len) {
                when (val r = rng.nextInt(66)) {
                    62 -> '\n'.code.toByte()
                    63 -> '\r'.code.toByte()
                    64 -> '\t'.code.toByte()
                    65 -> ' '.code.toByte()
                    else -> ('A'.code + (r % 58)).toByte()
                }
            }
            assertTrue(PreviewContentClassifier.isLikelyTextBytes(buf))
        }

        // Garbage non-magic prefix must return null
        assertNull(ArchiveFormat.detectByHeader(byteArrayOf(0x00, 0x11, 0x22, 0x33, 0x44, 0x55)))
    }
}
