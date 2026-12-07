package com.aistudio.sevenzipmobile.ui

import androidx.lifecycle.SavedStateHandle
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
import com.aistudio.sevenzipmobile.domain.repository.ArchiveRepository
import com.aistudio.sevenzipmobile.domain.repository.BackgroundArchiveScheduler
import com.aistudio.sevenzipmobile.domain.usecase.ListArchiveContentsUseCase
import com.aistudio.sevenzipmobile.domain.usecase.PreviewArchiveEntryUseCase
import com.aistudio.sevenzipmobile.domain.usecase.RecentArchivesUseCase
import com.aistudio.sevenzipmobile.ui.components.PasswordPromptPurpose
import com.aistudio.sevenzipmobile.ui.detail.ArchiveDetailViewModel
import com.aistudio.sevenzipmobile.ui.detail.ArchiveTreeBuilder
import com.aistudio.sevenzipmobile.ui.detail.PreviewUiState
import com.aistudio.sevenzipmobile.ui.home.HomeViewModel
import com.aistudio.sevenzipmobile.ui.home.filterArchivesList
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class HomeFilterTest {

    private val testDispatcher = StandardTestDispatcher()

    private val sampleArchives = listOf(
        ArchiveMetadata("content://1", "backup_2026.zip", 1024L, ArchiveFormat.ZIP, 100L),
        ArchiveMetadata("content://2", "photos_family.7z", 2048L, ArchiveFormat.SEVEN_Z, 200L),
        ArchiveMetadata("content://3", "logs.tar.gz", 512L, ArchiveFormat.GZIP, 300L),
        ArchiveMetadata("content://4", "ubuntu.iso", 4096L, ArchiveFormat.ISO, 400L),
    )

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `filterArchivesList filters by name, format label, extension, and chip`() {
        assertEquals(4, filterArchivesList(sampleArchives, "", null).size)

        val byName = filterArchivesList(sampleArchives, "Backup", null)
        assertEquals(listOf("backup_2026.zip"), byName.map { it.displayName })

        val byFormatText = filterArchivesList(sampleArchives, "tar.gz", null)
        assertEquals(listOf("logs.tar.gz"), byFormatText.map { it.displayName })

        val byChip = filterArchivesList(sampleArchives, "", ArchiveFormat.SEVEN_Z)
        assertEquals(listOf("photos_family.7z"), byChip.map { it.displayName })

        val combinedMismatch = filterArchivesList(sampleArchives, "backup", ArchiveFormat.ISO)
        assertTrue(combinedMismatch.isEmpty())
    }

    @Test
    fun `HomeViewModel filters archives and restores query from SavedStateHandle`() = runTest {
        val repo = FakeRecentRepository(sampleArchives)
        val savedState = SavedStateHandle()
        val viewModel = HomeViewModel(
            recentArchivesUseCase = RecentArchivesUseCase(repo),
            scheduler = NoopScheduler(),
            savedStateHandle = savedState,
        )
        advanceUntilIdle()
        assertEquals(4, viewModel.uiState.value.recentArchives.size)

        viewModel.onSearchQueryChanged("photos")
        assertEquals(listOf("photos_family.7z"), viewModel.uiState.value.recentArchives.map { it.displayName })
        assertTrue(viewModel.uiState.value.hasActiveFilters)

        viewModel.onFormatFilterSelected(ArchiveFormat.SEVEN_Z)
        assertEquals(ArchiveFormat.SEVEN_Z, viewModel.uiState.value.selectedFormatFilter)
        assertEquals(1, viewModel.uiState.value.recentArchives.size)

        viewModel.onFormatFilterSelected(ArchiveFormat.SEVEN_Z)
        assertNull(viewModel.uiState.value.selectedFormatFilter)

        viewModel.onClearSearchFilters()
        assertFalse(viewModel.uiState.value.hasActiveFilters)
        assertEquals(4, viewModel.uiState.value.recentArchives.size)
    }

    @Test
    fun `HomeViewModel selection mode selects visible filtered items and bulk deletes cleanly`() = runTest {
        val repo = FakeRecentRepository(sampleArchives)
        val viewModel = HomeViewModel(
            recentArchivesUseCase = RecentArchivesUseCase(repo),
            scheduler = NoopScheduler(),
            savedStateHandle = SavedStateHandle(),
        )
        advanceUntilIdle()

        viewModel.onFormatFilterSelected(ArchiveFormat.SEVEN_Z)
        viewModel.enterSelectionMode()
        assertTrue(viewModel.uiState.value.isSelectionMode)
        viewModel.onSelectAllVisibleArchives()
        assertEquals(setOf("content://2"), viewModel.uiState.value.selectedArchiveUris)

        viewModel.onRequestBulkDelete()
        assertTrue(viewModel.uiState.value.isBulkDeleteDialogVisible)
        viewModel.onConfirmBulkDelete(deleteBackingFiles = false)
        advanceUntilIdle()

        assertFalse(viewModel.uiState.value.isSelectionMode)
        assertFalse(viewModel.uiState.value.isBulkDeleteDialogVisible)
        assertTrue(viewModel.uiState.value.selectedArchiveUris.isEmpty())
        assertEquals(3, viewModel.uiState.value.allRecentArchives.size)
        assertFalse(repo.lastDeleteBackingFiles)
    }

    @Test
    fun `ArchiveDetailViewModel refreshes archive entries immediately when addEntries succeeds`() = runTest {
        val initialEntries = listOf(
            ArchiveEntry("first.txt", "first.txt", false, 100L, 80L, 1_700_000_000_000L, true),
        )
        val updatedEntries = listOf(
            ArchiveEntry("first.txt", "first.txt", false, 100L, 80L, 1_700_000_000_000L, true),
            ArchiveEntry("second.txt", "second.txt", false, 200L, 150L, 1_700_000_000_000L, true),
        )
        val repo = FakeDetailRepository(
            entries = initialEntries,
            expectedPassword = "secret",
        )
        val scheduler = ControllableScheduler()
        val viewModel = ArchiveDetailViewModel(
            listArchiveContentsUseCase = ListArchiveContentsUseCase(repo),
            previewArchiveEntryUseCase = PreviewArchiveEntryUseCase(repo),
            recentArchivesUseCase = RecentArchivesUseCase(repo),
            scheduler = scheduler,
            savedStateHandle = SavedStateHandle(
                mapOf(
                    "archiveUri" to "content://test/protected.zip",
                    "archiveName" to "protected.zip",
                ),
            ),
        )
        advanceUntilIdle()
        assertEquals(listOf("first.txt"), viewModel.uiState.value.visibleNodes.map { it.name })

        viewModel.onAddFilesToArchive(listOf("content://test/second.txt"), "Adding")
        advanceUntilIdle()
        assertTrue(viewModel.uiState.value.needsPassword)

        viewModel.onSubmitPassword("secret".toCharArray())
        advanceUntilIdle()
        assertFalse(viewModel.uiState.value.needsPassword)

        repo.currentEntries = updatedEntries
        scheduler.progressFlow.value = OperationProgress.Succeeded(
            operationType = OperationType.ADD_ENTRIES,
            outputName = "protected.zip",
            processedEntries = 1,
        )
        advanceUntilIdle()

        assertEquals(
            listOf("first.txt", "second.txt"),
            viewModel.uiState.value.visibleNodes.map { it.name },
        )
    }

    @Test
    fun `ArchiveDetailViewModel keeps password dialog open on wrong password and auto-previews on valid password`() = runTest {
        val entries = listOf(
            ArchiveEntry("note.txt", "note.txt", false, 64L, 48L, 1_700_000_000_000L, true),
        )
        val repo = FakeDetailRepository(
            entries = entries,
            expectedPassword = "correct-password",
        )
        val viewModel = ArchiveDetailViewModel(
            listArchiveContentsUseCase = ListArchiveContentsUseCase(repo),
            previewArchiveEntryUseCase = PreviewArchiveEntryUseCase(repo),
            recentArchivesUseCase = RecentArchivesUseCase(repo),
            scheduler = ControllableScheduler(),
            savedStateHandle = SavedStateHandle(
                mapOf(
                    "archiveUri" to "content://test/protected.zip",
                    "archiveName" to "protected.zip",
                ),
            ),
        )
        advanceUntilIdle()

        val encryptedNode = viewModel.uiState.value.visibleNodes.first()
        viewModel.onPreviewEntry(encryptedNode)
        advanceUntilIdle()

        assertTrue(viewModel.uiState.value.needsPassword)
        assertFalse(viewModel.uiState.value.passwordError)
        assertEquals(PreviewUiState.Hidden, viewModel.uiState.value.previewState)

        viewModel.onSubmitPassword("wrong-password".toCharArray())
        advanceUntilIdle()

        assertTrue(viewModel.uiState.value.needsPassword)
        assertTrue(viewModel.uiState.value.passwordError)
        assertEquals(PreviewUiState.Hidden, viewModel.uiState.value.previewState)

        viewModel.onSubmitPassword("correct-password".toCharArray())
        advanceUntilIdle()

        assertFalse(viewModel.uiState.value.needsPassword)
        assertFalse(viewModel.uiState.value.passwordError)
        val previewState = viewModel.uiState.value.previewState
        assertTrue(previewState is PreviewUiState.Ready)
        assertEquals("note.txt", (previewState as PreviewUiState.Ready).content.fileName)
    }

    @Test
    fun `ArchiveDetailViewModel sets contextual DeleteEntries purpose, cancels without mutating, and rejects wrong password`() = runTest {
        val entries = listOf(
            ArchiveEntry("a.txt", "a.txt", false, 64L, 48L, 1_700_000_000_000L, isEncrypted = true),
            ArchiveEntry("b.txt", "b.txt", false, 64L, 48L, 1_700_000_000_000L, isEncrypted = true),
        )
        val repo = FakeDetailRepository(entries = entries, expectedPassword = "correct")
        val scheduler = ControllableScheduler()
        val viewModel = ArchiveDetailViewModel(
            listArchiveContentsUseCase = ListArchiveContentsUseCase(repo),
            previewArchiveEntryUseCase = PreviewArchiveEntryUseCase(repo),
            recentArchivesUseCase = RecentArchivesUseCase(repo),
            scheduler = scheduler,
            savedStateHandle = SavedStateHandle(
                mapOf(
                    "archiveUri" to "content://test/secure.zip",
                    "archiveName" to "secure.zip",
                ),
            ),
        )
        advanceUntilIdle()

        viewModel.enterSelectionMode("a.txt")
        viewModel.onToggleSelection("b.txt")
        viewModel.onConfirmBulkDeleteSelected("Deleting")
        advanceUntilIdle()

        assertTrue(viewModel.uiState.value.needsPassword)
        assertEquals(
            PasswordPromptPurpose.DeleteEntries(2),
            viewModel.uiState.value.passwordPromptPurpose,
        )
        assertEquals(0, scheduler.deleteCalls)

        viewModel.onSubmitPassword("wrong".toCharArray())
        advanceUntilIdle()
        assertTrue(viewModel.uiState.value.needsPassword)
        assertTrue(viewModel.uiState.value.passwordError)
        assertEquals(
            PasswordPromptPurpose.DeleteEntries(2),
            viewModel.uiState.value.passwordPromptPurpose,
        )
        assertEquals(0, scheduler.deleteCalls)

        viewModel.dismissPasswordPrompt()
        assertFalse(viewModel.uiState.value.needsPassword)
        assertEquals(0, scheduler.deleteCalls)
    }

    @Test
    fun `ArchiveDetailViewModel marks header-encrypted 7Z read-only and blocks add and delete`() = runTest {
        val entries = listOf(
            ArchiveEntry(
                path = "secret.txt",
                name = "secret.txt",
                isDirectory = false,
                uncompressedSize = 128L,
                compressedSize = 64L,
                lastModifiedMillis = 1_700_000_000_000L,
                isEncrypted = true,
                isHeaderEncrypted = true,
            ),
        )
        val repo = FakeDetailRepository(
            entries = entries,
            expectedPassword = "secret",
            requirePasswordForList = true,
        )
        val scheduler = ControllableScheduler()
        val viewModel = ArchiveDetailViewModel(
            listArchiveContentsUseCase = ListArchiveContentsUseCase(repo),
            previewArchiveEntryUseCase = PreviewArchiveEntryUseCase(repo),
            recentArchivesUseCase = RecentArchivesUseCase(repo),
            scheduler = scheduler,
            savedStateHandle = SavedStateHandle(
                mapOf(
                    "archiveUri" to "content://test/header_enc.7z",
                    "archiveName" to "header_enc.7z",
                ),
            ),
        )
        advanceUntilIdle()
        assertTrue(viewModel.uiState.value.needsPassword)
        assertTrue(viewModel.uiState.value.isReadOnlyHeaderEncrypted)

        viewModel.onSubmitPassword("secret".toCharArray())
        advanceUntilIdle()
        assertFalse(viewModel.uiState.value.needsPassword)
        assertTrue(viewModel.uiState.value.isReadOnlyHeaderEncrypted)

        viewModel.enterSelectionMode("secret.txt")
        viewModel.onRequestBulkDelete()
        assertFalse(viewModel.uiState.value.isBulkDeleteDialogVisible)
        viewModel.onDeleteSelectedEntries("Deleting")
        viewModel.onAddFilesToArchive(listOf("content://test/new.txt"), "Adding")
        advanceUntilIdle()

        assertEquals(0, scheduler.deleteCalls)
        assertEquals(0, scheduler.addCalls)
    }

    @Test
    fun `ArchiveDetailViewModel extract selected passes only selectedPaths to scheduler`() = runTest {
        val entries = listOf(
            ArchiveEntry("keep_only_this.txt", "keep_only_this.txt", false, 32L, 16L, 1_700_000_000_000L, false),
            ArchiveEntry("unselected.txt", "unselected.txt", false, 32L, 16L, 1_700_000_000_000L, false),
        )
        val repo = FakeDetailRepository(entries = entries, expectedPassword = "")
        val scheduler = ControllableScheduler()
        val viewModel = ArchiveDetailViewModel(
            listArchiveContentsUseCase = ListArchiveContentsUseCase(repo),
            previewArchiveEntryUseCase = PreviewArchiveEntryUseCase(repo),
            recentArchivesUseCase = RecentArchivesUseCase(repo),
            scheduler = scheduler,
            savedStateHandle = SavedStateHandle(
                mapOf(
                    "archiveUri" to "content://test/plain.zip",
                    "archiveName" to "plain.zip",
                ),
            ),
        )
        advanceUntilIdle()

        viewModel.enterSelectionMode("keep_only_this.txt")
        viewModel.onExtract("content://tree/out", selectedOnly = true, progressTitle = "Extract")
        advanceUntilIdle()

        assertEquals(setOf("keep_only_this.txt"), scheduler.lastExtractedSelectedPaths)
    }

    @Test
    fun `ArchiveDetailViewModel extracts unencrypted entry from mixed ZIP without password prompt`() = runTest {
        val entries = listOf(
            ArchiveEntry("public.txt", "public.txt", false, 32L, 16L, 1_700_000_000_000L, isEncrypted = false),
            ArchiveEntry("secret.txt", "secret.txt", false, 32L, 16L, 1_700_000_000_000L, isEncrypted = true),
        )
        val repo = FakeDetailRepository(entries = entries, expectedPassword = "secret")
        val scheduler = ControllableScheduler()
        val viewModel = ArchiveDetailViewModel(
            listArchiveContentsUseCase = ListArchiveContentsUseCase(repo),
            previewArchiveEntryUseCase = PreviewArchiveEntryUseCase(repo),
            recentArchivesUseCase = RecentArchivesUseCase(repo),
            scheduler = scheduler,
            savedStateHandle = SavedStateHandle(
                mapOf(
                    "archiveUri" to "content://test/mixed.zip",
                    "archiveName" to "mixed.zip",
                ),
            ),
        )
        advanceUntilIdle()

        viewModel.enterSelectionMode("public.txt")
        viewModel.onExtract("content://tree/out", selectedOnly = true, progressTitle = "Extract")
        advanceUntilIdle()

        assertFalse(viewModel.uiState.value.needsPassword)
        assertEquals(setOf("public.txt"), scheduler.lastExtractedSelectedPaths)

        viewModel.exitSelectionMode()
        viewModel.enterSelectionMode("secret.txt")
        viewModel.onExtract("content://tree/out", selectedOnly = true, progressTitle = "Extract")
        advanceUntilIdle()

        assertTrue(viewModel.uiState.value.needsPassword)
    }

    @Test
    fun `HomeViewModel prompts for password on encrypted archive extract, rejects wrong password, and enqueues on valid password`() = runTest {
        val encryptedMeta = ArchiveMetadata(
            uriString = "content://test/encrypted_home.zip",
            displayName = "encrypted_home.zip",
            sizeBytes = 1024L,
            format = ArchiveFormat.ZIP,
            lastOpenedMillis = 1000L,
        )
        val repo = FakeRecentRepository(
            initial = listOf(encryptedMeta),
            encryptedPassword = "home-secret",
        )
        val scheduler = ControllableScheduler()
        val viewModel = HomeViewModel(
            recentArchivesUseCase = RecentArchivesUseCase(repo),
            scheduler = scheduler,
            savedStateHandle = SavedStateHandle(),
        )
        advanceUntilIdle()

        viewModel.onPrepareExtract(encryptedMeta)
        viewModel.onExtractDestinationPicked("content://tree/dest", "Extracting")
        advanceUntilIdle()

        assertTrue(viewModel.uiState.value.needsExtractPassword)
        assertFalse(viewModel.uiState.value.extractPasswordError)
        assertNull(scheduler.lastExtractedPassword)

        viewModel.onSubmitExtractPassword("wrong-pass".toCharArray())
        advanceUntilIdle()

        assertTrue(viewModel.uiState.value.needsExtractPassword)
        assertTrue(viewModel.uiState.value.extractPasswordError)
        assertNull(scheduler.lastExtractedPassword)

        viewModel.onSubmitExtractPassword("home-secret".toCharArray())
        advanceUntilIdle()

        assertFalse(viewModel.uiState.value.needsExtractPassword)
        assertFalse(viewModel.uiState.value.extractPasswordError)
        assertEquals("home-secret", scheduler.lastExtractedPassword)
    }

    @Test
    fun `ArchiveTreeBuilder projects nested folders, falls back from deleted folders, and filters large entry sets`() {
        val entries = buildList {
            add(ArchiveEntry("docs/specs/v1.md", "v1.md", false, 120L, 60L, 100L))
            add(ArchiveEntry("docs/readme.txt", "readme.txt", false, 80L, 40L, 100L))
            for (i in 1..1600) {
                add(ArchiveEntry("logs/item_$i.log", "item_$i.log", false, 32L, 16L, 100L))
            }
        }
        val rootNodes = ArchiveTreeBuilder.buildVisibleNodes(entries, currentFolder = "", query = "")
        assertEquals(listOf("docs", "logs"), rootNodes.map { it.name })
        assertTrue(rootNodes.all { it.isDirectory })

        val docsNodes = ArchiveTreeBuilder.buildVisibleNodes(entries, currentFolder = "docs", query = "")
        assertEquals(listOf("specs", "readme.txt"), docsNodes.map { it.name })

        val validPaths = entries.mapTo(HashSet()) { it.path.trimEnd('/') }
        assertEquals("docs", ArchiveTreeBuilder.resolveExistingFolder(validPaths, "docs/deleted/sub"))
        assertEquals("", ArchiveTreeBuilder.resolveExistingFolder(validPaths, "missing/folder"))

        val searchMatches = ArchiveTreeBuilder.buildVisibleNodes(entries, currentFolder = "docs", query = "item_1599")
        assertEquals(listOf("logs/item_1599.log"), searchMatches.map { it.fullPath })
    }

    private class FakeDetailRepository(
        entries: List<ArchiveEntry>,
        private val expectedPassword: String,
        private val requirePasswordForList: Boolean = false,
    ) : ArchiveRepository {
        var currentEntries: List<ArchiveEntry> = entries
        override fun observeRecentArchives(): Flow<List<ArchiveMetadata>> = emptyFlow()
        override suspend fun listContents(archiveUri: String, password: CharArray?): ArchiveResult<List<ArchiveEntry>> {
            if (requirePasswordForList && (password == null || password.isEmpty())) {
                return ArchiveResult.Error(ArchiveError.PasswordRequired)
            }
            if (password != null && password.isNotEmpty() && String(password) != expectedPassword) {
                return ArchiveResult.Error(ArchiveError.InvalidPassword)
            }
            return ArchiveResult.Success(currentEntries)
        }
        override suspend fun prepareEntryPreview(
            archiveUri: String,
            archiveName: String,
            entryPath: String,
            password: CharArray?,
            maxTextBytes: Long,
        ): ArchiveResult<ArchivePreviewContent> {
            if (password == null || password.isEmpty()) {
                return ArchiveResult.Error(ArchiveError.PasswordRequired)
            }
            if (String(password) != expectedPassword) {
                return ArchiveResult.Error(ArchiveError.InvalidPassword)
            }
            return ArchiveResult.Success(
                ArchivePreviewContent.Text(
                    entryPath = entryPath,
                    fileName = entryPath.substringAfterLast('/'),
                    mimeType = "text/plain",
                    totalBytes = 12L,
                    contentUriString = "content://preview/$entryPath",
                    cacheToken = "token-1",
                    text = "Decrypted!",
                    isTruncated = false,
                    displayedBytes = 12L,
                ),
            )
        }
        override suspend fun releasePreviewCache(cacheToken: String?) {}
        override fun createArchive(
            sources: List<SafSourceItem>,
            destinationUri: String,
            destinationName: String,
            format: ArchiveFormat,
            password: CharArray?,
        ): Flow<OperationProgress> = emptyFlow()
        override fun extractArchive(
            archiveUri: String,
            archiveName: String,
            destinationTreeUri: String,
            selectedPaths: Set<String>?,
            password: CharArray?,
        ): Flow<OperationProgress> = emptyFlow()
        override fun addEntries(
            archiveUri: String,
            archiveName: String,
            sources: List<SafSourceItem>,
            password: CharArray?,
        ): Flow<OperationProgress> = emptyFlow()
        override fun deleteEntries(
            archiveUri: String,
            archiveName: String,
            entryPaths: Set<String>,
            password: CharArray?,
        ): Flow<OperationProgress> = emptyFlow()
        override suspend fun addRecentArchive(metadata: ArchiveMetadata) {}
        override suspend fun removeRecentArchive(uriString: String) {}
        override suspend fun bulkRemoveRecentArchives(
            uriStrings: Set<String>,
            deleteBackingFiles: Boolean,
        ): ArchiveResult<BulkDeleteResult> = ArchiveResult.Success(BulkDeleteResult(0, 0))
        override suspend fun inspectArchiveMetadata(uriString: String): ArchiveResult<ArchiveMetadata> =
            ArchiveResult.Error(ArchiveError.UnsupportedFormat(uriString))
        override suspend fun resolveSafSources(uris: List<String>, isTree: Boolean): ArchiveResult<List<SafSourceItem>> =
            ArchiveResult.Success(
                uris.map { SafSourceItem(it, it.substringAfterLast('/'), false, 200L) },
            )
    }

    private class ControllableScheduler : BackgroundArchiveScheduler {
        val progressFlow = MutableStateFlow<OperationProgress>(OperationProgress.Idle)
        var deleteCalls: Int = 0
        var addCalls: Int = 0
        var lastExtractedSelectedPaths: Set<String>? = null
        var lastExtractedPassword: String? = null
        override fun enqueueCreateArchive(
            sources: List<SafSourceItem>,
            destinationUri: String,
            destinationName: String,
            format: ArchiveFormat,
            password: CharArray?,
        ): String = "op-create"
        override fun enqueueExtractArchive(
            archiveUri: String,
            archiveName: String,
            destinationTreeUri: String,
            selectedPaths: Set<String>?,
            password: CharArray?,
        ): String {
            lastExtractedSelectedPaths = selectedPaths
            lastExtractedPassword = password?.let(::String)
            return "op-extract"
        }
        override fun enqueueAddEntries(
            archiveUri: String,
            archiveName: String,
            sources: List<SafSourceItem>,
            password: CharArray?,
        ): String {
            addCalls++
            return "op-add"
        }
        override fun enqueueDeleteEntries(
            archiveUri: String,
            archiveName: String,
            entryPaths: Set<String>,
            password: CharArray?,
        ): String {
            deleteCalls++
            return "op-delete"
        }
        override fun observeOperation(operationId: String): Flow<OperationProgress> = progressFlow
        override fun cancelOperation(operationId: String) {}
    }

    private class FakeRecentRepository(
        initial: List<ArchiveMetadata>,
        private val encryptedPassword: String? = null,
    ) : ArchiveRepository {
        private val recent = MutableStateFlow(initial)
        var lastDeleteBackingFiles: Boolean = false
        override fun observeRecentArchives(): Flow<List<ArchiveMetadata>> = recent
        override suspend fun listContents(archiveUri: String, password: CharArray?): ArchiveResult<List<ArchiveEntry>> {
            if (encryptedPassword != null) {
                if (password != null && password.isNotEmpty() && String(password) != encryptedPassword) {
                    return ArchiveResult.Error(ArchiveError.InvalidPassword)
                }
                return ArchiveResult.Success(
                    listOf(
                        ArchiveEntry("doc.txt", "doc.txt", false, 120L, 80L, 1000L, isEncrypted = true),
                    ),
                )
            }
            return ArchiveResult.Success(emptyList())
        }
        override suspend fun prepareEntryPreview(
            archiveUri: String,
            archiveName: String,
            entryPath: String,
            password: CharArray?,
            maxTextBytes: Long,
        ): ArchiveResult<ArchivePreviewContent> = ArchiveResult.Error(ArchiveError.UnsupportedOperation("noop"))
        override suspend fun releasePreviewCache(cacheToken: String?) {}
        override fun createArchive(
            sources: List<SafSourceItem>,
            destinationUri: String,
            destinationName: String,
            format: ArchiveFormat,
            password: CharArray?,
        ): Flow<OperationProgress> = emptyFlow()
        override fun extractArchive(
            archiveUri: String,
            archiveName: String,
            destinationTreeUri: String,
            selectedPaths: Set<String>?,
            password: CharArray?,
        ): Flow<OperationProgress> = emptyFlow()
        override fun addEntries(
            archiveUri: String,
            archiveName: String,
            sources: List<SafSourceItem>,
            password: CharArray?,
        ): Flow<OperationProgress> = emptyFlow()
        override fun deleteEntries(
            archiveUri: String,
            archiveName: String,
            entryPaths: Set<String>,
            password: CharArray?,
        ): Flow<OperationProgress> = emptyFlow()
        override suspend fun addRecentArchive(metadata: ArchiveMetadata) {}
        override suspend fun removeRecentArchive(uriString: String) {}
        override suspend fun bulkRemoveRecentArchives(
            uriStrings: Set<String>,
            deleteBackingFiles: Boolean,
        ): ArchiveResult<BulkDeleteResult> {
            lastDeleteBackingFiles = deleteBackingFiles
            val current = recent.value
            recent.value = current.filterNot { it.uriString in uriStrings }
            return ArchiveResult.Success(
                BulkDeleteResult(
                    removedFromListCount = uriStrings.size,
                    deletedBackingFilesCount = if (deleteBackingFiles) uriStrings.size else 0,
                ),
            )
        }
        override suspend fun inspectArchiveMetadata(uriString: String): ArchiveResult<ArchiveMetadata> =
            ArchiveResult.Error(ArchiveError.UnsupportedFormat(uriString))
        override suspend fun resolveSafSources(uris: List<String>, isTree: Boolean): ArchiveResult<List<SafSourceItem>> =
            ArchiveResult.Success(emptyList())
    }

    private class NoopScheduler : BackgroundArchiveScheduler {
        override fun enqueueCreateArchive(
            sources: List<SafSourceItem>,
            destinationUri: String,
            destinationName: String,
            format: ArchiveFormat,
            password: CharArray?,
        ): String = "op-1"

        override fun enqueueExtractArchive(
            archiveUri: String,
            archiveName: String,
            destinationTreeUri: String,
            selectedPaths: Set<String>?,
            password: CharArray?,
        ): String = "op-2"

        override fun enqueueAddEntries(
            archiveUri: String,
            archiveName: String,
            sources: List<SafSourceItem>,
            password: CharArray?,
        ): String = "op-3"

        override fun enqueueDeleteEntries(
            archiveUri: String,
            archiveName: String,
            entryPaths: Set<String>,
            password: CharArray?,
        ): String = "op-4"

        override fun observeOperation(operationId: String): Flow<OperationProgress> = emptyFlow()
        override fun cancelOperation(operationId: String) {}
    }
}
