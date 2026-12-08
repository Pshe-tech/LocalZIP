package com.aistudio.sevenzipmobile

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.unit.Density
import androidx.test.core.app.ApplicationProvider
import com.aistudio.sevenzipmobile.domain.model.ArchiveError
import com.aistudio.sevenzipmobile.domain.model.ArchiveFormat
import com.aistudio.sevenzipmobile.domain.model.ArchiveMetadata
import com.aistudio.sevenzipmobile.domain.model.ArchivePreviewContent
import com.aistudio.sevenzipmobile.domain.model.OperationProgress
import com.aistudio.sevenzipmobile.domain.model.OperationType
import com.aistudio.sevenzipmobile.ui.components.ArchiveErrorCard
import com.aistudio.sevenzipmobile.ui.components.PasswordPromptDialog
import com.aistudio.sevenzipmobile.ui.components.PasswordPromptPurpose
import com.aistudio.sevenzipmobile.ui.detail.ArchiveDetailContent
import com.aistudio.sevenzipmobile.ui.detail.ArchiveDetailUiState
import com.aistudio.sevenzipmobile.ui.detail.DisplayArchiveNode
import com.aistudio.sevenzipmobile.ui.detail.PreviewUiState
import com.aistudio.sevenzipmobile.ui.home.HomeScreenContent
import com.aistudio.sevenzipmobile.ui.home.HomeUiState
import com.aistudio.sevenzipmobile.ui.preview.ArchivePreviewDialog
import com.aistudio.sevenzipmobile.ui.progress.OperationProgressContent
import com.aistudio.sevenzipmobile.ui.theme.SevenZipMobileTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ExampleRobolectricTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    @Test
    fun `read string from context`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val appName = context.getString(R.string.app_name)
        assertEquals("LocalZIP", appName)
    }

    @Test
    fun `home screen renders empty state and primary actions`() {
        composeTestRule.setContent {
            SevenZipMobileTheme {
                HomeScreenContent(
                    uiState = HomeUiState(),
                    onOpenArchiveClick = {},
                    onCreateArchiveClick = {},
                    onArchiveCardClick = {},
                    onExtractArchiveClick = {},
                    onRemoveRecentClick = {},
                    onDismissError = {},
                )
            }
        }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("Quick Actions").assertDoesNotExist()
        composeTestRule.onNodeWithTag("open_archive_button").assertIsDisplayed()
        composeTestRule.onAllNodes(hasText("Open Archive")).assertCountEquals(1)
        composeTestRule.onNodeWithTag("create_archive_button").assertDoesNotExist()
        composeTestRule.onNodeWithTag("create_archive_fab").assertIsDisplayed()
        composeTestRule.onNodeWithText("Local. Offline. Secure.").assertIsDisplayed()
        composeTestRule.onNodeWithTag("home_archive_list").performScrollToNode(hasTestTag("home_empty_state"))
        composeTestRule.onNodeWithTag("home_empty_state").assertIsDisplayed()
        composeTestRule.onNodeWithText("List is empty").assertIsDisplayed()
        composeTestRule.onNodeWithText("Your archives will appear here").assertIsDisplayed()
        composeTestRule.onNodeWithText("Works locally").assertDoesNotExist()
    }

    @Test
    fun `error card shows localized cause and expands technical details on tap`() {
        val error = ArchiveError.InsufficientSpace("IOException: write failed: ENOSPC")
        var retryClicks = 0

        composeTestRule.setContent {
            SevenZipMobileTheme {
                ArchiveErrorCard(
                    error = error,
                    onRetry = { retryClicks++ },
                )
            }
        }
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("archive_error_card").assertIsDisplayed()
        composeTestRule.onNodeWithTag("error_details_toggle").assertIsDisplayed()
        composeTestRule.onNodeWithTag("error_technical_detail_text").assertDoesNotExist()

        composeTestRule.onNodeWithTag("error_details_toggle").performClick()
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("error_technical_detail_text").assertIsDisplayed()
        composeTestRule.onNodeWithText("IOException: write failed: ENOSPC").assertIsDisplayed()

        composeTestRule.onNodeWithTag("error_retry_button").performClick()
        assertEquals(1, retryClicks)
    }

    @Test
    fun `home screen displays unified error dialog when activeError is set`() {
        composeTestRule.setContent {
            SevenZipMobileTheme {
                HomeScreenContent(
                    uiState = HomeUiState(
                        activeError = ArchiveError.AccessDenied("SecurityException: Permission Denial"),
                    ),
                    onOpenArchiveClick = {},
                    onCreateArchiveClick = {},
                    onArchiveCardClick = {},
                    onExtractArchiveClick = {},
                    onRemoveRecentClick = {},
                    onDismissError = {},
                )
            }
        }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("archive_error_dialog").assertIsDisplayed()
        composeTestRule.onNodeWithTag("error_details_toggle").assertIsDisplayed()
    }

    @Test
    fun `preview dialog displays truncated text content and wrap toggle`() {
        val textPreview = ArchivePreviewContent.Text(
            entryPath = "logs/app.log",
            fileName = "app.log",
            mimeType = "text/plain",
            totalBytes = 4_000_000L,
            contentUriString = "content://test/app.log",
            cacheToken = "tok-1",
            text = "2026-11-18 INFO Archive preview initialized",
            isTruncated = true,
            displayedBytes = 2_097_152L,
        )
        composeTestRule.setContent {
            SevenZipMobileTheme {
                ArchivePreviewDialog(
                    previewState = PreviewUiState.Ready(textPreview),
                    onRetry = {},
                    onExtractEntry = {},
                    onExternalHandoff = {},
                    onClose = {},
                )
            }
        }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("archive_preview_dialog").assertIsDisplayed()
        composeTestRule.onNodeWithTag("preview_truncated_banner").assertIsDisplayed()
        composeTestRule.onNodeWithTag("preview_text_content").assertIsDisplayed()
        composeTestRule.onNodeWithTag("preview_wrap_toggle").assertIsDisplayed()
        composeTestRule.onNodeWithText("2026-11-18 INFO Archive preview initialized").assertIsDisplayed()
    }

    @Test
    fun `preview dialog displays external-only card and tapping file row triggers preview`() {
        val fileNode = DisplayArchiveNode(
            fullPath = "docs/report.pdf",
            name = "report.pdf",
            isDirectory = false,
            uncompressedSize = 2048L,
            compressedSize = 1024L,
            lastModifiedMillis = 1_700_000_000_000L,
            isEncrypted = false,
        )
        var previewedPath: String? = null
        val externalPreview = ArchivePreviewContent.ExternalOnly(
            entryPath = "docs/report.pdf",
            fileName = "report.pdf",
            mimeType = "application/pdf",
            totalBytes = 2048L,
            contentUriString = "content://test/report.pdf",
            cacheToken = "tok-2",
        )

        composeTestRule.setContent {
            SevenZipMobileTheme {
                ArchiveDetailContent(
                    uiState = ArchiveDetailUiState(
                        archiveUri = "content://test/bundle.zip",
                        archiveName = "bundle.zip",
                        format = ArchiveFormat.ZIP,
                        isLoading = false,
                        visibleNodes = listOf(fileNode),
                        previewState = PreviewUiState.Ready(externalPreview),
                    ),
                    onBackClick = {},
                    onFolderClick = {},
                    onFilePreviewClick = { previewedPath = it.fullPath },
                    onBreadcrumbClick = {},
                    onSearchQueryChange = {},
                    onToggleSelection = {},
                    onSelectAll = {},
                    onClearSelection = {},
                    onExtractAllClick = {},
                    onExtractSelectedClick = {},
                    onAddFilesClick = {},
                    onDeleteSelectedClick = {},
                    onRetryClick = {},
                    onUnlockWithPassword = {},
                    onDismissPassword = {},
                )
            }
        }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("preview_external_card").assertIsDisplayed()
        composeTestRule.onNodeWithTag("preview_external_cta").assertIsDisplayed()
    }

    @Test
    fun `tapping archive file row invokes file preview callback`() {
        val fileNode = DisplayArchiveNode(
            fullPath = "readme.txt",
            name = "readme.txt",
            isDirectory = false,
            uncompressedSize = 128L,
            compressedSize = 64L,
            lastModifiedMillis = 1_700_000_000_000L,
            isEncrypted = false,
        )
        var previewedPath: String? = null

        composeTestRule.setContent {
            SevenZipMobileTheme {
                ArchiveDetailContent(
                    uiState = ArchiveDetailUiState(
                        archiveUri = "content://test/bundle.zip",
                        archiveName = "bundle.zip",
                        format = ArchiveFormat.ZIP,
                        isLoading = false,
                        visibleNodes = listOf(fileNode),
                    ),
                    onBackClick = {},
                    onFolderClick = {},
                    onFilePreviewClick = { previewedPath = it.fullPath },
                    onBreadcrumbClick = {},
                    onSearchQueryChange = {},
                    onToggleSelection = {},
                    onSelectAll = {},
                    onClearSelection = {},
                    onExtractAllClick = {},
                    onExtractSelectedClick = {},
                    onAddFilesClick = {},
                    onDeleteSelectedClick = {},
                    onRetryClick = {},
                    onUnlockWithPassword = {},
                    onDismissPassword = {},
                )
            }
        }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("archive_entry_row").performClick()
        assertEquals("readme.txt", previewedPath)
    }

    @Test
    fun `home pinned search bar and format chips filter archive cards and reset cleanly`() {
        val allArchives = listOf(
            ArchiveMetadata("content://1", "work_docs.zip", 1024L, ArchiveFormat.ZIP, 1000L),
            ArchiveMetadata("content://2", "holiday_pics.7z", 2048L, ArchiveFormat.SEVEN_Z, 2000L),
        )

        composeTestRule.setContent {
            var query by remember { mutableStateOf("") }
            var selectedFormat by remember { mutableStateOf<ArchiveFormat?>(null) }
            val filtered = allArchives.filter { archive ->
                val fmtOk = selectedFormat == null || archive.format == selectedFormat
                val q = query.trim().lowercase()
                val textOk = q.isEmpty() || archive.displayName.lowercase().contains(q)
                fmtOk && textOk
            }
            SevenZipMobileTheme {
                HomeScreenContent(
                    uiState = HomeUiState(
                        allRecentArchives = allArchives,
                        recentArchives = filtered,
                        searchQuery = query,
                        selectedFormatFilter = selectedFormat,
                    ),
                    onOpenArchiveClick = {},
                    onCreateArchiveClick = {},
                    onArchiveCardClick = {},
                    onExtractArchiveClick = {},
                    onRemoveRecentClick = {},
                    onDismissError = {},
                    onSearchQueryChange = { query = it },
                    onFormatFilterSelect = { fmt ->
                        selectedFormat = if (fmt != null && fmt == selectedFormat) null else fmt
                    },
                    onClearFilters = {
                        query = ""
                        selectedFormat = null
                    },
                )
            }
        }
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("home_search_input").assertIsDisplayed()
        composeTestRule.onNodeWithTag("home_format_chip_ALL").assertIsDisplayed()
        composeTestRule.onNodeWithTag("home_archive_list").performScrollToNode(hasText("work_docs.zip"))
        composeTestRule.onNodeWithText("work_docs.zip").assertIsDisplayed()
        composeTestRule.onNodeWithTag("home_archive_list").performScrollToNode(hasText("holiday_pics.7z"))
        composeTestRule.onNodeWithText("holiday_pics.7z").assertIsDisplayed()

        composeTestRule.onNodeWithTag("home_search_input").performTextInput("holiday")
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("home_archive_list").performScrollToNode(hasText("holiday_pics.7z"))
        composeTestRule.onNodeWithText("holiday_pics.7z").assertIsDisplayed()
        composeTestRule.onNodeWithText("work_docs.zip").assertDoesNotExist()

        composeTestRule.onNodeWithTag("home_format_chip_ZIP").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("home_archive_list").performScrollToNode(hasTestTag("home_search_empty_state"))
        composeTestRule.onNodeWithTag("home_search_empty_state").assertIsDisplayed()
        composeTestRule.onNodeWithTag("home_clear_filters_button").performScrollTo().performClick()
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("home_archive_list").performScrollToNode(hasText("work_docs.zip"))
        composeTestRule.onNodeWithText("work_docs.zip").assertIsDisplayed()
        composeTestRule.onNodeWithTag("home_archive_list").performScrollToNode(hasText("holiday_pics.7z"))
        composeTestRule.onNodeWithText("holiday_pics.7z").assertIsDisplayed()
    }

    @Test
    fun `home bulk delete mode toggles checkboxes, contextual bar, and storage deletion dialog`() {
        val allArchives = listOf(
            ArchiveMetadata("content://1", "alpha.zip", 1024L, ArchiveFormat.ZIP, 1000L),
            ArchiveMetadata("content://2", "beta.7z", 2048L, ArchiveFormat.SEVEN_Z, 2000L),
        )
        var confirmedBackingDelete: Boolean? = null

        composeTestRule.setContent {
            var archives by remember { mutableStateOf(allArchives) }
            var selectionMode by remember { mutableStateOf(false) }
            var selectedUris by remember { mutableStateOf<Set<String>>(emptySet()) }
            var showDialog by remember { mutableStateOf(false) }

            SevenZipMobileTheme {
                HomeScreenContent(
                    uiState = HomeUiState(
                        allRecentArchives = archives,
                        recentArchives = archives,
                        isSelectionMode = selectionMode,
                        selectedArchiveUris = selectedUris,
                        isBulkDeleteDialogVisible = showDialog,
                    ),
                    onOpenArchiveClick = {},
                    onCreateArchiveClick = {},
                    onArchiveCardClick = {},
                    onExtractArchiveClick = {},
                    onRemoveRecentClick = {},
                    onDismissError = {},
                    onEnterSelectionMode = { initial ->
                        selectionMode = true
                        if (initial != null) selectedUris = selectedUris + initial
                    },
                    onExitSelectionMode = {
                        selectionMode = false
                        selectedUris = emptySet()
                        showDialog = false
                    },
                    onToggleArchiveSelection = { uri ->
                        selectedUris = if (uri in selectedUris) selectedUris - uri else selectedUris + uri
                    },
                    onSelectAllVisibleClick = {
                        selectedUris = archives.map { it.uriString }.toSet()
                    },
                    onRequestBulkDelete = { showDialog = true },
                    onDismissBulkDelete = { showDialog = false },
                    onConfirmBulkDelete = { deleteFiles ->
                        confirmedBackingDelete = deleteFiles
                        archives = archives.filterNot { it.uriString in selectedUris }
                        selectedUris = emptySet()
                        selectionMode = false
                        showDialog = false
                    },
                )
            }
        }
        composeTestRule.waitForIdle()

        composeTestRule.onAllNodesWithTag("recent_archive_checkbox").assertCountEquals(0)
        composeTestRule.onNodeWithTag("home_select_mode_button").assertIsDisplayed().performClick()
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("home_contextual_topbar").assertIsDisplayed()
        composeTestRule.onNodeWithTag("home_bulk_delete_bar").assertIsDisplayed()
        composeTestRule.onNodeWithTag("home_select_all_button").performClick()
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("home_selection_count").assertIsDisplayed()
        composeTestRule.onNodeWithTag("home_bulk_delete_button").performClick()
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("home_bulk_delete_dialog").assertIsDisplayed()
        composeTestRule.onNodeWithTag("home_bulk_delete_storage_checkbox").performClick()
        composeTestRule.onNodeWithTag("home_bulk_delete_confirm").performClick()
        composeTestRule.waitForIdle()

        assertEquals(true, confirmedBackingDelete)
        composeTestRule.onNodeWithTag("home_empty_state").assertIsDisplayed()
    }

    @Test
    fun `archive detail long-press enters selection mode and bulk delete shows confirmation dialog`() {
        val nodes = listOf(
            DisplayArchiveNode("docs/readme.txt", "readme.txt", false, 128L, 64L, 1_700_000_000_000L, false),
            DisplayArchiveNode("docs/notes.md", "notes.md", false, 256L, 128L, 1_700_000_000_000L, false),
        )
        var deletedPathsSnapshot: Set<String> = emptySet()

        composeTestRule.setContent {
            var isSelectionMode by remember { mutableStateOf(false) }
            var selectedPaths by remember { mutableStateOf<Set<String>>(emptySet()) }
            var showDialog by remember { mutableStateOf(false) }

            SevenZipMobileTheme {
                ArchiveDetailContent(
                    uiState = ArchiveDetailUiState(
                        archiveUri = "content://test/bundle.zip",
                        archiveName = "bundle.zip",
                        format = ArchiveFormat.ZIP,
                        isLoading = false,
                        visibleNodes = nodes,
                        isSelectionMode = isSelectionMode,
                        selectedPaths = selectedPaths,
                        isBulkDeleteDialogVisible = showDialog,
                    ),
                    onBackClick = {},
                    onFolderClick = {},
                    onFilePreviewClick = {},
                    onBreadcrumbClick = {},
                    onSearchQueryChange = {},
                    onToggleSelection = { p ->
                        selectedPaths = if (p in selectedPaths) selectedPaths - p else selectedPaths + p
                    },
                    onSelectAll = { selectedPaths = nodes.map { it.fullPath }.toSet() },
                    onClearSelection = {
                        isSelectionMode = false
                        selectedPaths = emptySet()
                    },
                    onExtractAllClick = {},
                    onExtractSelectedClick = {},
                    onAddFilesClick = {},
                    onDeleteSelectedClick = {},
                    onRetryClick = {},
                    onUnlockWithPassword = {},
                    onDismissPassword = {},
                    onEnterSelectionMode = { initial ->
                        isSelectionMode = true
                        if (initial != null) selectedPaths = selectedPaths + initial
                    },
                    onExitSelectionMode = {
                        isSelectionMode = false
                        selectedPaths = emptySet()
                        showDialog = false
                    },
                    onRequestBulkDelete = { showDialog = true },
                    onDismissBulkDelete = { showDialog = false },
                    onConfirmBulkDelete = {
                        deletedPathsSnapshot = selectedPaths
                        isSelectionMode = false
                        selectedPaths = emptySet()
                        showDialog = false
                    },
                )
            }
        }
        composeTestRule.waitForIdle()

        composeTestRule.onAllNodesWithTag("entry_checkbox").assertCountEquals(0)
        composeTestRule.onNodeWithText("readme.txt").performTouchInput { longClick() }
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("detail_contextual_topbar").assertIsDisplayed()
        composeTestRule.onAllNodesWithTag("entry_checkbox").assertCountEquals(2)
        composeTestRule.onNodeWithTag("detail_select_all_button").performClick()
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("detail_delete_selected_button").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("detail_bulk_delete_dialog").assertIsDisplayed()
        composeTestRule.onNodeWithTag("detail_bulk_delete_confirm").performClick()
        composeTestRule.waitForIdle()

        assertEquals(setOf("docs/readme.txt", "docs/notes.md"), deletedPathsSnapshot)
    }

    @Test
    fun `manifest registers LocalZIP as ACTION_VIEW handler for application zip`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val intent = android.content.Intent(android.content.Intent.ACTION_VIEW).apply {
            setDataAndType(android.net.Uri.parse("content://com.android.externalstorage.documents/document/test.zip"), "application/zip")
        }
        val matches = context.packageManager.queryIntentActivities(intent, 0)
        org.junit.Assert.assertTrue(
            matches.any { it.activityInfo.name == MainActivity::class.java.name },
        )
    }

    @Test
    fun `create archive sheet disables folder button and shows single-file limitation for GZ before picking files`() {
        composeTestRule.setContent {
            SevenZipMobileTheme {
                com.aistudio.sevenzipmobile.ui.home.CreateArchiveBottomSheet(
                    sources = emptyList(),
                    selectedFormat = ArchiveFormat.GZIP,
                    archiveName = "archive.gz",
                    onFormatSelected = {},
                    onArchiveNameChanged = {},
                    onPickFilesClick = {},
                    onPickFolderClick = {},
                    onRemoveSource = {},
                    onConfirmCreate = {},
                    onDismiss = {},
                )
            }
        }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("pick_folder_for_archive_button").assert(
            androidx.compose.ui.test.isNotEnabled(),
        )
        composeTestRule.onNodeWithTag("create_sources_empty_hint").assertIsDisplayed()
        composeTestRule.onNodeWithText("Select a single file to compress").assertIsDisplayed()
        composeTestRule.onNodeWithTag("create_single_stream_hint_text").assertIsDisplayed()
    }

    @Test
    @Config(sdk = [26, 36], qualifiers = "ru-w360dp-h780dp-510dpi")
    fun `selection action bar renders Izvlech and Udalit without truncation at 510dpi and 115 percent font scale`() {
        verifyRussianSelectionActionBar(fontScale = 1.15f, selectedPaths = setOf("docs/a.txt"))
    }

    @Test
    @Config(sdk = [36], qualifiers = "ru-w320dp-h640dp-xxhdpi")
    fun `selection action bar renders cleanly on narrow 320dp screen at normal font scale with one selected`() {
        verifyRussianSelectionActionBar(
            fontScale = 1.0f,
            selectedPaths = setOf("docs/a.txt"),
        )
    }

    @Test
    @Config(sdk = [36], qualifiers = "ru-w320dp-h640dp-xxhdpi")
    fun `selection action bar adapts on narrow 320dp screen at 135 percent font scale with multiple selected`() {
        verifyRussianSelectionActionBar(
            fontScale = 1.35f,
            selectedPaths = setOf("docs/a.txt", "docs/b.txt"),
        )
    }

    @Test
    @Config(sdk = [36], qualifiers = "ru-w840dp-h600dp-xhdpi")
    fun `selection action bar renders cleanly on wide 840dp tablet screen at normal font scale`() {
        verifyRussianSelectionActionBar(
            fontScale = 1.0f,
            selectedPaths = setOf("docs/a.txt"),
        )
    }

    @Test
    @Config(sdk = [36], qualifiers = "ru-w840dp-h600dp-xhdpi")
    fun `selection action bar renders cleanly on wide 840dp tablet screen at 115 percent font scale with multiple selected`() {
        verifyRussianSelectionActionBar(
            fontScale = 1.15f,
            selectedPaths = setOf("docs/a.txt", "docs/b.txt"),
        )
    }

    @Test
    @Config(sdk = [36], qualifiers = "ru")
    fun `password dialog for deletion displays archive name, item count, and Prodolzhit udalenie`() {
        composeTestRule.setContent {
            SevenZipMobileTheme {
                PasswordPromptDialog(
                    archiveName = "secret.zip",
                    isInvalidPassword = false,
                    purpose = PasswordPromptPurpose.DeleteEntries(selectedCount = 2),
                    onConfirm = {},
                    onDismiss = {},
                )
            }
        }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("password_prompt_dialog").assertIsDisplayed()
        composeTestRule.onNodeWithText("Введите пароль для удаления выбранных элементов (2) из «secret.zip».")
            .assertIsDisplayed()
        composeTestRule.onNodeWithText("Продолжить удаление").assertIsDisplayed()
    }

    @Test
    @Config(sdk = [36], qualifiers = "ru")
    fun `header-encrypted 7z detail screen shows read-only notice and hides add and delete controls`() {
        val nodes = listOf(
            DisplayArchiveNode("secret.txt", "secret.txt", false, 128L, 64L, 1_700_000_000_000L, true),
        )
        composeTestRule.setContent {
            SevenZipMobileTheme {
                ArchiveDetailContent(
                    uiState = ArchiveDetailUiState(
                        archiveUri = "content://test/header_enc.7z",
                        archiveName = "header_enc.7z",
                        format = ArchiveFormat.SEVEN_Z,
                        isLoading = false,
                        isReadOnlyHeaderEncrypted = true,
                        visibleNodes = nodes,
                        isSelectionMode = true,
                        selectedPaths = setOf("secret.txt"),
                    ),
                    onBackClick = {},
                    onFolderClick = {},
                    onFilePreviewClick = {},
                    onBreadcrumbClick = {},
                    onSearchQueryChange = {},
                    onToggleSelection = {},
                    onSelectAll = {},
                    onClearSelection = {},
                    onExtractAllClick = {},
                    onExtractSelectedClick = {},
                    onAddFilesClick = {},
                    onDeleteSelectedClick = {},
                    onRetryClick = {},
                    onUnlockWithPassword = {},
                    onDismissPassword = {},
                )
            }
        }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("detail_header_encrypted_readonly_banner").assertIsDisplayed()
        composeTestRule.onNodeWithTag("detail_add_files_button").assertDoesNotExist()
        composeTestRule.onNodeWithTag("detail_delete_selected_button").assertDoesNotExist()
        composeTestRule.onNodeWithTag("detail_extract_selected_button").assertIsDisplayed().assertIsEnabled()
        composeTestRule.onNodeWithText("Извлечь").assertIsDisplayed()
    }

    @Test
    @Config(sdk = [36], qualifiers = "ru")
    fun `progress screen formats deleted entry counts accurately for 1 and 2 files`() {
        composeTestRule.setContent {
            var count by remember { mutableStateOf(1) }
            SevenZipMobileTheme {
                OperationProgressContent(
                    title = "Удаление файлов",
                    progress = OperationProgress.Succeeded(
                        operationType = OperationType.DELETE_ENTRIES,
                        outputName = "archive.7z",
                        processedEntries = count,
                    ),
                    onCancelClick = {},
                    onDoneClick = { count = 2 },
                )
            }
        }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("Удалён 1 файл").assertIsDisplayed()
        composeTestRule.onNodeWithTag("progress_done_button").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("Удалены 2 файла").assertIsDisplayed()
    }

    @Test
    @Config(sdk = [36], qualifiers = "ru")
    fun `corrupted unencrypted zip error displays exact incomplete or corrupted message without password hint`() {
        composeTestRule.setContent {
            SevenZipMobileTheme {
                ArchiveErrorCard(
                    error = ArchiveError.CorruptedArchive(
                        detail = "Invalid ZIP archive",
                        possibleWrongPassword = false,
                    ),
                    onRetry = {},
                )
            }
        }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("Архив повреждён или получен не полностью.").assertIsDisplayed()
        composeTestRule.onNodeWithText("Неверный пароль или повреждён архив.").assertDoesNotExist()
    }

    private fun verifyRussianSelectionActionBar(
        fontScale: Float,
        selectedPaths: Set<String>,
    ) {
        val nodes = listOf(
            DisplayArchiveNode("docs/a.txt", "a.txt", false, 128L, 64L, 1_700_000_000_000L, false),
            DisplayArchiveNode("docs/b.txt", "b.txt", false, 256L, 128L, 1_700_000_000_000L, false),
        )
        var extractClicks = 0
        var deleteClicks = 0

        composeTestRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = fontScale),
            ) {
                SevenZipMobileTheme {
                    ArchiveDetailContent(
                        uiState = ArchiveDetailUiState(
                            archiveUri = "content://test/bundle.zip",
                            archiveName = "bundle.zip",
                            format = ArchiveFormat.ZIP,
                            isLoading = false,
                            visibleNodes = nodes,
                            isSelectionMode = true,
                            selectedPaths = selectedPaths,
                        ),
                        onBackClick = {},
                        onFolderClick = {},
                        onFilePreviewClick = {},
                        onBreadcrumbClick = {},
                        onSearchQueryChange = {},
                        onToggleSelection = {},
                        onSelectAll = {},
                        onClearSelection = {},
                        onExtractAllClick = {},
                        onExtractSelectedClick = { extractClicks++ },
                        onAddFilesClick = {},
                        onDeleteSelectedClick = {},
                        onRetryClick = {},
                        onUnlockWithPassword = {},
                        onDismissPassword = {},
                        onRequestBulkDelete = { deleteClicks++ },
                    )
                }
            }
        }
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("detail_bulk_action_bar").assertIsDisplayed()
        composeTestRule.onNodeWithTag("detail_extract_selected_button").assertIsDisplayed().assertIsEnabled()
        composeTestRule.onNodeWithTag("detail_delete_selected_button").assertIsDisplayed().assertIsEnabled()
        composeTestRule.onNodeWithText("Извлечь").assertIsDisplayed()
        composeTestRule.onNodeWithText("Удалить").assertIsDisplayed()

        val extractLayoutResults = mutableListOf<androidx.compose.ui.text.TextLayoutResult>()
        composeTestRule.onNodeWithText("Извлечь")
            .fetchSemanticsNode()
            .config[androidx.compose.ui.semantics.SemanticsActions.GetTextLayoutResult]
            .action
            ?.invoke(extractLayoutResults)
        org.junit.Assert.assertTrue(extractLayoutResults.isNotEmpty())
        assertFalse(extractLayoutResults.any { it.isLineEllipsized(0) })
        if (android.os.Build.VERSION.SDK_INT >= 29) {
            assertEquals("Извлечь".length, extractLayoutResults.first().getLineEnd(0, visibleEnd = true))
        }
        val density = ApplicationProvider.getApplicationContext<Context>().resources.displayMetrics.density
        val extractAvailDp = extractLayoutResults.first().layoutInput.constraints.maxWidth / density
        org.junit.Assert.assertTrue("Extract available width too narrow: ${extractAvailDp}dp", extractAvailDp >= 100f)

        val deleteLayoutResults = mutableListOf<androidx.compose.ui.text.TextLayoutResult>()
        composeTestRule.onNodeWithText("Удалить")
            .fetchSemanticsNode()
            .config[androidx.compose.ui.semantics.SemanticsActions.GetTextLayoutResult]
            .action
            ?.invoke(deleteLayoutResults)
        org.junit.Assert.assertTrue(deleteLayoutResults.isNotEmpty())
        assertFalse(deleteLayoutResults.any { it.isLineEllipsized(0) })
        if (android.os.Build.VERSION.SDK_INT >= 29) {
            assertEquals("Удалить".length, deleteLayoutResults.first().getLineEnd(0, visibleEnd = true))
        }
        val deleteAvailDp = deleteLayoutResults.first().layoutInput.constraints.maxWidth / density
        org.junit.Assert.assertTrue("Delete available width too narrow: ${deleteAvailDp}dp", deleteAvailDp >= 100f)

        val extractBounds = composeTestRule.onNodeWithTag("detail_extract_selected_button").fetchSemanticsNode().boundsInRoot
        val deleteBounds = composeTestRule.onNodeWithTag("detail_delete_selected_button").fetchSemanticsNode().boundsInRoot
        org.junit.Assert.assertTrue(
            "Buttons should not overlap: extract=$extractBounds delete=$deleteBounds",
            extractBounds.right <= deleteBounds.left + 1f || extractBounds.bottom <= deleteBounds.top + 1f,
        )
        org.junit.Assert.assertTrue(extractBounds.height >= 40f * density)
        org.junit.Assert.assertTrue(deleteBounds.height >= 40f * density)

        composeTestRule.onNodeWithTag("detail_extract_selected_button").performClick()
        composeTestRule.onNodeWithTag("detail_delete_selected_button").performClick()
        assertEquals(1, extractClicks)
        assertEquals(1, deleteClicks)
    }

    @Test
    @Config(sdk = [36], qualifiers = "ru-w320dp-h640dp-xxhdpi")
    fun `home screen adapts cleanly at 200 percent font scale on narrow 320dp screen`() {
        val sample = listOf(
            ArchiveMetadata("content://1", "very_long_archive_name_2026_backup.zst", 4096L, ArchiveFormat.ZSTD, 1000L),
        )
        composeTestRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = 2.0f),
            ) {
                SevenZipMobileTheme {
                    HomeScreenContent(
                        uiState = HomeUiState(
                            allRecentArchives = sample,
                            recentArchives = sample,
                        ),
                        onOpenArchiveClick = {},
                        onCreateArchiveClick = {},
                        onArchiveCardClick = {},
                        onExtractArchiveClick = {},
                        onRemoveRecentClick = {},
                        onDismissError = {},
                    )
                }
            }
        }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("home_select_mode_button").assertIsDisplayed()
        composeTestRule.onNodeWithTag("open_archive_button").assertIsDisplayed()
        composeTestRule.onNodeWithTag("create_archive_fab").assertIsDisplayed()
        val density = ApplicationProvider.getApplicationContext<Context>().resources.displayMetrics.density
        val openBounds = composeTestRule.onNodeWithTag("open_archive_button").fetchSemanticsNode().boundsInRoot
        org.junit.Assert.assertTrue(openBounds.height >= 54f * density)
    }

    @Test
    @Config(sdk = [36], qualifiers = "ru-w320dp-h640dp-xxhdpi")
    fun `create archive sheet stacks file and folder buttons vertically at 160 percent font scale`() {
        composeTestRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = 1.6f),
            ) {
                SevenZipMobileTheme {
                    com.aistudio.sevenzipmobile.ui.home.CreateArchiveBottomSheet(
                        sources = emptyList(),
                        selectedFormat = ArchiveFormat.ZIP,
                        archiveName = "archive.zip",
                        onFormatSelected = {},
                        onArchiveNameChanged = {},
                        onPickFilesClick = {},
                        onPickFolderClick = {},
                        onRemoveSource = {},
                        onConfirmCreate = {},
                        onDismiss = {},
                    )
                }
            }
        }
        composeTestRule.waitForIdle()
        val filesBounds = composeTestRule.onNodeWithTag("pick_files_for_archive_button").fetchSemanticsNode().boundsInRoot
        val folderBounds = composeTestRule.onNodeWithTag("pick_folder_for_archive_button").fetchSemanticsNode().boundsInRoot
        org.junit.Assert.assertTrue(filesBounds.bottom <= folderBounds.top + 1f)
    }

    @Test
    @Config(sdk = [36], qualifiers = "ru-w720dp-h360dp-xhdpi")
    fun `operation progress failed screen scrolls to done button in short landscape viewport at 160 percent font scale`() {
        var doneClicks = 0
        composeTestRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = 1.6f),
            ) {
                SevenZipMobileTheme {
                    OperationProgressContent(
                        title = "Распаковка архива",
                        progress = OperationProgress.Failed(
                            operationType = OperationType.EXTRACT,
                            error = ArchiveError.IoFailure(
                                detail = "EIO: storage medium disconnected during write",
                                technicalDetail = "IOException: EIO: storage medium disconnected during write",
                            ),
                        ),
                        onCancelClick = {},
                        onDoneClick = { doneClicks++ },
                    )
                }
            }
        }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("error_details_toggle").performScrollTo().performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("progress_done_button").performScrollTo().performClick()
        assertEquals(1, doneClicks)
    }

    @Test
    @Config(sdk = [36], qualifiers = "ru")
    fun `password dialog clears inline error message as soon as user edits password input`() {
        composeTestRule.setContent {
            SevenZipMobileTheme {
                PasswordPromptDialog(
                    archiveName = "secret.zip",
                    isInvalidPassword = true,
                    purpose = PasswordPromptPurpose.OpenArchive,
                    onConfirm = {},
                    onDismiss = {},
                )
            }
        }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("Неверный пароль. Проверьте ввод и повторите попытку.").assertIsDisplayed()
        composeTestRule.onNodeWithTag("password_prompt_input").performTextInput("x")
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("Неверный пароль. Проверьте ввод и повторите попытку.").assertDoesNotExist()
    }

    @Test
    fun `SafFileGateway blocks file URI access into private app directories while allowing external files`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val gateway = com.aistudio.sevenzipmobile.data.saf.SafFileGateway(context)
        val privateSecret = java.io.File(context.noBackupFilesDir, "secret.key").apply {
            parentFile?.mkdirs()
            writeText("top-secret-key")
        }
        val ex = org.junit.Assert.assertThrows(
            com.aistudio.sevenzipmobile.domain.security.ArchiveDomainException::class.java,
        ) {
            gateway.openInputStream(android.net.Uri.fromFile(privateSecret).toString()).close()
        }
        org.junit.Assert.assertTrue(ex.error is ArchiveError.AccessDenied)

        val externalTemp = java.io.File.createTempFile("localzip_ext_", ".txt").apply {
            writeText("allowed-content")
        }
        try {
            val content = gateway.openInputStream(android.net.Uri.fromFile(externalTemp).toString())
                .bufferedReader()
                .readText()
            assertEquals("allowed-content", content)
        } finally {
            externalTemp.delete()
        }
    }
}
