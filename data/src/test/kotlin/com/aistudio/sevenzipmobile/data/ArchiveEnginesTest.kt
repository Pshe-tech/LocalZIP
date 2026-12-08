package com.aistudio.sevenzipmobile.data

import com.aistudio.sevenzipmobile.data.engine.ArchiveInputSource
import com.aistudio.sevenzipmobile.data.engine.FileExtractionTarget
import com.aistudio.sevenzipmobile.data.engine.ProgressObserver
import com.aistudio.sevenzipmobile.data.engine.SevenZipArchiveEngine
import com.aistudio.sevenzipmobile.data.engine.StreamArchiveEngine
import com.aistudio.sevenzipmobile.data.engine.ZipArchiveEngine
import com.aistudio.sevenzipmobile.data.preview.PreviewCacheManager
import com.aistudio.sevenzipmobile.data.security.KeystoreCipher
import com.aistudio.sevenzipmobile.domain.model.ArchiveError
import com.aistudio.sevenzipmobile.domain.model.ArchiveFormat
import com.aistudio.sevenzipmobile.domain.security.ArchiveDomainException
import com.aistudio.sevenzipmobile.domain.security.ArchiveExceptionHandler
import com.aistudio.sevenzipmobile.domain.security.ArchiveQuotaExceededException
import com.aistudio.sevenzipmobile.domain.security.PathTraversalException
import org.apache.commons.compress.archivers.tar.TarArchiveEntry
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream
import org.apache.commons.compress.archivers.tar.TarConstants
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.Charset
import java.security.MessageDigest
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

class ArchiveEnginesTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private val zipEngine = ZipArchiveEngine()
    private val sevenZipEngine = SevenZipArchiveEngine()
    private val streamEngine = StreamArchiveEngine()
    private val noopObserver = ProgressObserver { _, _, _, _, _ -> }

    @Test
    fun `zip engine creates AES-256 encrypted zip, modifies entries, and extracts with correct password`() {
        val archiveFile = File(tempFolder.root, "secure.zip")
        val payload = "Hello 7-Zip Mobile AES-256!".toByteArray()
        val extraPayload = "Extra entry content".toByteArray()

        zipEngine.create(
            outputArchiveFile = archiveFile,
            sources = listOf(inputSource("docs/hello.txt", payload)),
            password = "StrongPassword123".toCharArray(),
            isCancelled = { false },
            observer = noopObserver,
        )

        zipEngine.addEntries(
            archiveFile = archiveFile,
            sources = listOf(inputSource("docs/extra.txt", extraPayload)),
            password = "StrongPassword123".toCharArray(),
            isCancelled = { false },
            observer = noopObserver,
        )

        val entries = zipEngine.listContents(archiveFile, ArchiveFormat.ZIP, "secure.zip", "StrongPassword123".toCharArray())
        assertEquals(2, entries.size)
        assertTrue(entries.all { it.isEncrypted })

        val badListEx = assertThrows(ArchiveDomainException::class.java) {
            zipEngine.listContents(archiveFile, ArchiveFormat.ZIP, "secure.zip", "WrongPassword".toCharArray())
        }
        assertEquals(ArchiveError.InvalidPassword, badListEx.error)

        val originalArchiveSha = sha256(archiveFile.readBytes())
        val badDeleteEx = assertThrows(ArchiveDomainException::class.java) {
            zipEngine.deleteEntries(
                archiveFile = archiveFile,
                entryPaths = setOf("docs/extra.txt"),
                password = "WrongPassword".toCharArray(),
                isCancelled = { false },
                observer = noopObserver,
            )
        }
        assertEquals(ArchiveError.InvalidPassword, badDeleteEx.error)
        assertEquals(originalArchiveSha, sha256(archiveFile.readBytes()))

        zipEngine.deleteEntries(
            archiveFile = archiveFile,
            entryPaths = setOf("docs/extra.txt"),
            password = "StrongPassword123".toCharArray(),
            isCancelled = { false },
            observer = noopObserver,
        )

        val badOut = tempFolder.newFolder("bad_zip_out")
        val existingBytes = "0123456789abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOP".toByteArray()
        assertEquals(52, existingBytes.size)
        val existingFile = File(badOut, "docs/hello.txt").apply {
            parentFile?.mkdirs()
            writeBytes(existingBytes)
        }
        val ex = assertThrows(ArchiveDomainException::class.java) {
            zipEngine.extract(
                archiveFile = archiveFile,
                format = ArchiveFormat.ZIP,
                fileName = "secure.zip",
                target = FileExtractionTarget(badOut),
                selectedPaths = null,
                password = "WrongPassword".toCharArray(),
                isCancelled = { false },
                observer = noopObserver,
            )
        }
        assertEquals(ArchiveError.InvalidPassword, ex.error)
        assertEquals(52L, existingFile.length())
        assertEquals(sha256(existingBytes), sha256(existingFile.readBytes()))

        val goodOut = tempFolder.newFolder("good_zip_out")
        val extracted = zipEngine.extract(
            archiveFile = archiveFile,
            format = ArchiveFormat.ZIP,
            fileName = "secure.zip",
            target = FileExtractionTarget(goodOut),
            selectedPaths = null,
            password = "StrongPassword123".toCharArray(),
            isCancelled = { false },
            observer = noopObserver,
        )
        assertEquals(1, extracted)
        assertEquals(sha256(payload), sha256(File(goodOut, "docs/hello.txt").readBytes()))
        assertFalse(File(goodOut, "docs/extra.txt").exists())
    }

    @Test
    fun `zip deletion preserves cyrillic names, nested dirs, empty and binary files, and passes independent java zip check`() {
        val archiveFile = File(tempFolder.root, "cyrillic_bundle.zip")
        val textBytes = "Привет, локальный ZIP-архив! Проверка целостности.".toByteArray()
        val binaryBytes = ByteArray(4096) { i -> ((i * 31 + 17) and 0xFF).toByte() }
        val emptyBytes = ByteArray(0)
        val removeBytes = "Временный файл для удаления".toByteArray()

        zipEngine.create(
            outputArchiveFile = archiveFile,
            sources = listOf(
                dirSource("документы/вложенная"),
                inputSource("документы/отчёт.txt", textBytes),
                inputSource("документы/пустой.txt", emptyBytes),
                inputSource("бинарник/данные.bin", binaryBytes),
                inputSource("удалить/временный.txt", removeBytes),
            ),
            password = null,
            isCancelled = { false },
            observer = noopObserver,
        )

        zipEngine.deleteEntries(
            archiveFile = archiveFile,
            entryPaths = setOf("удалить/временный.txt"),
            password = null,
            isCancelled = { false },
            observer = noopObserver,
        )

        val remaining = zipEngine.listContents(archiveFile, ArchiveFormat.ZIP, archiveFile.name, null)
        val remainingPaths = remaining.map { it.path }.toSet()
        assertTrue(remainingPaths.contains("документы/отчёт.txt"))
        assertTrue(remainingPaths.contains("документы/пустой.txt"))
        assertTrue(remainingPaths.contains("бинарник/данные.bin"))
        assertFalse(remainingPaths.contains("удалить/временный.txt"))

        ZipFile(archiveFile, Charsets.UTF_8).use { stdZip ->
            val stdNames = stdZip.entries().toList().map { it.name.trimEnd('/') }.toSet()
            assertTrue(stdNames.contains("документы/отчёт.txt"))
            assertTrue(stdNames.contains("документы/пустой.txt"))
            assertTrue(stdNames.contains("бинарник/данные.bin"))
            assertFalse(stdNames.contains("удалить/временный.txt"))

            assertEquals(sha256(textBytes), sha256(stdZip.getInputStream(stdZip.getEntry("документы/отчёт.txt")).readBytes()))
            assertEquals(sha256(emptyBytes), sha256(stdZip.getInputStream(stdZip.getEntry("документы/пустой.txt")).readBytes()))
            assertEquals(sha256(binaryBytes), sha256(stdZip.getInputStream(stdZip.getEntry("бинарник/данные.bin")).readBytes()))
        }

        val outDir = tempFolder.newFolder("out_cyrillic_zip")
        zipEngine.extract(
            archiveFile = archiveFile,
            format = ArchiveFormat.ZIP,
            fileName = archiveFile.name,
            target = FileExtractionTarget(outDir),
            selectedPaths = null,
            password = null,
            isCancelled = { false },
            observer = noopObserver,
        )
        assertEquals(sha256(textBytes), sha256(File(outDir, "документы/отчёт.txt").readBytes()))
        assertEquals(sha256(emptyBytes), sha256(File(outDir, "документы/пустой.txt").readBytes()))
        assertEquals(sha256(binaryBytes), sha256(File(outDir, "бинарник/данные.bin").readBytes()))

        zipEngine.deleteEntries(
            archiveFile = archiveFile,
            entryPaths = remainingPaths,
            password = null,
            isCancelled = { false },
            observer = noopObserver,
        )
        assertTrue(zipEngine.listContents(archiveFile, ArchiveFormat.ZIP, archiveFile.name, null).isEmpty())
        ZipFile(archiveFile, Charsets.UTF_8).use { stdZip ->
            assertEquals(0, stdZip.size())
        }
    }

    @Test
    fun `zip engine decodes CP866 and Windows-1251 legacy filenames on list, extract, and delete`() {
        val encodings = listOf("IBM866", "windows-1251")
        val keepName = "Отчёт/Документ_итог.txt"
        val dropName = "Отчёт/Черновик.txt"
        val keepBytes = "Содержимое документа в legacy ZIP".toByteArray()
        val dropBytes = "Удаляемый черновик".toByteArray()

        for (charsetName in encodings) {
            val charset = Charset.forName(charsetName)
            val legacyZip = File(tempFolder.root, "legacy_${charsetName}.zip")
            ZipOutputStream(legacyZip.outputStream(), charset).use { zos ->
                zos.putNextEntry(ZipEntry(keepName))
                zos.write(keepBytes)
                zos.closeEntry()
                zos.putNextEntry(ZipEntry(dropName))
                zos.write(dropBytes)
                zos.closeEntry()
            }

            val listed = zipEngine.listContents(legacyZip, ArchiveFormat.ZIP, legacyZip.name, null)
            assertEquals(setOf(keepName, dropName), listed.map { it.path }.toSet())

            val extractDir = tempFolder.newFolder("extract_${charsetName}")
            zipEngine.extract(
                archiveFile = legacyZip,
                format = ArchiveFormat.ZIP,
                fileName = legacyZip.name,
                target = FileExtractionTarget(extractDir),
                selectedPaths = null,
                password = null,
                isCancelled = { false },
                observer = noopObserver,
            )
            assertEquals(sha256(keepBytes), sha256(File(extractDir, keepName).readBytes()))
            assertEquals(sha256(dropBytes), sha256(File(extractDir, dropName).readBytes()))

            zipEngine.deleteEntries(
                archiveFile = legacyZip,
                entryPaths = setOf(dropName),
                password = null,
                isCancelled = { false },
                observer = noopObserver,
            )
            val afterDelete = zipEngine.listContents(legacyZip, ArchiveFormat.ZIP, legacyZip.name, null)
            assertEquals(listOf(keepName), afterDelete.map { it.path })

            val afterExtractDir = tempFolder.newFolder("extract_after_${charsetName}")
            zipEngine.extract(
                archiveFile = legacyZip,
                format = ArchiveFormat.ZIP,
                fileName = legacyZip.name,
                target = FileExtractionTarget(afterExtractDir),
                selectedPaths = null,
                password = null,
                isCancelled = { false },
                observer = noopObserver,
            )
            assertEquals(sha256(keepBytes), sha256(File(afterExtractDir, keepName).readBytes()))
            assertFalse(File(afterExtractDir, dropName).exists())
        }
    }

    @Test
    fun `corrupted truncated unencrypted zip maps to definite CorruptedArchive and subsequent valid zip opens cleanly`() {
        val validZip = File(tempFolder.root, "valid_after_error.zip")
        val payload = "Valid ZIP content after error".toByteArray()
        zipEngine.create(
            outputArchiveFile = validZip,
            sources = listOf(inputSource("ok.txt", payload)),
            password = null,
            isCancelled = { false },
            observer = noopObserver,
        )
        val fullBytes = validZip.readBytes()
        val truncatedZip = File(tempFolder.root, "truncated.zip").apply {
            writeBytes(fullBytes.copyOfRange(0, (fullBytes.size / 2).coerceAtLeast(12)))
        }

        val ex = assertThrows(ArchiveDomainException::class.java) {
            zipEngine.listContents(truncatedZip, ArchiveFormat.ZIP, truncatedZip.name, null)
        }
        assertTrue(ex.error is ArchiveError.CorruptedArchive)
        val corrupted = ex.error as ArchiveError.CorruptedArchive
        assertFalse(corrupted.possibleWrongPassword)
        assertEquals("Invalid ZIP archive", corrupted.technicalDetail)

        val validEntries = zipEngine.listContents(validZip, ArchiveFormat.ZIP, validZip.name, null)
        assertEquals(listOf("ok.txt"), validEntries.map { it.path })
    }

    @Test
    fun `zip with Info-ZIP Unicode Path 0x7075 resolves Otchet 01 txt and preserves name and SHA-256 after deleting neighbor`() {
        val archiveFile = File(tempFolder.root, "unicode_path_0x7075.zip")
        val reportName = "Отчёт 01.txt"
        val reportBytes = "Финансовый отчёт за 2026 год — проверка SHA-256 и 0x7075.".toByteArray(Charsets.UTF_8)
        val neighborName = "temp_neighbor.txt"
        val neighborBytes = "Удаляемый соседний файл".toByteArray(Charsets.UTF_8)

        val fallbackAsciiName = "report_01.txt"
        val fallbackRawBytes = fallbackAsciiName.toByteArray(Charsets.US_ASCII)
        val unicodeExtra = buildInfoZipUnicodePathExtra(fallbackRawBytes, reportName)

        ZipOutputStream(archiveFile.outputStream(), Charset.forName("IBM437")).use { zos ->
            val reportEntry = ZipEntry(fallbackAsciiName).apply {
                extra = unicodeExtra
            }
            zos.putNextEntry(reportEntry)
            zos.write(reportBytes)
            zos.closeEntry()

            zos.putNextEntry(ZipEntry(neighborName))
            zos.write(neighborBytes)
            zos.closeEntry()
        }

        val listedBefore = zipEngine.listContents(archiveFile, ArchiveFormat.ZIP, archiveFile.name, null)
        assertEquals(setOf(reportName, neighborName), listedBefore.map { it.path }.toSet())

        val removed = zipEngine.deleteEntries(
            archiveFile = archiveFile,
            entryPaths = setOf(neighborName),
            password = null,
            isCancelled = { false },
            observer = noopObserver,
        )
        assertEquals(1, removed)

        val listedAfter = zipEngine.listContents(archiveFile, ArchiveFormat.ZIP, archiveFile.name, null)
        assertEquals(listOf(reportName), listedAfter.map { it.path })

        ZipFile(archiveFile, Charsets.UTF_8).use { stdZip ->
            val entries = stdZip.entries().toList()
            assertEquals(listOf(reportName), entries.map { it.name })
            val actualBytes = stdZip.getInputStream(stdZip.getEntry(reportName)).readBytes()
            assertEquals(sha256(reportBytes), sha256(actualBytes))
        }

        org.apache.commons.compress.archivers.zip.ZipFile.builder().setFile(archiveFile).get().use { ccZip ->
            val entries = ccZip.entries.toList()
            assertEquals(listOf(reportName), entries.map { it.name })
            val actualBytes = ccZip.getInputStream(ccZip.getEntry(reportName)).readBytes()
            assertEquals(sha256(reportBytes), sha256(actualBytes))
        }

        val outDir = tempFolder.newFolder("extract_0x7075")
        val extracted = zipEngine.extract(
            archiveFile = archiveFile,
            format = ArchiveFormat.ZIP,
            fileName = archiveFile.name,
            target = FileExtractionTarget(outDir),
            selectedPaths = null,
            password = null,
            isCancelled = { false },
            observer = noopObserver,
        )
        assertEquals(1, extracted)
        assertEquals(sha256(reportBytes), sha256(File(outDir, reportName).readBytes()))
        assertFalse(File(outDir, neighborName).exists())
    }

    @Test
    fun `7z engine creates, lists, and extracts unencrypted archive with SHA-256 verification`() {
        val archiveFile = File(tempFolder.root, "plain.7z")
        val textBytes = "Кириллица в 7Z без пароля".toByteArray()
        val binBytes = ByteArray(2048) { i -> ((i * 13 + 7) and 0xFF).toByte() }
        val emptyBytes = ByteArray(0)

        sevenZipEngine.create(
            outputArchiveFile = archiveFile,
            sources = listOf(
                dirSource("каталог/подкаталог"),
                inputSource("каталог/файл.txt", textBytes),
                inputSource("каталог/пустой.txt", emptyBytes),
                inputSource("бинарник.bin", binBytes),
            ),
            password = null,
            isCancelled = { false },
            observer = noopObserver,
        )

        val entries = sevenZipEngine.listContents(archiveFile, ArchiveFormat.SEVEN_Z, archiveFile.name, null)
        assertTrue(entries.none { it.isEncrypted })
        assertTrue(entries.map { it.path }.containsAll(listOf("каталог/файл.txt", "каталог/пустой.txt", "бинарник.bin")))

        val outDir = tempFolder.newFolder("out_plain_7z")
        sevenZipEngine.extract(
            archiveFile = archiveFile,
            format = ArchiveFormat.SEVEN_Z,
            fileName = archiveFile.name,
            target = FileExtractionTarget(outDir),
            selectedPaths = null,
            password = null,
            isCancelled = { false },
            observer = noopObserver,
        )
        assertEquals(sha256(textBytes), sha256(File(outDir, "каталог/файл.txt").readBytes()))
        assertEquals(sha256(emptyBytes), sha256(File(outDir, "каталог/пустой.txt").readBytes()))
        assertEquals(sha256(binBytes), sha256(File(outDir, "бинарник.bin").readBytes()))
    }

    @Test
    fun `7z engine creates, lists, modifies, and extracts encrypted archive without truncating existing files on wrong password`() {
        val archiveFile = File(tempFolder.root, "bundle.7z")
        val updatedFile = File(tempFolder.root, "bundle_updated.7z")
        val data1 = "7z payload one".toByteArray()
        val data2 = "7z payload two".toByteArray()

        sevenZipEngine.create(
            outputArchiveFile = archiveFile,
            sources = listOf(inputSource("alpha.txt", data1)),
            password = "7zSecret".toCharArray(),
            isCancelled = { false },
            observer = noopObserver,
        )

        sevenZipEngine.addEntries(
            archiveFile = archiveFile,
            tempOutputFile = updatedFile,
            sources = listOf(inputSource("beta.txt", data2)),
            password = "7zSecret".toCharArray(),
            isCancelled = { false },
            observer = noopObserver,
        )

        val listedNoPass = sevenZipEngine.listContents(updatedFile, ArchiveFormat.SEVEN_Z, "bundle.7z", null)
        assertEquals(listOf("alpha.txt", "beta.txt"), listedNoPass.map { it.path })
        assertTrue(listedNoPass.all { it.isEncrypted })

        val entries = sevenZipEngine.listContents(updatedFile, ArchiveFormat.SEVEN_Z, "bundle.7z", "7zSecret".toCharArray())
        assertEquals(listOf("alpha.txt", "beta.txt"), entries.map { it.path })
        assertTrue(entries.all { it.isEncrypted })

        val badListEx = assertThrows(ArchiveDomainException::class.java) {
            sevenZipEngine.listContents(updatedFile, ArchiveFormat.SEVEN_Z, "bundle.7z", "Wrong7zPass".toCharArray())
        }
        assertEquals(ArchiveError.InvalidPassword, badListEx.error)

        val outDir = tempFolder.newFolder("out_7z")
        val existingBytes = "0123456789abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOP".toByteArray()
        assertEquals(52, existingBytes.size)
        val existingAlpha = File(outDir, "alpha.txt").apply {
            writeBytes(existingBytes)
        }

        val noPassExtractEx = assertThrows(ArchiveDomainException::class.java) {
            sevenZipEngine.extract(
                archiveFile = updatedFile,
                format = ArchiveFormat.SEVEN_Z,
                fileName = "bundle.7z",
                target = FileExtractionTarget(outDir),
                selectedPaths = null,
                password = null,
                isCancelled = { false },
                observer = noopObserver,
            )
        }
        assertEquals(ArchiveError.PasswordRequired, noPassExtractEx.error)
        assertEquals(52L, existingAlpha.length())
        assertEquals(sha256(existingBytes), sha256(existingAlpha.readBytes()))

        val badExtractEx = assertThrows(ArchiveDomainException::class.java) {
            sevenZipEngine.extract(
                archiveFile = updatedFile,
                format = ArchiveFormat.SEVEN_Z,
                fileName = "bundle.7z",
                target = FileExtractionTarget(outDir),
                selectedPaths = null,
                password = "Wrong7zPass".toCharArray(),
                isCancelled = { false },
                observer = noopObserver,
            )
        }
        assertEquals(ArchiveError.InvalidPassword, badExtractEx.error)
        assertTrue(existingAlpha.exists())
        assertEquals(52L, existingAlpha.length())
        assertEquals(sha256(existingBytes), sha256(existingAlpha.readBytes()))
        assertFalse(File(outDir, "beta.txt").exists())

        val count = sevenZipEngine.extract(
            archiveFile = updatedFile,
            format = ArchiveFormat.SEVEN_Z,
            fileName = "bundle.7z",
            target = FileExtractionTarget(outDir),
            selectedPaths = null,
            password = "7zSecret".toCharArray(),
            isCancelled = { false },
            observer = noopObserver,
        )
        assertEquals(2, count)
        assertEquals(sha256(data1), sha256(File(outDir, "alpha.txt").readBytes()))
        assertEquals(sha256(data2), sha256(File(outDir, "beta.txt").readBytes()))
    }

    @Test
    fun `7z deletion returns exact count for 1 and 2 deleted entries on plain and encrypted archives and preserves remaining SHA-256`() {
        val plain7z = File(tempFolder.root, "plain_del.7z")
        val f1 = "File one payload".toByteArray()
        val f2 = "File two payload".toByteArray()
        val f3 = "File three payload".toByteArray()
        val empty = ByteArray(0)

        sevenZipEngine.create(
            outputArchiveFile = plain7z,
            sources = listOf(
                inputSource("a.txt", f1),
                inputSource("b.txt", f2),
                inputSource("c.txt", f3),
                inputSource("empty.txt", empty),
            ),
            password = null,
            isCancelled = { false },
            observer = noopObserver,
        )

        val plainAfterOne = File(tempFolder.root, "plain_del_1.7z")
        val deletedOnePlain = sevenZipEngine.deleteEntries(
            archiveFile = plain7z,
            tempOutputFile = plainAfterOne,
            entryPathsToDelete = setOf("empty.txt"),
            password = null,
            isCancelled = { false },
            observer = noopObserver,
        )
        assertEquals(1, deletedOnePlain)

        val plainAfterTwo = File(tempFolder.root, "plain_del_2.7z")
        val deletedTwoPlain = sevenZipEngine.deleteEntries(
            archiveFile = plainAfterOne,
            tempOutputFile = plainAfterTwo,
            entryPathsToDelete = setOf("a.txt", "b.txt"),
            password = null,
            isCancelled = { false },
            observer = noopObserver,
        )
        assertEquals(2, deletedTwoPlain)

        val outPlain = tempFolder.newFolder("out_plain_del")
        sevenZipEngine.extract(
            archiveFile = plainAfterTwo,
            format = ArchiveFormat.SEVEN_Z,
            fileName = plainAfterTwo.name,
            target = FileExtractionTarget(outPlain),
            selectedPaths = null,
            password = null,
            isCancelled = { false },
            observer = noopObserver,
        )
        assertEquals(sha256(f3), sha256(File(outPlain, "c.txt").readBytes()))
        assertFalse(File(outPlain, "a.txt").exists())
        assertFalse(File(outPlain, "b.txt").exists())
        assertFalse(File(outPlain, "empty.txt").exists())

        val enc7z = File(tempFolder.root, "enc_del.7z")
        sevenZipEngine.create(
            outputArchiveFile = enc7z,
            sources = listOf(
                inputSource("a.txt", f1),
                inputSource("b.txt", f2),
                inputSource("c.txt", f3),
                inputSource("empty.txt", empty),
            ),
            password = "Pass7z!".toCharArray(),
            isCancelled = { false },
            observer = noopObserver,
        )
        val originalEncSha = sha256(enc7z.readBytes())
        val wrongPassOut = File(tempFolder.root, "enc_del_wrong.7z")
        val wrongEx = assertThrows(ArchiveDomainException::class.java) {
            sevenZipEngine.deleteEntries(
                archiveFile = enc7z,
                tempOutputFile = wrongPassOut,
                entryPathsToDelete = setOf("a.txt", "b.txt", "c.txt", "empty.txt"),
                password = "Wrong!".toCharArray(),
                isCancelled = { false },
                observer = noopObserver,
            )
        }
        assertEquals(ArchiveError.InvalidPassword, wrongEx.error)
        assertEquals(originalEncSha, sha256(enc7z.readBytes()))
        assertFalse(wrongPassOut.exists())

        val encAfterOne = File(tempFolder.root, "enc_del_1.7z")
        val deletedOneEnc = sevenZipEngine.deleteEntries(
            archiveFile = enc7z,
            tempOutputFile = encAfterOne,
            entryPathsToDelete = setOf("empty.txt"),
            password = "Pass7z!".toCharArray(),
            isCancelled = { false },
            observer = noopObserver,
        )
        assertEquals(1, deletedOneEnc)

        val encAfterTwo = File(tempFolder.root, "enc_del_2.7z")
        val deletedTwoEnc = sevenZipEngine.deleteEntries(
            archiveFile = encAfterOne,
            tempOutputFile = encAfterTwo,
            entryPathsToDelete = setOf("a.txt", "b.txt"),
            password = "Pass7z!".toCharArray(),
            isCancelled = { false },
            observer = noopObserver,
        )
        assertEquals(2, deletedTwoEnc)

        val outEnc = tempFolder.newFolder("out_enc_del")
        sevenZipEngine.extract(
            archiveFile = encAfterTwo,
            format = ArchiveFormat.SEVEN_Z,
            fileName = encAfterTwo.name,
            target = FileExtractionTarget(outEnc),
            selectedPaths = null,
            password = "Pass7z!".toCharArray(),
            isCancelled = { false },
            observer = noopObserver,
        )
        assertEquals(sha256(f3), sha256(File(outEnc, "c.txt").readBytes()))
    }

    @Test
    fun `header-encrypted 7z opens read-only, rejects delete and add, and preserves original archive SHA-256 byte-for-byte`() {
        val baseEnc7z = File(tempFolder.root, "base_enc.7z")
        val docBytes = "Секретный документ в 7Z с шифрованием заголовка".toByteArray(Charsets.UTF_8)
        val emptyBytes = ByteArray(0)
        val password = "HeaderSecret42!".toCharArray()

        sevenZipEngine.create(
            outputArchiveFile = baseEnc7z,
            sources = listOf(
                inputSource("secret/doc.txt", docBytes),
                inputSource("empty.txt", emptyBytes),
            ),
            password = password,
            isCancelled = { false },
            observer = noopObserver,
        )

        val headerEnc7z = File(tempFolder.root, "header_encrypted.7z")
        encryptSevenZHeader(baseEnc7z, headerEnc7z, password)
        val originalArchiveSha = sha256(headerEnc7z.readBytes())

        assertTrue(sevenZipEngine.isHeaderEncrypted(headerEnc7z))

        val noPassEx = assertThrows(ArchiveDomainException::class.java) {
            sevenZipEngine.listContents(headerEnc7z, ArchiveFormat.SEVEN_Z, headerEnc7z.name, null)
        }
        assertEquals(ArchiveError.PasswordRequired, noPassEx.error)

        val wrongPassEx = assertThrows(ArchiveDomainException::class.java) {
            sevenZipEngine.listContents(headerEnc7z, ArchiveFormat.SEVEN_Z, headerEnc7z.name, "WrongPass".toCharArray())
        }
        assertEquals(ArchiveError.InvalidPassword, wrongPassEx.error)

        val listed = sevenZipEngine.listContents(headerEnc7z, ArchiveFormat.SEVEN_Z, headerEnc7z.name, password)
        assertEquals(setOf("secret/doc.txt", "empty.txt"), listed.map { it.path }.toSet())
        assertTrue(listed.all { it.isHeaderEncrypted })
        assertTrue(listed.all { it.isEncrypted })

        val outDir = tempFolder.newFolder("extract_header_enc_7z")
        val extracted = sevenZipEngine.extract(
            archiveFile = headerEnc7z,
            format = ArchiveFormat.SEVEN_Z,
            fileName = headerEnc7z.name,
            target = FileExtractionTarget(outDir),
            selectedPaths = setOf("secret/doc.txt"),
            password = password,
            isCancelled = { false },
            observer = noopObserver,
        )
        assertEquals(1, extracted)
        assertEquals(sha256(docBytes), sha256(File(outDir, "secret/doc.txt").readBytes()))
        assertFalse(File(outDir, "empty.txt").exists())

        val attemptedDeleteOut = File(tempFolder.root, "attempted_del.7z")
        val deleteEx = assertThrows(ArchiveDomainException::class.java) {
            sevenZipEngine.deleteEntries(
                archiveFile = headerEnc7z,
                tempOutputFile = attemptedDeleteOut,
                entryPathsToDelete = setOf("empty.txt"),
                password = password,
                isCancelled = { false },
                observer = noopObserver,
            )
        }
        assertTrue(deleteEx.error is ArchiveError.UnsupportedOperation)
        assertFalse(attemptedDeleteOut.exists())
        assertEquals(originalArchiveSha, sha256(headerEnc7z.readBytes()))

        val attemptedAddOut = File(tempFolder.root, "attempted_add.7z")
        val addEx = assertThrows(ArchiveDomainException::class.java) {
            sevenZipEngine.addEntries(
                archiveFile = headerEnc7z,
                tempOutputFile = attemptedAddOut,
                sources = listOf(inputSource("new.txt", "new".toByteArray())),
                password = password,
                isCancelled = { false },
                observer = noopObserver,
            )
        }
        assertTrue(addEx.error is ArchiveError.UnsupportedOperation)
        assertFalse(attemptedAddOut.exists())
        assertEquals(originalArchiveSha, sha256(headerEnc7z.readBytes()))
    }

    @Test
    fun `corrupted unencrypted 7z maps to CorruptedArchive even when password is provided`() {
        val archiveFile = File(tempFolder.root, "corrupt.7z")
        sevenZipEngine.create(
            outputArchiveFile = archiveFile,
            sources = listOf(inputSource("alpha.txt", "Some unencrypted 7z content ".repeat(20).toByteArray())),
            password = null,
            isCancelled = { false },
            observer = noopObserver,
        )
        val raw = archiveFile.readBytes()
        for (i in 32 until minOf(raw.size, 64)) {
            raw[i] = (raw[i].toInt() xor 0xFF).toByte()
        }
        archiveFile.writeBytes(raw)

        val outDir = tempFolder.newFolder("out_corrupt_7z")
        val error = runCatching {
            sevenZipEngine.extract(
                archiveFile = archiveFile,
                format = ArchiveFormat.SEVEN_Z,
                fileName = archiveFile.name,
                target = FileExtractionTarget(outDir),
                selectedPaths = null,
                password = "SomePassword".toCharArray(),
                isCancelled = { false },
                observer = noopObserver,
            )
        }.exceptionOrNull()?.let { ArchiveExceptionHandler.handle(it) }
        assertTrue(error is ArchiveError.CorruptedArchive)
        assertFalse((error as ArchiveError.CorruptedArchive).possibleWrongPassword)
    }

    @Test
    fun `stream engine round-trips tar, gz, bz2, xz, lz4, and zstd with SHA-256 verification`() {
        val payload = "Streaming compression payload repeated ".repeat(64).toByteArray()

        val tarFile = File(tempFolder.root, "pack.tar")
        tarFile.outputStream().use { out ->
            streamEngine.create(
                outputStream = out,
                format = ArchiveFormat.TAR,
                sources = listOf(
                    inputSource("a/one.txt", payload),
                    inputSource("a/two.txt", "two".toByteArray()),
                ),
                isCancelled = { false },
                observer = noopObserver,
            )
        }
        val tarOut = tempFolder.newFolder("out_tar")
        assertEquals(
            2,
            streamEngine.extract(
                archiveFile = tarFile,
                format = ArchiveFormat.TAR,
                fileName = "pack.tar",
                target = FileExtractionTarget(tarOut),
                selectedPaths = null,
                password = null,
                isCancelled = { false },
                observer = noopObserver,
            ),
        )
        assertEquals(sha256(payload), sha256(File(tarOut, "a/one.txt").readBytes()))
        assertEquals("two", File(tarOut, "a/two.txt").readText())

        val singleFormats = listOf(
            ArchiveFormat.GZIP to "notes.txt.gz",
            ArchiveFormat.BZIP2 to "notes.txt.bz2",
            ArchiveFormat.XZ to "notes.txt.xz",
            ArchiveFormat.LZ4 to "notes.txt.lz4",
            ArchiveFormat.ZSTD to "notes.txt.zst",
        )
        for ((format, fileName) in singleFormats) {
            val outFile = File(tempFolder.root, fileName)
            outFile.outputStream().use { out ->
                streamEngine.create(
                    outputStream = out,
                    format = format,
                    sources = listOf(inputSource("notes.txt", payload)),
                    isCancelled = { false },
                    observer = noopObserver,
                )
            }
            val extractDir = tempFolder.newFolder("extract_${format.primaryExtension}")
            val count = streamEngine.extract(
                archiveFile = outFile,
                format = format,
                fileName = fileName,
                target = FileExtractionTarget(extractDir),
                selectedPaths = null,
                password = null,
                isCancelled = { false },
                observer = noopObserver,
            )
            assertEquals(1, count)
            assertEquals(sha256(payload), sha256(File(extractDir, "notes.txt").readBytes()))
        }
    }

    @Test
    fun `zip engine rejects malicious zip-slip entry during extraction`() {
        val maliciousZip = File(tempFolder.root, "malicious.zip")
        ZipOutputStream(maliciousZip.outputStream()).use { zos ->
            zos.putNextEntry(ZipEntry("../../outside.txt"))
            zos.write("pwned".toByteArray())
            zos.closeEntry()
        }

        val targetDir = tempFolder.newFolder("safe_extract")
        assertThrows(PathTraversalException::class.java) {
            zipEngine.extract(
                archiveFile = maliciousZip,
                format = ArchiveFormat.ZIP,
                fileName = "malicious.zip",
                target = FileExtractionTarget(targetDir),
                selectedPaths = null,
                password = null,
                isCancelled = { false },
                observer = noopObserver,
            )
        }
    }

    @Test
    fun `preview cache manager purges stale files on init, deletes slots, and enforces budget`() {
        val cacheDir = tempFolder.newFolder("preview_cache_root")
        val staleDir = File(cacheDir, "old_session").apply { mkdirs() }
        val staleFile = File(staleDir, "stale.txt").apply { writeText("old") }
        assertTrue(staleFile.exists())

        val manager = PreviewCacheManager(
            cacheRootDir = cacheDir,
            contentUriResolver = { f -> "content://test/${f.name}" },
            maxCacheBytes = 100L,
        )
        assertFalse(staleFile.exists())

        val slot1 = manager.allocateSlot("first.txt")
        slot1.file.writeBytes(ByteArray(80))
        Thread.sleep(15)
        val slot2 = manager.allocateSlot("second.txt")
        slot2.file.writeBytes(ByteArray(80))

        val slot3 = manager.allocateSlot("third.txt")
        slot3.file.writeBytes(ByteArray(10))
        assertFalse(slot1.file.exists())
        assertTrue(slot3.file.exists())

        manager.deleteSlot(slot3.cacheToken)
        assertFalse(slot3.file.exists())
    }

    @Test
    fun `keystore cipher fallback encrypts and decrypts unicode passwords across instances and rejects tampering`() {
        val fallbackDir = tempFolder.newFolder("keystore_fallback_test")
        val cipherA = KeystoreCipher(fallbackKeyDir = fallbackDir, forceFallbackForTesting = true)
        val original = "Надёжный_Пароль_2026!@#".toCharArray()

        val encrypted = cipherA.encrypt(original)
        assertTrue(encrypted.ivBase64.startsWith("fb:"))

        val cipherB = KeystoreCipher(fallbackKeyDir = fallbackDir, forceFallbackForTesting = true)
        val decrypted = cipherB.decrypt(encrypted.ivBase64, encrypted.ciphertextBase64)
        assertEquals("Надёжный_Пароль_2026!@#", String(decrypted))

        val rawCipherBytes = java.util.Base64.getDecoder().decode(encrypted.ciphertextBase64)
        rawCipherBytes[rawCipherBytes.lastIndex] = (rawCipherBytes.last().toInt() xor 0xFF).toByte()
        val tamperedBase64 = java.util.Base64.getEncoder().encodeToString(rawCipherBytes)
        assertThrows(Exception::class.java) {
            cipherB.decrypt(encrypted.ivBase64, tamperedBase64)
        }
    }

    @Test
    fun `keystore cipher preserves existing corrupted fallback key instead of overwriting it`() {
        val fallbackDir = tempFolder.newFolder("keystore_fallback_corrupted")
        val keyFile = File(fallbackDir, ".transient_pwd.key")
        val corruptedBytes = "short-corrupted-key".toByteArray(Charsets.UTF_8)
        keyFile.writeBytes(corruptedBytes)

        val cipher = KeystoreCipher(fallbackKeyDir = fallbackDir, forceFallbackForTesting = true)
        assertThrows(java.io.IOException::class.java) {
            cipher.encrypt("Secret123!".toCharArray())
        }
        assertEquals(
            "Corrupted fallback key file must not be silently overwritten",
            sha256(corruptedBytes),
            sha256(keyFile.readBytes()),
        )
    }

    @Test
    fun `stream engine detects inner tar ustar header when compound archive lacks tar filename stem`() {
        val rawTar = File(tempFolder.root, "inner_pack.tar")
        val cyrillicContent = "Содержимое файла внутри переименованного tar.gz".toByteArray(Charsets.UTF_8)
        rawTar.outputStream().use { out ->
            streamEngine.create(
                outputStream = out,
                format = ArchiveFormat.TAR,
                sources = listOf(inputSource("папка/файл_данных.txt", cyrillicContent)),
                isCancelled = { false },
                observer = noopObserver,
            )
        }

        val disguisedTgz = File(tempFolder.root, "provider_attachment_991.gz")
        disguisedTgz.outputStream().use { out ->
            streamEngine.create(
                outputStream = out,
                format = ArchiveFormat.GZIP,
                sources = listOf(inputSource("inner_pack.tar", rawTar.readBytes())),
                isCancelled = { false },
                observer = noopObserver,
            )
        }

        val listed = streamEngine.listContents(disguisedTgz, ArchiveFormat.GZIP, disguisedTgz.name, null)
        assertEquals(listOf("папка/файл_данных.txt"), listed.map { it.path })

        val outDir = tempFolder.newFolder("extract_disguised_tgz")
        val extracted = streamEngine.extract(
            archiveFile = disguisedTgz,
            format = ArchiveFormat.GZIP,
            fileName = disguisedTgz.name,
            target = FileExtractionTarget(outDir),
            selectedPaths = null,
            password = null,
            isCancelled = { false },
            observer = noopObserver,
        )
        assertEquals(1, extracted)
        assertEquals(sha256(cyrillicContent), sha256(File(outDir, "папка/файл_данных.txt").readBytes()))
    }

    @Test
    fun `stream engine ignores tar symlinks and extracts directly from InputStream without temp file`() {
        val tarBytesOut = ByteArrayOutputStream()
        TarArchiveOutputStream(tarBytesOut, Charsets.UTF_8.name()).use { tarOut ->
            val symlinkEntry = TarArchiveEntry("evil_link.txt", TarConstants.LF_SYMLINK).apply {
                linkName = "/etc/passwd"
            }
            tarOut.putArchiveEntry(symlinkEntry)
            tarOut.closeArchiveEntry()

            val fifoEntry = TarArchiveEntry("evil_pipe", TarConstants.LF_FIFO)
            tarOut.putArchiveEntry(fifoEntry)
            tarOut.closeArchiveEntry()

            val validPayload = "Safe streamed payload".toByteArray(Charsets.UTF_8)
            val validEntry = TarArchiveEntry("safe/data.txt").apply {
                size = validPayload.size.toLong()
            }
            tarOut.putArchiveEntry(validEntry)
            tarOut.write(validPayload)
            tarOut.closeArchiveEntry()
            tarOut.finish()
        }
        val tarBytes = tarBytesOut.toByteArray()

        val listed = streamEngine.listContentsFromStream(
            openStream = { ByteArrayInputStream(tarBytes) },
            compressedSizeBytes = tarBytes.size.toLong(),
            format = ArchiveFormat.TAR,
            fileName = "bundle.tar",
        )
        assertEquals(listOf("safe/data.txt"), listed.map { it.path })

        val outDir = tempFolder.newFolder("tar_stream_safe_out")
        val extracted = streamEngine.extractFromStream(
            openStream = { ByteArrayInputStream(tarBytes) },
            compressedSizeBytes = tarBytes.size.toLong(),
            format = ArchiveFormat.TAR,
            fileName = "bundle.tar",
            target = FileExtractionTarget(outDir),
            selectedPaths = null,
            isCancelled = { false },
            observer = noopObserver,
        )
        assertEquals(1, extracted)
        assertFalse(File(outDir, "evil_link.txt").exists())
        assertFalse(File(outDir, "evil_pipe").exists())
        assertEquals("Safe streamed payload", File(outDir, "safe/data.txt").readText(Charsets.UTF_8))
    }

    private fun inputSource(path: String, bytes: ByteArray) = ArchiveInputSource(
        archiveRelativePath = path,
        isDirectory = false,
        sizeBytes = bytes.size.toLong(),
        lastModifiedMillis = 1_700_000_000_000L,
        openStream = { ByteArrayInputStream(bytes) },
    )

    private fun dirSource(path: String) = ArchiveInputSource(
        archiveRelativePath = path,
        isDirectory = true,
        sizeBytes = 0L,
        lastModifiedMillis = 1_700_000_000_000L,
        openStream = { ByteArrayInputStream(ByteArray(0)) },
    )

    private fun buildInfoZipUnicodePathExtra(rawHeaderNameBytes: ByteArray, unicodeName: String): ByteArray {
        val utf8Bytes = unicodeName.toByteArray(Charsets.UTF_8)
        val crc = CRC32().apply { update(rawHeaderNameBytes) }.value
        val dataSize = 1 + 4 + utf8Bytes.size
        val buf = ByteBuffer.allocate(4 + dataSize).order(ByteOrder.LITTLE_ENDIAN)
        buf.putShort(0x7075.toShort())
        buf.putShort(dataSize.toShort())
        buf.put(1.toByte())
        buf.putInt(crc.toInt())
        buf.put(utf8Bytes)
        return buf.array()
    }

    private fun encryptSevenZHeader(source7z: File, dest7z: File, password: CharArray) {
        val allBytes = source7z.readBytes()
        val headerBuf = ByteBuffer.wrap(allBytes, 0, 32).order(ByteOrder.LITTLE_ENDIAN)
        val nextHeaderOffset = headerBuf.getLong(12).toInt()
        val nextHeaderSize = headerBuf.getLong(20).toInt()

        val packedStreams = allBytes.copyOfRange(32, 32 + nextHeaderOffset)
        val plainHeader = allBytes.copyOfRange(32 + nextHeaderOffset, 32 + nextHeaderOffset + nextHeaderSize)

        val pwdUtf16Le = String(password).toByteArray(Charsets.UTF_16LE)
        val sha256Digest = MessageDigest.getInstance("SHA-256")
        sha256Digest.update(pwdUtf16Le)
        sha256Digest.update(ByteArray(8))
        val aesKey = sha256Digest.digest()

        val paddedLen = ((plainHeader.size + 15) / 16) * 16
        val paddedHeader = ByteArray(paddedLen)
        plainHeader.copyInto(paddedHeader)
        val cipher = Cipher.getInstance("AES/CBC/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(aesKey, "AES"), IvParameterSpec(ByteArray(16)))
        val encryptedHeader = cipher.doFinal(paddedHeader)

        val plainHeaderCrc = CRC32().apply { update(plainHeader) }.value.toInt()
        val encodedHeaderStream = ByteArrayOutputStream()
        encodedHeaderStream.write(0x17)
        encodedHeaderStream.write(0x06)
        writeSevenZUint64(encodedHeaderStream, packedStreams.size.toLong())
        writeSevenZUint64(encodedHeaderStream, 1L)
        encodedHeaderStream.write(0x09)
        writeSevenZUint64(encodedHeaderStream, encryptedHeader.size.toLong())
        encodedHeaderStream.write(0x00)
        encodedHeaderStream.write(0x07)
        encodedHeaderStream.write(0x0B)
        writeSevenZUint64(encodedHeaderStream, 1L)
        encodedHeaderStream.write(0x00)
        writeSevenZUint64(encodedHeaderStream, 1L)
        encodedHeaderStream.write(0x24)
        encodedHeaderStream.write(byteArrayOf(0x06, 0xF1.toByte(), 0x07, 0x01))
        writeSevenZUint64(encodedHeaderStream, 2L)
        encodedHeaderStream.write(0x00)
        encodedHeaderStream.write(0x00)
        encodedHeaderStream.write(0x0C)
        writeSevenZUint64(encodedHeaderStream, plainHeader.size.toLong())
        encodedHeaderStream.write(0x0A)
        encodedHeaderStream.write(0x01)
        val crcBuf = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(plainHeaderCrc).array()
        encodedHeaderStream.write(crcBuf)
        encodedHeaderStream.write(0x00)
        encodedHeaderStream.write(0x00)
        val encodedHeader = encodedHeaderStream.toByteArray()

        val newNextHeaderOffset = packedStreams.size.toLong() + encryptedHeader.size.toLong()
        val newNextHeaderSize = encodedHeader.size.toLong()
        val newNextHeaderCrc = CRC32().apply { update(encodedHeader) }.value.toInt()

        val startHeader = ByteBuffer.allocate(20).order(ByteOrder.LITTLE_ENDIAN)
            .putLong(newNextHeaderOffset)
            .putLong(newNextHeaderSize)
            .putInt(newNextHeaderCrc)
            .array()
        val startHeaderCrc = CRC32().apply { update(startHeader) }.value.toInt()

        val out = ByteArrayOutputStream()
        out.write(byteArrayOf(0x37, 0x7A, 0xBC.toByte(), 0xAF.toByte(), 0x27, 0x1C, 0x00, 0x04))
        out.write(ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(startHeaderCrc).array())
        out.write(startHeader)
        out.write(packedStreams)
        out.write(encryptedHeader)
        out.write(encodedHeader)
        dest7z.writeBytes(out.toByteArray())
    }

    private fun writeSevenZUint64(out: ByteArrayOutputStream, value: Long) {
        var mask = 0x80
        var firstByte = 0
        var extraBytes = 0
        while (extraBytes < 8) {
            if (value < (1L shl (7 * (extraBytes + 1)))) {
                firstByte = firstByte or ((value ushr (8 * extraBytes)).toInt())
                out.write(firstByte)
                for (i in 0 until extraBytes) {
                    out.write(((value ushr (8 * i)) and 0xFFL).toInt())
                }
                return
            }
            firstByte = firstByte or mask
            mask = mask ushr 1
            extraBytes++
        }
        out.write(0xFF)
        for (i in 0 until 8) {
            out.write(((value ushr (8 * i)) and 0xFFL).toInt())
        }
    }

    private fun sha256(bytes: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
        return digest.joinToString("") { "%02x".format(it) }
    }
}
