package com.aistudio.sevenzipmobile

import android.net.Uri
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.aistudio.sevenzipmobile.data.engine.ArchiveInputSource
import com.aistudio.sevenzipmobile.data.engine.FileExtractionTarget
import com.aistudio.sevenzipmobile.data.engine.LibarchiveEngine
import com.aistudio.sevenzipmobile.data.engine.ProgressObserver
import com.aistudio.sevenzipmobile.data.engine.StreamArchiveEngine
import com.aistudio.sevenzipmobile.data.security.KeystoreCipher
import com.aistudio.sevenzipmobile.data.work.WorkManagerArchiveScheduler
import com.aistudio.sevenzipmobile.domain.model.ArchiveFormat
import com.aistudio.sevenzipmobile.domain.model.OperationProgress
import com.aistudio.sevenzipmobile.domain.model.SafSourceItem
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayInputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Base64

@RunWith(AndroidJUnit4::class)
class LiveDeviceEndToEndAndroidTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<MainActivity>()

    @Test
    fun androidKeyStore_encryptsAndDecryptsUnicodePasswordsAndRejectsTampering() {
        val appContext = InstrumentationRegistry.getInstrumentation().targetContext
        val cipher = KeystoreCipher(appContext)
        val secretChars = "Пароль-AES256-🔐-LocalZIP!".toCharArray()

        val enc1 = cipher.encrypt(secretChars)
        val enc2 = cipher.encrypt(secretChars)
        assertTrue("Expected real AndroidKeyStore prefix ks:, got ${enc1.ivBase64}", enc1.ivBase64.startsWith("ks:"))
        assertNotEquals("GCM IV must never repeat across encryptions", enc1.ivBase64, enc2.ivBase64)

        val decrypted = cipher.decrypt(enc1.ivBase64, enc1.ciphertextBase64)
        assertArrayEquals(secretChars, decrypted)

        val rawCipher = Base64.getDecoder().decode(enc1.ciphertextBase64)
        rawCipher[rawCipher.lastIndex] = (rawCipher[rawCipher.lastIndex].toInt() xor 0x01).toByte()
        val tamperedBase64 = Base64.getEncoder().encodeToString(rawCipher)
        assertThrows(Exception::class.java) {
            cipher.decrypt(enc1.ivBase64, tamperedBase64)
        }
    }

    @Test
    fun nativeJni_libarchiveIso9660AndZstd16KbRoundtripOnLiveDevice() {
        val extRoot = createExternalTestDir("native_jni_test")
        try {
            // 1. Native x86_64 libzstd-jni-1.5.7-12.so and Commons Compress LZ4 roundtrip
            val streamEngine = StreamArchiveEngine()
            val expectedZstd = "Native 16KB Zstandard & LZ4 payload on Android 14 x86_64!".repeat(64).toByteArray()
            for (fmt in listOf(ArchiveFormat.ZSTD, ArchiveFormat.LZ4)) {
                val archive = File(extRoot, "payload.txt.${fmt.primaryExtension}")
                archive.outputStream().use { out ->
                    streamEngine.create(
                        outputStream = out,
                        format = fmt,
                        sources = listOf(
                            ArchiveInputSource(
                                archiveRelativePath = "payload.txt",
                                isDirectory = false,
                                sizeBytes = expectedZstd.size.toLong(),
                                lastModifiedMillis = 1_700_000_000_000L,
                                openStream = { ByteArrayInputStream(expectedZstd) },
                            ),
                        ),
                        isCancelled = { false },
                        observer = ProgressObserver { _, _, _, _, _ -> },
                    )
                }
                val outDir = File(extRoot, "out_${fmt.primaryExtension}")
                val count = streamEngine.extractFromStream(
                    openStream = { archive.inputStream() },
                    compressedSizeBytes = archive.length(),
                    format = fmt,
                    fileName = archive.name,
                    target = FileExtractionTarget(outDir),
                    selectedPaths = null,
                    isCancelled = { false },
                    observer = ProgressObserver { _, _, _, _, _ -> },
                )
                assertEquals(1, count)
                assertArrayEquals(expectedZstd, File(outDir, "payload.txt").readBytes())
            }

            // 2. Native x86_64 libarchive-jni.so ISO9660 listing and extraction
            val isoPayload = "Hello from real ISO-9660 parsed by libarchive-jni.so!".toByteArray(Charsets.UTF_8)
            val isoFile = File(extRoot, "disc.iso").apply {
                writeBytes(buildMinimalIso9660Image("README.TXT", isoPayload))
            }
            val libarchive = LibarchiveEngine()
            val entries = libarchive.listContents(isoFile, ArchiveFormat.ISO, "disc.iso", null)
            assertTrue("Expected ISO entry in $entries", entries.any { it.name.equals("README.TXT", ignoreCase = true) })

            val isoOut = File(extRoot, "iso_extracted")
            val extracted = libarchive.extract(
                archiveFile = isoFile,
                format = ArchiveFormat.ISO,
                fileName = "disc.iso",
                target = FileExtractionTarget(isoOut),
                selectedPaths = null,
                password = null,
                isCancelled = { false },
                observer = ProgressObserver { _, _, _, _, _ -> },
            )
            assertTrue(extracted >= 1)
            val extractedReadme = isoOut.listFiles()?.firstOrNull { it.name.equals("README.TXT", ignoreCase = true) }
            assertTrue("Expected extracted README.TXT in $isoOut", extractedReadme != null && extractedReadme.isFile)
            assertArrayEquals(isoPayload, extractedReadme!!.readBytes())
        } finally {
            extRoot.deleteRecursively()
        }
    }

    @Test
    fun workManager_encryptedZipCreateModifyAndExtractSucceedsEndToEnd() = runBlocking {
        val appContext = InstrumentationRegistry.getInstrumentation().targetContext
        val scheduler = WorkManagerArchiveScheduler(appContext, KeystoreCipher(appContext))
        val extRoot = createExternalTestDir("wm_e2e")
        try {
            val src1 = File(extRoot, "alpha.txt").apply { writeText("Alpha secret content") }
            val src2 = File(extRoot, "beta.txt").apply { writeText("Beta added content") }
            val zipDest = File(extRoot, "encrypted_wm.zip")
            val extractDir = File(extRoot, "extracted").apply { mkdirs() }
            val pwd = "DeviceWorkManagerPassword!2026"

            val createId = scheduler.enqueueCreateArchive(
                sources = listOf(SafSourceItem(Uri.fromFile(src1).toString(), "alpha.txt", false, src1.length())),
                destinationUri = Uri.fromFile(zipDest).toString(),
                destinationName = zipDest.name,
                format = ArchiveFormat.ZIP,
                password = pwd.toCharArray(),
            )
            val createTerminal = awaitTerminalProgress(scheduler, createId)
            assertTrue("Expected create Succeeded, got $createTerminal", createTerminal is OperationProgress.Succeeded)
            assertTrue(zipDest.exists() && zipDest.length() > 0L)

            val addId = scheduler.enqueueAddEntries(
                archiveUri = Uri.fromFile(zipDest).toString(),
                archiveName = zipDest.name,
                sources = listOf(SafSourceItem(Uri.fromFile(src2).toString(), "beta.txt", false, src2.length())),
                password = pwd.toCharArray(),
            )
            val addTerminal = awaitTerminalProgress(scheduler, addId)
            assertTrue("Expected add Succeeded, got $addTerminal", addTerminal is OperationProgress.Succeeded)

            val extractId = scheduler.enqueueExtractArchive(
                archiveUri = Uri.fromFile(zipDest).toString(),
                archiveName = zipDest.name,
                destinationTreeUri = Uri.fromFile(extractDir).toString(),
                selectedPaths = null,
                password = pwd.toCharArray(),
            )
            val extractTerminal = awaitTerminalProgress(scheduler, extractId)
            assertTrue("Expected extract Succeeded, got $extractTerminal", extractTerminal is OperationProgress.Succeeded)

            assertEquals("Alpha secret content", File(extractDir, "alpha.txt").readText())
            assertEquals("Beta added content", File(extractDir, "beta.txt").readText())
        } finally {
            extRoot.deleteRecursively()
        }
    }

    @Test
    fun composeUi_createArchiveSheetStateSurvivesActivityRecreation() {
        composeRule.onNodeWithTag("create_archive_fab").assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("create_archive_name_input").assertIsDisplayed()
        composeRule.onNodeWithTag("format_chip_7z").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("archive.7z").assertIsDisplayed()

        // Simulate configuration change (screen rotation / theme change)
        composeRule.activityRule.scenario.recreate()
        composeRule.waitForIdle()

        // Create sheet, 7Z format selection, and derived filename must survive recreation via SavedStateHandle
        composeRule.onNodeWithTag("create_archive_name_input").assertIsDisplayed()
        composeRule.onNodeWithText("archive.7z").assertIsDisplayed()
    }

    private suspend fun awaitTerminalProgress(
        scheduler: WorkManagerArchiveScheduler,
        opId: String,
    ): OperationProgress = withTimeout(30_000L) {
        scheduler.observeOperation(opId).first { progress ->
            progress is OperationProgress.Succeeded ||
                progress is OperationProgress.Failed ||
                progress is OperationProgress.Cancelled
        }
    }

    /**
     * Creates a test directory under external cache / OS temp outside protected internal `dataDir`
     * so `SafFileGateway` permits `file://` access during end-to-end Worker tests.
     */
    private fun createExternalTestDir(prefix: String): File {
        val appContext = InstrumentationRegistry.getInstrumentation().targetContext
        val base = appContext.externalCacheDir ?: File("/sdcard/Android/data/${appContext.packageName}/cache")
        return File(base, "${prefix}_${System.nanoTime()}").apply { mkdirs() }
    }

    /**
     * Builds a standards-compliant ECMA-119 ISO-9660 Level 1 image containing a single file.
     */
    private fun buildMinimalIso9660Image(upperFileName: String, payload: ByteArray): ByteArray {
        val sectorSize = 2048
        val payloadSectors = ((payload.size + sectorSize - 1) / sectorSize).coerceAtLeast(1)
        val totalSectors = 24 + payloadSectors
        val image = ByteArray(totalSectors * sectorSize)
        "LOCALZIP_SYSAREA".toByteArray(Charsets.US_ASCII).copyInto(image, 0)

        fun putBothEndian16(offset: Int, value: Int) {
            ByteBuffer.wrap(image, offset, 2).order(ByteOrder.LITTLE_ENDIAN).putShort(value.toShort())
            ByteBuffer.wrap(image, offset + 2, 2).order(ByteOrder.BIG_ENDIAN).putShort(value.toShort())
        }

        fun putBothEndian32(offset: Int, value: Int) {
            ByteBuffer.wrap(image, offset, 4).order(ByteOrder.LITTLE_ENDIAN).putInt(value)
            ByteBuffer.wrap(image, offset + 4, 4).order(ByteOrder.BIG_ENDIAN).putInt(value)
        }

        fun writeDirRecord(offset: Int, extentLba: Int, dataLen: Int, isDir: Boolean, idBytes: ByteArray): Int {
            val rawLen = 33 + idBytes.size
            val recordLen = if (rawLen % 2 == 0) rawLen else rawLen + 1
            image[offset] = recordLen.toByte()
            image[offset + 1] = 0
            putBothEndian32(offset + 2, extentLba)
            putBothEndian32(offset + 10, dataLen)
            image[offset + 18] = 126.toByte() // 2026 - 1900
            image[offset + 19] = 12
            image[offset + 20] = 8
            image[offset + 21] = 12
            image[offset + 25] = if (isDir) 0x02 else 0x00
            putBothEndian16(offset + 28, 1)
            image[offset + 32] = idBytes.size.toByte()
            System.arraycopy(idBytes, 0, image, offset + 33, idBytes.size)
            return recordLen
        }

        // Sector 16: Primary Volume Descriptor (strictly conforming to libarchive isPVD validation)
        val pvd = 16 * sectorSize
        image[pvd] = 1
        "CD001".toByteArray(Charsets.US_ASCII).copyInto(image, pvd + 1)
        image[pvd + 6] = 1
        " ".repeat(32).toByteArray(Charsets.US_ASCII).copyInto(image, pvd + 8)
        "LOCALZIP                        ".toByteArray(Charsets.US_ASCII).copyInto(image, pvd + 40)
        putBothEndian32(pvd + 80, totalSectors)
        putBothEndian16(pvd + 120, 1)
        putBothEndian16(pvd + 124, 1)
        putBothEndian16(pvd + 128, sectorSize)
        putBothEndian32(pvd + 132, 10)
        ByteBuffer.wrap(image, pvd + 140, 4).order(ByteOrder.LITTLE_ENDIAN).putInt(18)
        ByteBuffer.wrap(image, pvd + 148, 4).order(ByteOrder.BIG_ENDIAN).putInt(19)
        writeDirRecord(pvd + 156, extentLba = 20, dataLen = sectorSize, isDir = true, idBytes = byteArrayOf(0x00))
        java.util.Arrays.fill(image, pvd + 190, pvd + 813, ' '.code.toByte())
        for (dtOffset in intArrayOf(813, 830, 847, 864)) {
            java.util.Arrays.fill(image, pvd + dtOffset, pvd + dtOffset + 16, '0'.code.toByte())
            image[pvd + dtOffset + 16] = 0
        }
        image[pvd + 881] = 1
        java.util.Arrays.fill(image, pvd + 883, pvd + 1395, ' '.code.toByte())

        // Sector 17: Volume Descriptor Set Terminator
        val term = 17 * sectorSize
        image[term] = 255.toByte()
        "CD001".toByteArray(Charsets.US_ASCII).copyInto(image, term + 1)
        image[term + 6] = 1

        // Sector 18: L-Path Table & Sector 19: M-Path Table
        val lpt = 18 * sectorSize
        image[lpt] = 1
        ByteBuffer.wrap(image, lpt + 2, 4).order(ByteOrder.LITTLE_ENDIAN).putInt(20)
        ByteBuffer.wrap(image, lpt + 6, 2).order(ByteOrder.LITTLE_ENDIAN).putShort(1)

        val mpt = 19 * sectorSize
        image[mpt] = 1
        ByteBuffer.wrap(image, mpt + 2, 4).order(ByteOrder.BIG_ENDIAN).putInt(20)
        ByteBuffer.wrap(image, mpt + 6, 2).order(ByteOrder.BIG_ENDIAN).putShort(1)

        // Sector 20: Root Directory
        var dirCursor = 20 * sectorSize
        dirCursor += writeDirRecord(dirCursor, 20, sectorSize, isDir = true, idBytes = byteArrayOf(0x00))
        dirCursor += writeDirRecord(dirCursor, 20, sectorSize, isDir = true, idBytes = byteArrayOf(0x01))
        val isoIdentifier = "$upperFileName;1".toByteArray(Charsets.US_ASCII)
        writeDirRecord(dirCursor, 21, payload.size, isDir = false, idBytes = isoIdentifier)

        // Sector 21+: File data
        System.arraycopy(payload, 0, image, 21 * sectorSize, payload.size)
        return image
    }
}
