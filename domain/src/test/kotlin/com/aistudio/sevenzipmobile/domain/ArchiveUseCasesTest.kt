package com.aistudio.sevenzipmobile.domain

import app.cash.turbine.test
import com.aistudio.sevenzipmobile.domain.model.ArchiveEntry
import com.aistudio.sevenzipmobile.domain.model.ArchiveError
import com.aistudio.sevenzipmobile.domain.model.ArchiveFormat
import com.aistudio.sevenzipmobile.domain.model.ArchiveMetadata
import com.aistudio.sevenzipmobile.domain.model.ArchivePreviewContent
import com.aistudio.sevenzipmobile.domain.model.ArchiveResult
import com.aistudio.sevenzipmobile.domain.model.BulkDeleteResult
import com.aistudio.sevenzipmobile.domain.model.OperationProgress
import com.aistudio.sevenzipmobile.domain.model.OperationType
import com.aistudio.sevenzipmobile.domain.model.SafSourceItem
import com.aistudio.sevenzipmobile.domain.preview.PreviewContentClassifier
import com.aistudio.sevenzipmobile.domain.repository.ArchiveRepository
import com.aistudio.sevenzipmobile.domain.security.ArchiveExceptionHandler
import com.aistudio.sevenzipmobile.domain.security.ArchiveExtractionGuard
import com.aistudio.sevenzipmobile.domain.security.ArchiveQuotaExceededException
import com.aistudio.sevenzipmobile.domain.security.PathTraversalException
import com.aistudio.sevenzipmobile.domain.security.ZipSlipGuard
import com.aistudio.sevenzipmobile.domain.usecase.CreateArchiveUseCase
import com.aistudio.sevenzipmobile.domain.usecase.ExtractArchiveUseCase
import com.aistudio.sevenzipmobile.domain.usecase.ListArchiveContentsUseCase
import com.aistudio.sevenzipmobile.domain.usecase.ModifyArchiveUseCase
import com.aistudio.sevenzipmobile.domain.usecase.PreviewArchiveEntryUseCase
import com.aistudio.sevenzipmobile.domain.usecase.RecentArchivesUseCase
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.EOFException
import java.io.File
import java.io.IOException
import java.nio.file.AccessDeniedException

class ArchiveUseCasesTest {

    @Test
    fun `CreateArchiveUseCase rejects read-only ISO and CAB formats`() = runTest {
        val repo = FakeArchiveRepository()
        val useCase = CreateArchiveUseCase(repo)
        val src = listOf(SafSourceItem("content://test/a.txt", "a.txt", false, 12L))

        useCase(src, "content://out/disk.iso", "disk.iso", ArchiveFormat.ISO).test {
            val item = awaitItem()
            assertTrue(item is OperationProgress.Failed)
            assertTrue((item as OperationProgress.Failed).error is ArchiveError.UnsupportedOperation)
            awaitComplete()
        }

        useCase(src, "content://out/pack.cab", "pack.cab", ArchiveFormat.CAB).test {
            val item = awaitItem()
            assertTrue(item is OperationProgress.Failed)
            awaitComplete()
        }
    }

    @Test
    fun `CreateArchiveUseCase strips password for non-encrypted formats and emits progress`() = runTest {
        val repo = FakeArchiveRepository()
        val useCase = CreateArchiveUseCase(repo)
        val src = listOf(SafSourceItem("content://test/a.txt", "a.txt", false, 100L))

        useCase(
            sources = src,
            destinationUri = "content://out/test.tar",
            destinationName = "test.tar",
            format = ArchiveFormat.TAR,
            password = "secret".toCharArray(),
        ).test {
            val running = awaitItem()
            assertTrue(running is OperationProgress.Running)
            val done = awaitItem()
            assertTrue(done is OperationProgress.Succeeded)
            assertNull(repo.lastCreatePassword)
            awaitComplete()
        }
    }

    @Test
    fun `CreateArchiveUseCase forwards password for ZIP and 7Z`() = runTest {
        val repo = FakeArchiveRepository()
        val useCase = CreateArchiveUseCase(repo)
        val src = listOf(SafSourceItem("content://test/a.txt", "a.txt", false, 100L))

        useCase(
            sources = src,
            destinationUri = "content://out/secret.7z",
            destinationName = "secret.7z",
            format = ArchiveFormat.SEVEN_Z,
            password = "pass123".toCharArray(),
        ).test {
            awaitItem()
            awaitItem()
            awaitComplete()
        }
        assertEquals("pass123", repo.lastCreatePassword?.concatToString())
    }

    @Test
    fun `ExtractArchiveUseCase emits Running and Succeeded`() = runTest {
        val repo = FakeArchiveRepository()
        val useCase = ExtractArchiveUseCase(repo)

        useCase("content://in/a.zip", "a.zip", "content://tree/out", null, null).test {
            val p1 = awaitItem() as OperationProgress.Running
            assertEquals(OperationType.EXTRACT, p1.operationType)
            val p2 = awaitItem() as OperationProgress.Succeeded
            assertEquals("a.zip", p2.outputName)
            awaitComplete()
        }
    }

    @Test
    fun `ListArchiveContentsUseCase returns entries and detects password error`() = runTest {
        val repo = FakeArchiveRepository().apply {
            requirePasswordForList = true
        }
        val useCase = ListArchiveContentsUseCase(repo)

        val noPass = useCase("content://in/secret.zip", null)
        assertTrue(noPass is ArchiveResult.Error)
        assertEquals(ArchiveError.PasswordRequired, noPass.errorOrNull())

        val wrongPass = useCase("content://in/secret.zip", "wrong".toCharArray())
        assertTrue(wrongPass is ArchiveResult.Error)
        assertEquals(ArchiveError.InvalidPassword, wrongPass.errorOrNull())

        val rightPass = useCase("content://in/secret.zip", "correct".toCharArray())
        assertTrue(rightPass.isSuccess)
        assertEquals(2, rightPass.getOrNull()?.size)
    }

    @Test
    fun `ModifyArchiveUseCase allows zip, 7z, tar and blocks gz`() = runTest {
        val repo = FakeArchiveRepository()
        val useCase = ModifyArchiveUseCase(repo)
        val src = listOf(SafSourceItem("content://test/b.txt", "b.txt", false, 50L))

        useCase.addEntries("content://a.gz", "a.gz", ArchiveFormat.GZIP, src).test {
            val failed = awaitItem() as OperationProgress.Failed
            assertTrue(failed.error is ArchiveError.UnsupportedOperation)
            awaitComplete()
        }

        useCase.deleteEntries("content://a.zip", "a.zip", ArchiveFormat.ZIP, setOf("old.txt")).test {
            val done = awaitItem() as OperationProgress.Succeeded
            assertEquals(1, done.processedEntries)
            awaitComplete()
        }
    }

    @Test
    fun `ZipSlipGuard blocks path traversal variants and allows valid paths`() {
        assertEquals("docs/readme.txt", ZipSlipGuard.sanitizeEntryPath("/docs\\readme.txt"))
        assertEquals("a/b/c.bin", ZipSlipGuard.sanitizeEntryPath("./a/./b/c.bin"))

        val maliciousPaths = listOf(
            "../evil.sh",
            "docs/../../etc/passwd",
            "..",
            "C:\\Windows\\System32\\cmd.exe",
            "//server/share/file",
            "bad\u0000name.txt",
            "",
        )
        for (bad in maliciousPaths) {
            assertThrows("Expected PathTraversalException for: $bad", PathTraversalException::class.java) {
                ZipSlipGuard.sanitizeEntryPath(bad)
            }
        }

        val base = File(System.getProperty("java.io.tmpdir"), "zipslip_test_dir")
        val safeTarget = ZipSlipGuard.resolveWithinTarget(base, "sub/file.txt")
        assertTrue(safeTarget.canonicalPath.startsWith(base.canonicalFile.path))
    }

    @Test
    fun `ArchiveExceptionHandler maps domain, SAF, and disk errors accurately`() {
        val corrupt = ArchiveExceptionHandler.handle(EOFException("Unexpected end of ZLIB input stream"))
        assertTrue(corrupt is ArchiveError.CorruptedArchive)
        assertTrue(corrupt.technicalDetail?.contains("EOFException") == true)

        val security = ArchiveExceptionHandler.handle(SecurityException("Permission Denial: reading provider"))
        assertTrue(security is ArchiveError.AccessDenied)
        assertTrue(security.technicalDetail?.contains("Permission Denial") == true)

        val accessDenied = ArchiveExceptionHandler.handle(AccessDeniedException("/storage/doc.zip"))
        assertTrue(accessDenied is ArchiveError.AccessDenied)

        val noSpace = ArchiveExceptionHandler.handle(IOException("write failed: ENOSPC (No space left on device)"))
        assertTrue(noSpace is ArchiveError.InsufficientSpace)
        assertTrue(noSpace.technicalDetail?.contains("ENOSPC") == true)

        val zipSlip = ArchiveExceptionHandler.handle(PathTraversalException("../etc/passwd"))
        assertTrue(zipSlip is ArchiveError.PathTraversalDetected)
        assertEquals("../etc/passwd", (zipSlip as ArchiveError.PathTraversalDetected).offendingPath)

        assertEquals(ArchiveError.InvalidPassword, ArchiveExceptionHandler.handle(IOException("Wrong password")))
        assertEquals(ArchiveError.PasswordRequired, ArchiveExceptionHandler.handle(IllegalStateException("Password required")))

        val unsupported = ArchiveExceptionHandler.handle(UnsupportedOperationException("Cannot write ISO"))
        assertTrue(unsupported is ArchiveError.UnsupportedOperation)

        val safWriteIo = ArchiveExceptionHandler.handle(IOException("Failed to create SAF file: docs/a.txt"))
        assertTrue(safWriteIo is ArchiveError.IoFailure)

        val readOnlyFs = ArchiveExceptionHandler.handle(IOException("open failed: EROFS (Read-only file system)"))
        assertTrue(readOnlyFs is ArchiveError.AccessDenied)

        val missingJni = ArchiveExceptionHandler.handle(UnsatisfiedLinkError("dlopen failed: library not found"))
        assertTrue(missingJni is ArchiveError.UnsupportedOperation)

        val oomError = ArchiveExceptionHandler.handle(OutOfMemoryError("LZMA2 dictionary allocation failed"))
        assertTrue(oomError is ArchiveError.UnsupportedOperation)

        assertThrows(CancellationException::class.java) {
            ArchiveExceptionHandler.handle(CancellationException("cancelled"))
        }
    }

    @Test
    fun `ArchiveFormat detects magic headers and compound MIME extensions across OEMs`() {
        assertEquals(ArchiveFormat.ZIP, ArchiveFormat.detectByHeader(byteArrayOf(0x50, 0x4B, 0x03, 0x04, 0x14, 0x00)))
        assertEquals(
            ArchiveFormat.SEVEN_Z,
            ArchiveFormat.detectByHeader(byteArrayOf(0x37, 0x7A, 0xBC.toByte(), 0xAF.toByte(), 0x27, 0x1C)),
        )
        assertEquals(ArchiveFormat.GZIP, ArchiveFormat.detectByHeader(byteArrayOf(0x1F, 0x8B.toByte(), 0x08, 0x00)))
        assertEquals(ArchiveFormat.BZIP2, ArchiveFormat.detectByHeader(byteArrayOf(0x42, 0x5A, 0x68, 0x39)))
        assertEquals(
            ArchiveFormat.XZ,
            ArchiveFormat.detectByHeader(byteArrayOf(0xFD.toByte(), 0x37, 0x7A, 0x58, 0x5A, 0x00)),
        )
        assertEquals(ArchiveFormat.LZ4, ArchiveFormat.detectByHeader(byteArrayOf(0x04, 0x22, 0x4D, 0x18)))
        assertEquals(
            ArchiveFormat.ZSTD,
            ArchiveFormat.detectByHeader(byteArrayOf(0x28, 0xB5.toByte(), 0x2F, 0xFD.toByte())),
        )
        assertEquals(ArchiveFormat.CAB, ArchiveFormat.detectByHeader(byteArrayOf(0x4D, 0x53, 0x43, 0x46)))

        val tarHeader = ByteArray(512).also { buf ->
            "ustar".toByteArray(Charsets.US_ASCII).copyInto(buf, destinationOffset = 257)
        }
        assertEquals(ArchiveFormat.TAR, ArchiveFormat.detectByHeader(tarHeader))

        val isoHeader = ByteArray(0x8006).also { buf ->
            "CD001".toByteArray(Charsets.US_ASCII).copyInto(buf, destinationOffset = 0x8001)
        }
        assertEquals(ArchiveFormat.ISO, ArchiveFormat.detectByHeader(isoHeader))

        assertEquals(ArchiveFormat.GZIP, ArchiveFormat.fromMimeType("application/x-tgz"))
        assertEquals("tar.gz", ArchiveFormat.preferredExtensionForMimeType("application/x-tgz", ArchiveFormat.GZIP))
    }

    @Test
    fun `ArchiveResult runCatchingResult, map, and fold behave consistently`() {
        val ok = ArchiveExceptionHandler.runCatchingResult { 21 }.map { it * 2 }
        assertEquals(42, ok.getOrNull())
        assertNull(ok.errorOrNull())

        val failed: ArchiveResult<Int> = ArchiveExceptionHandler.runCatchingResult {
            throw IOException("No space left on device")
        }
        assertTrue(failed.isError)
        val summary = failed.fold(
            onSuccess = { "ok:$it" },
            onError = { err -> "err:${err::class.simpleName}" },
        )
        assertEquals("err:InsufficientSpace", summary)
    }

    @Test
    fun `PreviewContentClassifier classifies text, image, binary, and truncates oversized text`() {
        val tempDir = File(System.getProperty("java.io.tmpdir"), "preview_classifier_test").apply {
            deleteRecursively()
            mkdirs()
        }
        try {
            val textFile = File(tempDir, "notes.kt").apply { writeText("fun main() = println(\"hello\")") }
            assertEquals(PreviewContentClassifier.PreviewKind.TEXT, PreviewContentClassifier.classify("notes.kt", textFile))

            val imgFile = File(tempDir, "photo.webp").apply { writeBytes(byteArrayOf(0x52, 0x49, 0x46, 0x46)) }
            assertEquals(PreviewContentClassifier.PreviewKind.IMAGE, PreviewContentClassifier.classify("photo.webp", imgFile))

            val pdfFile = File(tempDir, "manual.pdf").apply { writeText("%PDF-1.7") }
            assertEquals(PreviewContentClassifier.PreviewKind.EXTERNAL_ONLY, PreviewContentClassifier.classify("manual.pdf", pdfFile))

            val binaryUnknown = File(tempDir, "blob.custom").apply { writeBytes(byteArrayOf(0x41, 0x00, 0x42, 0x43)) }
            assertEquals(PreviewContentClassifier.PreviewKind.EXTERNAL_ONLY, PreviewContentClassifier.classify("blob.custom", binaryUnknown))

            val largeText = File(tempDir, "large.log").apply { writeText("0123456789".repeat(50)) }
            val bounded = PreviewContentClassifier.readBoundedUtf8Text(largeText, maxBytes = 64L)
            assertTrue(bounded.isTruncated)
            assertEquals(64L, bounded.displayedBytes)
            assertEquals(64, bounded.text.length)
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun `PreviewArchiveEntryUseCase rejects folders and path traversal`() = runTest {
        val repo = FakeArchiveRepository()
        val useCase = PreviewArchiveEntryUseCase(repo)

        val dirResult = useCase("content://in/a.zip", "a.zip", "docs", isDirectory = true)
        assertTrue(dirResult is ArchiveResult.Error)
        assertTrue(dirResult.errorOrNull() is ArchiveError.UnsupportedOperation)

        val slipResult = useCase("content://in/a.zip", "a.zip", "../../etc/passwd", isDirectory = false)
        assertTrue(slipResult is ArchiveResult.Error)
        assertTrue(slipResult.errorOrNull() is ArchiveError.PathTraversalDetected)

        val validResult = useCase("content://in/a.zip", "a.zip", "docs/a.txt", isDirectory = false)
        assertTrue(validResult is ArchiveResult.Success)
        assertEquals("docs/a.txt", validResult.getOrNull()?.entryPath)
    }

    @Test
    fun `RecentArchivesUseCase bulkDelete handles list-only removal and backing file errors`() = runTest {
        val repo = FakeArchiveRepository()
        val useCase = RecentArchivesUseCase(repo)

        val empty = useCase.bulkDelete(emptySet(), deleteBackingFiles = false)
        assertTrue(empty is ArchiveResult.Success)
        assertEquals(0, empty.getOrNull()?.removedFromListCount)

        val listOnly = useCase.bulkDelete(setOf("content://1", "content://2"), deleteBackingFiles = false)
        assertTrue(listOnly is ArchiveResult.Success)
        assertEquals(2, listOnly.getOrNull()?.removedFromListCount)
        assertEquals(0, listOnly.getOrNull()?.deletedBackingFilesCount)

        repo.failBackingDelete = true
        val denied = useCase.bulkDelete(setOf("content://3"), deleteBackingFiles = true)
        assertTrue(denied is ArchiveResult.Error)
        assertTrue(denied.errorOrNull() is ArchiveError.AccessDenied)
    }

    @Test
    fun `ArchiveExtractionGuard blocks entry count, single entry, total volume, and expansion ratio bombs`() {
        val entrySession = ArchiveExtractionGuard.ExtractionSession(maxEntries = 3)
        entrySession.onEntryStarted("1.txt")
        entrySession.onEntryStarted("2.txt")
        entrySession.onEntryStarted("3.txt")
        val entryEx = assertThrows(ArchiveQuotaExceededException::class.java) {
            entrySession.onEntryStarted("4.txt")
        }
        assertTrue(ArchiveExceptionHandler.handle(entryEx) is ArchiveError.UnsupportedOperation)

        val sizeSession = ArchiveExtractionGuard.ExtractionSession(maxSingleEntryBytes = 1024L)
        assertThrows(ArchiveQuotaExceededException::class.java) {
            sizeSession.onEntryStarted("declared_bomb.bin", declaredUncompressedSize = 2048L)
        }
        sizeSession.onEntryStarted("undeclared_bomb.bin", declaredUncompressedSize = -1L)
        sizeSession.onBytesExtracted(1024L)
        assertThrows(ArchiveQuotaExceededException::class.java) {
            sizeSession.onBytesExtracted(1L)
        }

        val ratioSession = ArchiveExtractionGuard.ExtractionSession(
            compressedArchiveBytes = 100L,
            maxCompressionRatio = 10L,
            ratioThresholdBytes = 500L,
        )
        ratioSession.onEntryStarted("small_compressible.txt")
        ratioSession.onBytesExtracted(499L)
        assertThrows(ArchiveQuotaExceededException::class.java) {
            ratioSession.onBytesExtracted(600L)
        }
    }

    private class FakeArchiveRepository : ArchiveRepository {
        var lastCreatePassword: CharArray? = null
        var requirePasswordForList = false
        var failBackingDelete = false
        private val recent = MutableStateFlow<List<ArchiveMetadata>>(emptyList())

        override suspend fun listContents(archiveUri: String, password: CharArray?): ArchiveResult<List<ArchiveEntry>> {
            if (requirePasswordForList) {
                if (password == null) return ArchiveResult.Error(ArchiveError.PasswordRequired)
                if (password.concatToString() != "correct") return ArchiveResult.Error(ArchiveError.InvalidPassword)
            }
            return ArchiveResult.Success(
                listOf(
                    ArchiveEntry("docs/a.txt", "a.txt", false, 100L, 60L, 1000L, requirePasswordForList),
                    ArchiveEntry("docs/b.txt", "b.txt", false, 200L, 120L, 2000L, requirePasswordForList),
                ),
            )
        }

        override suspend fun prepareEntryPreview(
            archiveUri: String,
            archiveName: String,
            entryPath: String,
            password: CharArray?,
            maxTextBytes: Long,
        ): ArchiveResult<ArchivePreviewContent> = ArchiveResult.Success(
            ArchivePreviewContent.Text(
                entryPath = entryPath,
                fileName = entryPath.substringAfterLast('/'),
                mimeType = "text/plain",
                totalBytes = 12L,
                contentUriString = "content://preview/$entryPath",
                cacheToken = "token-1",
                text = "hello world!",
                isTruncated = false,
                displayedBytes = 12L,
            ),
        )

        override suspend fun releasePreviewCache(cacheToken: String?) {}

        override fun createArchive(
            sources: List<SafSourceItem>,
            destinationUri: String,
            destinationName: String,
            format: ArchiveFormat,
            password: CharArray?,
        ): Flow<OperationProgress> = flow {
            lastCreatePassword = password
            emit(OperationProgress.Running(OperationType.CREATE, 50L, 100L, "a.txt", 0, 1))
            emit(OperationProgress.Succeeded(OperationType.CREATE, destinationName, sources.size))
        }

        override fun extractArchive(
            archiveUri: String,
            archiveName: String,
            destinationTreeUri: String,
            selectedPaths: Set<String>?,
            password: CharArray?,
        ): Flow<OperationProgress> = flow {
            emit(OperationProgress.Running(OperationType.EXTRACT, 50L, 100L, "a.txt", 0, 1))
            emit(OperationProgress.Succeeded(OperationType.EXTRACT, archiveName, 1))
        }

        override fun addEntries(
            archiveUri: String,
            archiveName: String,
            sources: List<SafSourceItem>,
            password: CharArray?,
        ): Flow<OperationProgress> = flow {
            emit(OperationProgress.Succeeded(OperationType.ADD_ENTRIES, archiveName, sources.size))
        }

        override fun deleteEntries(
            archiveUri: String,
            archiveName: String,
            entryPaths: Set<String>,
            password: CharArray?,
        ): Flow<OperationProgress> = flow {
            emit(OperationProgress.Succeeded(OperationType.DELETE_ENTRIES, archiveName, entryPaths.size))
        }

        override fun observeRecentArchives(): Flow<List<ArchiveMetadata>> = recent
        override suspend fun addRecentArchive(metadata: ArchiveMetadata) {}
        override suspend fun removeRecentArchive(uriString: String) {}
        override suspend fun bulkRemoveRecentArchives(
            uriStrings: Set<String>,
            deleteBackingFiles: Boolean,
        ): ArchiveResult<BulkDeleteResult> = if (deleteBackingFiles && failBackingDelete) {
            ArchiveResult.Error(ArchiveError.AccessDenied("SAF denied"))
        } else {
            ArchiveResult.Success(
                BulkDeleteResult(
                    removedFromListCount = uriStrings.size,
                    deletedBackingFilesCount = if (deleteBackingFiles) uriStrings.size else 0,
                ),
            )
        }
        override suspend fun inspectArchiveMetadata(uriString: String): ArchiveResult<ArchiveMetadata> =
            ArchiveResult.Error(ArchiveError.UnsupportedFormat("test"))

        override suspend fun resolveSafSources(uris: List<String>, isTree: Boolean): ArchiveResult<List<SafSourceItem>> =
            ArchiveResult.Success(emptyList())
    }
}
