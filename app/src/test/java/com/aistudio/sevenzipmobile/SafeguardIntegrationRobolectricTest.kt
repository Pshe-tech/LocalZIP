package com.aistudio.sevenzipmobile

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import androidx.test.core.app.ApplicationProvider
import com.aistudio.sevenzipmobile.data.engine.ArchiveInputSource
import com.aistudio.sevenzipmobile.data.engine.InterruptedOperationException
import com.aistudio.sevenzipmobile.data.engine.LibarchiveEngine
import com.aistudio.sevenzipmobile.data.engine.ProgressObserver
import com.aistudio.sevenzipmobile.data.engine.SevenZipArchiveEngine
import com.aistudio.sevenzipmobile.data.engine.StreamArchiveEngine
import com.aistudio.sevenzipmobile.data.engine.ZipArchiveEngine
import com.aistudio.sevenzipmobile.data.preview.PreviewCacheManager
import com.aistudio.sevenzipmobile.data.repository.ArchiveRepositoryImpl
import com.aistudio.sevenzipmobile.data.saf.SafFileGateway
import com.aistudio.sevenzipmobile.domain.model.ArchiveError
import com.aistudio.sevenzipmobile.domain.model.ArchiveFormat
import com.aistudio.sevenzipmobile.domain.model.ArchivePreviewContent
import com.aistudio.sevenzipmobile.domain.model.ArchiveResult
import com.aistudio.sevenzipmobile.domain.security.ArchiveDomainException
import com.aistudio.sevenzipmobile.domain.model.SafSourceItem
import com.aistudio.sevenzipmobile.domain.model.OperationProgress
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.last
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.junit.runners.model.FrameworkMethod
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.internal.bytecode.InstrumentationConfiguration
import java.io.ByteArrayInputStream
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

class AppClasspathRobolectricRunner(testClass: Class<*>) : RobolectricTestRunner(testClass) {
    override fun createClassLoaderConfig(method: FrameworkMethod): InstrumentationConfiguration =
        InstrumentationConfiguration.Builder(super.createClassLoaderConfig(method))
            .doNotAcquirePackage("org.apache.commons.compress")
            .doNotAcquirePackage("org.apache.commons.io")
            .doNotAcquirePackage("com.github.luben.zstd")
            .doNotAcquirePackage("org.tukaani.xz")
            .build()
}

@RunWith(AppClasspathRobolectricRunner::class)
@Config(sdk = [34, 36])
class SafeguardIntegrationRobolectricTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var context: Context
    private lateinit var gateway: SafFileGateway

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        gateway = SafFileGateway(context)
        TestSafContentProvider.backingFiles.clear()
        Robolectric.buildContentProvider(TestSafContentProvider::class.java)
            .create(TestSafContentProvider.AUTHORITY)
    }

    @Test
    fun `copyTempFileToUri completes atomically after truncation when allowCancelAfterTruncate is false`() {
        val targetBacking = File(tempFolder.root, "existing_user_archive.zip").apply {
            writeBytes("old-archive-data".toByteArray())
        }
        TestSafContentProvider.backingFiles["/existing.zip"] = targetBacking
        val safUri = "content://${TestSafContentProvider.AUTHORITY}/existing.zip"

        val verifiedPayload = ByteArray(256 * 1024) { idx -> ((idx * 31 + 7) and 0xFF).toByte() }
        val stagedSource = File(tempFolder.root, "staged_verified.zip").apply {
            writeBytes(verifiedPayload)
        }

        // Simulate cancellation occurring AFTER the pre-commit check (during post-truncate write).
        var checks = 0
        val cancelAfterPreCheck = {
            checks++
            checks > 1
        }

        gateway.copyTempFileToUri(
            tempFile = stagedSource,
            destinationUriString = safUri,
            isCancelled = cancelAfterPreCheck,
            allowCancelAfterTruncate = false,
        )

        assertArrayEquals(verifiedPayload, targetBacking.readBytes())
    }

    @Test
    fun `copyTempFileToUri aborts mid-stream when allowCancelAfterTruncate is true for new archive creation`() {
        val newBacking = File(tempFolder.root, "new_created_archive.zip").apply { writeText("prior document") }
        TestSafContentProvider.backingFiles["/new.zip"] = newBacking
        val safUri = "content://${TestSafContentProvider.AUTHORITY}/new.zip"

        val largePayload = ByteArray(256 * 1024) { 0x5A }
        val stagedSource = File(tempFolder.root, "staged_create.zip").apply {
            writeBytes(largePayload)
        }

        var checks = 0
        val cancelMidStream = {
            checks++
            checks > 2
        }

        assertThrows(InterruptedOperationException::class.java) {
            gateway.copyTempFileToUri(
                tempFile = stagedSource,
                destinationUriString = safUri,
                isCancelled = cancelMidStream,
                allowCancelAfterTruncate = true,
            )
        }
        assertEquals("prior document", newBacking.readText())
    }

    @Test
    fun `concurrent adds to one SAF archive retain every entry`() = runBlocking {
        val repository = ArchiveRepositoryImpl(context, gateway, ZipArchiveEngine(), SevenZipArchiveEngine(),
            StreamArchiveEngine(), LibarchiveEngine(), PreviewCacheManager(context))
        val archive = tempFolder.newFile("shared.zip")
        val uri = "content://${TestSafContentProvider.AUTHORITY}/shared.zip"
        TestSafContentProvider.backingFiles["/shared.zip"] = archive
        java.util.zip.ZipOutputStream(archive.outputStream()).use {
            it.putNextEntry(java.util.zip.ZipEntry("initial.txt"))
            it.closeEntry()
        }
        val sources = (1..4).map { number ->
            val file = tempFolder.newFile("item-$number.txt").apply { writeText("item $number") }
            TestSafContentProvider.backingFiles["/${file.name}"] = file
            SafSourceItem("content://${TestSafContentProvider.AUTHORITY}/${file.name}", file.name, false, file.length())
        }
        sources.map { source ->
            async(Dispatchers.IO) { repository.addEntries(uri, "shared.zip", listOf(source), null).last() }
        }.awaitAll().forEach { assertTrue(it.toString(), it is OperationProgress.Succeeded) }
        java.util.zip.ZipFile(archive).use {
            assertEquals(sources.map { source -> source.displayName }.toSet() + "initial.txt",
                it.entries().toList().map { entry -> entry.name }.toSet())
        }
    }

    @Test
    fun `cleanupStaleWorkFiles deletes crashed stale temp files while keeping active recent files`() {
        val workDir = File(context.cacheDir, "archive_work").apply { mkdirs() }
        val staleFile = File(workDir, "in_stale.zip").apply {
            writeText("stale-orphan")
            setLastModified(System.currentTimeMillis() - 8L * 60L * 60L * 1000L)
        }
        val activeFile = File(workDir, "in_active.zip").apply {
            writeText("active-operation")
            setLastModified(System.currentTimeMillis())
        }

        gateway.cleanupStaleWorkFiles(maxAgeMs = 6L * 60L * 60L * 1000L)

        assertFalse("Expected stale work file to be removed", staleFile.exists())
        assertTrue("Expected active work file to be preserved", activeFile.exists())
        activeFile.delete()
    }

    @Test
    fun `SafFileGateway blocks confused-deputy file URI access across all private directories and operations`() {
        val privateTargets = listOf(
            File(context.noBackupFilesDir, "keystore_fallback/.transient_pwd.key"),
            File(context.noBackupFilesDir, "work_payloads/job.json"),
            File(context.filesDir, "recent_archives.json"),
            File(context.cacheDir, "preview_cache/secret.txt"),
            File(context.dataDir, "databases/androidx.work.workdb"),
        )

        for (target in privateTargets) {
            target.parentFile?.mkdirs()
            target.writeText("sensitive")
            val fileUri = Uri.fromFile(target).toString()

            val readEx = assertThrows(ArchiveDomainException::class.java) {
                gateway.openInputStream(fileUri).close()
            }
            assertTrue(readEx.error is ArchiveError.AccessDenied)

            val writeEx = assertThrows(ArchiveDomainException::class.java) {
                gateway.openOutputStream(fileUri).close()
            }
            assertTrue(writeEx.error is ArchiveError.AccessDenied)

            val delEx = assertThrows(ArchiveDomainException::class.java) {
                gateway.deleteSafDocument(fileUri)
            }
            assertTrue(delEx.error is ArchiveError.AccessDenied)
            assertTrue("Private file must remain untouched", target.exists())
        }

        val privateDirUri = Uri.fromFile(context.noBackupFilesDir).toString()
        val extractEx = assertThrows(ArchiveDomainException::class.java) {
            gateway.createExtractionTarget(privateDirUri)
        }
        assertTrue(extractEx.error is ArchiveError.AccessDenied)
    }

    @Test
    fun `ArchiveRepositoryImpl streams TAR_ZST directly from SAF without copying archive to work temp and bounds preview`() = runTest {
        val streamEngine = StreamArchiveEngine()
        val zipEngine = ZipArchiveEngine()
        val previewDir = tempFolder.newFolder("preview_cache")
        val previewCache = PreviewCacheManager(
            cacheRootDir = previewDir,
            contentUriResolver = { f -> Uri.fromFile(f).toString() },
        )
        val repository = ArchiveRepositoryImpl(
            context = context,
            safGateway = gateway,
            zipEngine = zipEngine,
            sevenZipEngine = SevenZipArchiveEngine(),
            streamEngine = streamEngine,
            libarchiveEngine = LibarchiveEngine(),
            previewCacheManager = previewCache,
        )

        val tarFile = File(tempFolder.root, "inner.tar")
        val largeLogText = "Line-0123456789ABCDEF\n".repeat(4000) // ~88 KB
        tarFile.outputStream().use { out ->
            streamEngine.create(
                outputStream = out,
                format = ArchiveFormat.TAR,
                sources = listOf(
                    ArchiveInputSource(
                        archiveRelativePath = "logs/app.log",
                        isDirectory = false,
                        sizeBytes = largeLogText.toByteArray().size.toLong(),
                        lastModifiedMillis = 1_700_000_000_000L,
                        openStream = { ByteArrayInputStream(largeLogText.toByteArray()) },
                    ),
                ),
                isCancelled = { false },
                observer = ProgressObserver { _, _, _, _, _ -> },
            )
        }
        val tarZstFile = File(tempFolder.root, "bundle.tar.zst")
        tarZstFile.outputStream().use { out ->
            streamEngine.create(
                outputStream = out,
                format = ArchiveFormat.ZSTD,
                sources = listOf(
                    ArchiveInputSource(
                        archiveRelativePath = "inner.tar",
                        isDirectory = false,
                        sizeBytes = tarFile.length(),
                        lastModifiedMillis = 1_700_000_000_000L,
                        openStream = { tarFile.inputStream() },
                    ),
                ),
                isCancelled = { false },
                observer = ProgressObserver { _, _, _, _, _ -> },
            )
        }

        TestSafContentProvider.backingFiles["/bundle.tar.zst"] = tarZstFile
        val safUri = "content://${TestSafContentProvider.AUTHORITY}/bundle.tar.zst"
        val workDir = File(context.cacheDir, "archive_work").apply { deleteRecursively() }

        val listed = repository.listContents(safUri, password = null)
        assertTrue(listed is ArchiveResult.Success)
        assertEquals(listOf("logs/app.log"), listed.getOrNull()?.map { it.path })
        assertTrue(
            "Streaming listContents must not stage temp files in archive_work",
            workDir.listFiles().orEmpty().isEmpty(),
        )

        val previewResult = repository.prepareEntryPreview(
            archiveUri = safUri,
            archiveName = "bundle.tar.zst",
            entryPath = "logs/app.log",
            password = null,
            maxTextBytes = 4096L,
        )
        assertTrue(previewResult is ArchiveResult.Success)
        val preview = previewResult.getOrNull() as ArchivePreviewContent.Text
        assertTrue(preview.isTruncated)
        assertEquals(4096L, preview.displayedBytes)
        assertTrue(preview.text.startsWith("Line-0123456789ABCDEF"))

        repository.releasePreviewCache(preview.cacheToken)
        assertTrue("Released preview slot directory should be deleted", previewDir.listFiles().orEmpty().isEmpty())
    }

    class TestSafContentProvider : ContentProvider() {
        override fun onCreate(): Boolean = true

        override fun query(
            uri: Uri,
            projection: Array<out String>?,
            selection: String?,
            selectionArgs: Array<out String>?,
            sortOrder: String?,
        ): Cursor? {
            val file = backingFiles[uri.path] ?: return null
            val cols = arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)
            return MatrixCursor(cols, 1).apply {
                addRow(arrayOf<Any>(file.name, file.length()))
            }
        }

        override fun getType(uri: Uri): String? = "application/octet-stream"

        override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
            val file = backingFiles[uri.path]
                ?: throw java.io.FileNotFoundException("No backing file for $uri")
            file.parentFile?.mkdirs()
            if (!file.exists() && mode.contains("w")) {
                file.createNewFile()
            }
            val pfdMode = when {
                mode.contains("rw") && mode.contains("t") ->
                    ParcelFileDescriptor.MODE_READ_WRITE or
                        ParcelFileDescriptor.MODE_CREATE or
                        ParcelFileDescriptor.MODE_TRUNCATE
                mode.contains("rw") ->
                    ParcelFileDescriptor.MODE_READ_WRITE or ParcelFileDescriptor.MODE_CREATE
                mode.contains("w") ->
                    ParcelFileDescriptor.MODE_WRITE_ONLY or
                        ParcelFileDescriptor.MODE_CREATE or
                        ParcelFileDescriptor.MODE_TRUNCATE
                else -> ParcelFileDescriptor.MODE_READ_ONLY
            }
            return ParcelFileDescriptor.open(file, pfdMode)
        }

        override fun insert(uri: Uri, values: ContentValues?): Uri? = null
        override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int {
            val file = backingFiles[uri.path] ?: return 0
            return if (file.delete()) 1 else 0
        }
        override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = 0

        companion object {
            const val AUTHORITY = "com.aistudio.sevenzipmobile.test.saf"
            val backingFiles = HashMap<String, File>()
            val initialized = AtomicBoolean(false)
        }
    }
}
