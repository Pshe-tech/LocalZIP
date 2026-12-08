package com.aistudio.sevenzipmobile.data

import com.aistudio.sevenzipmobile.data.engine.ArchiveFormatEngine
import com.aistudio.sevenzipmobile.data.engine.ArchiveInputSource
import com.aistudio.sevenzipmobile.data.engine.FileExtractionTarget
import com.aistudio.sevenzipmobile.data.engine.ProgressObserver
import com.aistudio.sevenzipmobile.data.engine.SevenZipArchiveEngine
import com.aistudio.sevenzipmobile.data.engine.StreamArchiveEngine
import com.aistudio.sevenzipmobile.data.engine.ZipArchiveEngine
import com.aistudio.sevenzipmobile.domain.model.ArchiveFormat
import com.aistudio.sevenzipmobile.domain.security.ArchiveExceptionHandler
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.File
import java.util.Random

/**
 * Property-based roundtrip and adversarial truncation/bit-flip mutation fuzzing across
 * all JVM archive engines (`ZIP`, `7Z`, `TAR`, `GZIP`, `BZIP2`, `XZ`, `LZ4`, `ZSTD`).
 */
class ArchiveParserFuzzTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private val zipEngine = ZipArchiveEngine()
    private val sevenZipEngine = SevenZipArchiveEngine()
    private val streamEngine = StreamArchiveEngine()
    private val noopObserver = ProgressObserver { _, _, _, _, _ -> }

    @Test
    fun `fuzz - truncated and bit-flipped archives across all 8 writable formats fail cleanly without temp leaks`() {
        val seed = 0xF022_2026_1208L
        val rng = Random(seed)
        val samplePayload = " FuzzPayload-LocalZIP-2026! ".repeat(40).toByteArray(Charsets.UTF_8)
        val password = "FuzzPassword!99".toCharArray()

        data class CorpusItem(
            val label: String,
            val format: ArchiveFormat,
            val engine: ArchiveFormatEngine,
            val validBytes: ByteArray,
            val password: CharArray?,
        )

        val corpus = mutableListOf<CorpusItem>()

        // 1. Plain & AES-256 ZIP
        for ((suffix, pwd) in listOf("plain" to null, "aes" to password)) {
            val f = File(tempFolder.root, "corpus_$suffix.zip")
            zipEngine.create(
                outputArchiveFile = f,
                sources = listOf(source("dir/sample.txt", samplePayload)),
                password = pwd,
                isCancelled = { false },
                observer = noopObserver,
            )
            corpus += CorpusItem("zip_$suffix", ArchiveFormat.ZIP, zipEngine, f.readBytes(), pwd)
        }

        // 2. Plain & AES-256 7Z
        for ((suffix, pwd) in listOf("plain" to null, "aes" to password)) {
            val f = File(tempFolder.root, "corpus_$suffix.7z")
            sevenZipEngine.create(
                outputArchiveFile = f,
                sources = listOf(source("dir/sample.txt", samplePayload)),
                password = pwd,
                isCancelled = { false },
                observer = noopObserver,
            )
            corpus += CorpusItem("7z_$suffix", ArchiveFormat.SEVEN_Z, sevenZipEngine, f.readBytes(), pwd)
        }

        // 3. TAR + GZIP + BZIP2 + XZ + LZ4 + ZSTD
        for (fmt in listOf(
            ArchiveFormat.TAR,
            ArchiveFormat.GZIP,
            ArchiveFormat.BZIP2,
            ArchiveFormat.XZ,
            ArchiveFormat.LZ4,
            ArchiveFormat.ZSTD,
        )) {
            val f = File(tempFolder.root, "corpus.${fmt.primaryExtension}")
            f.outputStream().use { out ->
                streamEngine.create(
                    outputStream = out,
                    format = fmt,
                    sources = listOf(source("sample.txt", samplePayload)),
                    isCancelled = { false },
                    observer = noopObserver,
                )
            }
            corpus += CorpusItem(fmt.name.lowercase(), fmt, streamEngine, f.readBytes(), null)
        }

        val workDir = tempFolder.newFolder("fuzz_work")
        val extractDir = tempFolder.newFolder("fuzz_extract")
        var executedMutations = 0

        for (item in corpus) {
            val len = item.validBytes.size
            val truncationPoints = linkedSetOf(
                0,
                1,
                minOf(4, len),
                minOf(16, len),
                len / 4,
                len / 2,
                (len * 3) / 4,
                (len - 1).coerceAtLeast(0),
            )

            // Deterministic truncations
            for (cut in truncationPoints) {
                val mutated = item.validBytes.copyOf(cut)
                assertCleanHandling(item.label, item.format, item.engine, mutated, item.password, workDir, extractDir, seed)
                executedMutations++
            }

            // Deterministic bit-flip corruptions across headers, mid-streams, and trailers
            repeat(24) { idx ->
                val mutated = item.validBytes.copyOf()
                val flips = 1 + rng.nextInt(6)
                repeat(flips) {
                    val pos = rng.nextInt(mutated.size)
                    mutated[pos] = (mutated[pos].toInt() xor (1 shl rng.nextInt(8))).toByte()
                }
                assertCleanHandling(
                    "${item.label}_flip_$idx",
                    item.format,
                    item.engine,
                    mutated,
                    item.password,
                    workDir,
                    extractDir,
                    seed,
                )
                executedMutations++
            }
        }

        assertTrue("Expected >= 300 fuzz cases executed, got $executedMutations", executedMutations >= 300)
    }

    @Test
    fun `property - randomized multi-directory Unicode file trees roundtrip identically across ZIP, 7Z, and TAR`() {
        val seed = 0x77EE_4411_9900L
        val rng = Random(seed)
        val dirTokens = arrayOf("alpha", "бета", "dir_3", "nested-space dir", "v1.2")
        val fileStems = arrayOf("report", "отчёт", "data_01", "notes.backup", "empty_or_bin")
        val exts = arrayOf(".txt", ".bin", ".json", ".log")

        repeat(8) { round ->
            val expectedFiles = LinkedHashMap<String, ByteArray>()
            val fileCount = 3 + rng.nextInt(6)
            repeat(fileCount) { idx ->
                val depth = rng.nextInt(4)
                val folderPrefix = (0 until depth).joinToString("/") { dirTokens[rng.nextInt(dirTokens.size)] }
                val leaf = "${fileStems[rng.nextInt(fileStems.size)]}_${round}_$idx${exts[rng.nextInt(exts.size)]}"
                val relPath = if (folderPrefix.isEmpty()) leaf else "$folderPrefix/$leaf"
                val size = if (idx == 0) 0 else rng.nextInt(24 * 1024)
                val data = ByteArray(size).also(rng::nextBytes)
                expectedFiles[relPath] = data
            }

            val sources = expectedFiles.map { (path, bytes) -> source(path, bytes) }
            val pwd = if (round % 2 == 0) "RoundSecret#$round".toCharArray() else null

            // ZIP roundtrip
            val zipFile = File(tempFolder.root, "rt_$round.zip")
            zipEngine.create(zipFile, sources, pwd, { false }, noopObserver)
            val zipOut = tempFolder.newFolder("rt_zip_out_$round")
            assertEquals(
                expectedFiles.size,
                zipEngine.extract(zipFile, ArchiveFormat.ZIP, zipFile.name, FileExtractionTarget(zipOut), null, pwd, { false }, noopObserver),
            )
            verifyExtractedTree(expectedFiles, zipOut, "ZIP round=$round seed=$seed")

            // 7Z roundtrip
            val sevenZFile = File(tempFolder.root, "rt_$round.7z")
            sevenZipEngine.create(sevenZFile, sources, pwd, { false }, noopObserver)
            val sevenZOut = tempFolder.newFolder("rt_7z_out_$round")
            assertEquals(
                expectedFiles.size,
                sevenZipEngine.extract(sevenZFile, ArchiveFormat.SEVEN_Z, sevenZFile.name, FileExtractionTarget(sevenZOut), null, pwd, { false }, noopObserver),
            )
            verifyExtractedTree(expectedFiles, sevenZOut, "7Z round=$round seed=$seed")

            // TAR streaming roundtrip
            val tarFile = File(tempFolder.root, "rt_$round.tar")
            tarFile.outputStream().use { out ->
                streamEngine.create(out, ArchiveFormat.TAR, sources, { false }, noopObserver)
            }
            val tarOut = tempFolder.newFolder("rt_tar_out_$round")
            assertEquals(
                expectedFiles.size,
                streamEngine.extractFromStream(
                    openStream = { tarFile.inputStream() },
                    compressedSizeBytes = tarFile.length(),
                    format = ArchiveFormat.TAR,
                    fileName = tarFile.name,
                    target = FileExtractionTarget(tarOut),
                    selectedPaths = null,
                    isCancelled = { false },
                    observer = noopObserver,
                ),
            )
            verifyExtractedTree(expectedFiles, tarOut, "TAR round=$round seed=$seed")
        }
    }

    private fun verifyExtractedTree(expected: Map<String, ByteArray>, outDir: File, context: String) {
        for ((relPath, expectedBytes) in expected) {
            val extracted = File(outDir, relPath)
            assertTrue("Missing extracted file '$relPath' ($context)", extracted.isFile)
            assertArrayEquals("Content mismatch for '$relPath' ($context)", expectedBytes, extracted.readBytes())
        }
    }

    private fun assertCleanHandling(
        label: String,
        format: ArchiveFormat,
        engine: ArchiveFormatEngine,
        bytes: ByteArray,
        password: CharArray?,
        workDir: File,
        extractRoot: File,
        seed: Long,
    ) {
        val archiveFile = File(workDir, "$label.${format.primaryExtension}").apply {
            writeBytes(bytes)
        }
        val targetDir = File(extractRoot, label).apply {
            deleteRecursively()
            mkdirs()
        }
        try {
            val listRes = ArchiveExceptionHandler.runCatchingResult {
                engine.listContents(archiveFile, format, archiveFile.name, password)
            }
            assertTrue("Expected Success or typed Error on list ($label, seed=$seed)", listRes.isSuccess || listRes.isError)

            val extractRes = ArchiveExceptionHandler.runCatchingResult {
                engine.extract(
                    archiveFile = archiveFile,
                    format = format,
                    fileName = archiveFile.name,
                    target = FileExtractionTarget(targetDir),
                    selectedPaths = null,
                    password = password,
                    isCancelled = { false },
                    observer = noopObserver,
                )
            }
            assertTrue("Expected Success or typed Error on extract ($label, seed=$seed)", extractRes.isSuccess || extractRes.isError)

            val leakedStagedTemps = targetDir.walkTopDown()
                .filter { it.isFile && it.name.startsWith(".extract_") }
                .toList()
            assertTrue(
                "Staged temp file leaked on corrupted archive ($label, seed=$seed): $leakedStagedTemps",
                leakedStagedTemps.isEmpty(),
            )
        } finally {
            archiveFile.delete()
            targetDir.deleteRecursively()
        }
    }

    private fun source(path: String, bytes: ByteArray) = ArchiveInputSource(
        archiveRelativePath = path,
        isDirectory = false,
        sizeBytes = bytes.size.toLong(),
        lastModifiedMillis = 1_700_000_000_000L,
        openStream = { ByteArrayInputStream(bytes) },
    )
}
