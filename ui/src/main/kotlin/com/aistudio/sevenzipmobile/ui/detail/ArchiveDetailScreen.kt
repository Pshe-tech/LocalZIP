package com.aistudio.sevenzipmobile.ui.detail

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.NoteAdd
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.SelectAll
import androidx.compose.material.icons.filled.Unarchive
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.aistudio.sevenzipmobile.ui.R
import com.aistudio.sevenzipmobile.ui.common.AdaptiveLayoutMetrics
import com.aistudio.sevenzipmobile.ui.common.formatByteSize
import com.aistudio.sevenzipmobile.ui.common.formatTimestamp
import com.aistudio.sevenzipmobile.ui.common.rememberAdaptiveLayout
import com.aistudio.sevenzipmobile.ui.components.ArchiveErrorCard
import com.aistudio.sevenzipmobile.ui.components.PasswordPromptDialog
import com.aistudio.sevenzipmobile.ui.preview.ArchivePreviewDialog

@Composable
fun ArchiveDetailRouteScreen(
    onNavigateBack: () -> Unit,
    onOpenProgress: (operationId: String, title: String) -> Unit,
    viewModel: ArchiveDetailViewModel = hiltViewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    var extractSelectedOnly by rememberSaveable { mutableStateOf(false) }
    var pendingSingleExtractPath by rememberSaveable { mutableStateOf<String?>(null) }

    val extractTitle = stringResource(R.string.progress_title_extract)
    val addTitle = stringResource(R.string.progress_title_add)
    val deleteTitle = stringResource(R.string.progress_title_delete)

    BackHandler(
        enabled = uiState.previewState !is PreviewUiState.Hidden ||
            uiState.isSelectionMode ||
            uiState.selectedPaths.isNotEmpty() ||
            uiState.currentFolder.isNotEmpty(),
    ) {
        when {
            uiState.previewState !is PreviewUiState.Hidden -> viewModel.onClosePreview()
            uiState.isSelectionMode || uiState.selectedPaths.isNotEmpty() -> viewModel.exitSelectionMode()
            else -> viewModel.onNavigateUpFolder()
        }
    }

    val extractTreeLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree(),
    ) { treeUri ->
        val singlePath = pendingSingleExtractPath
        pendingSingleExtractPath = null
        if (treeUri != null) {
            if (singlePath != null) {
                viewModel.onExtractSingleEntry(
                    entryPath = singlePath,
                    destinationTreeUri = treeUri.toString(),
                    progressTitle = extractTitle,
                )
            } else {
                viewModel.onExtract(
                    destinationTreeUri = treeUri.toString(),
                    selectedOnly = extractSelectedOnly,
                    progressTitle = extractTitle,
                )
            }
        }
    }

    val addFilesLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments(),
    ) { uris ->
        if (uris.isNotEmpty()) {
            viewModel.onAddFilesToArchive(uris.map { it.toString() }, addTitle)
        }
    }

    LaunchedEffect(Unit) {
        viewModel.navigationEvents.collect { event ->
            when (event) {
                is DetailNavigationEvent.OpenProgress ->
                    onOpenProgress(event.operationId, event.operationTitle)
            }
        }
    }

    ArchiveDetailContent(
        uiState = uiState,
        onBackClick = {
            if (!viewModel.onNavigateUpFolder()) {
                onNavigateBack()
            }
        },
        onFolderClick = viewModel::onEnterFolder,
        onFilePreviewClick = viewModel::onPreviewEntry,
        onBreadcrumbClick = viewModel::onEnterFolder,
        onSearchQueryChange = viewModel::onSearchQueryChanged,
        onToggleSelection = viewModel::onToggleSelection,
        onSelectAll = viewModel::onSelectAllVisible,
        onClearSelection = viewModel::onClearSelection,
        onExtractAllClick = {
            pendingSingleExtractPath = null
            extractSelectedOnly = false
            extractTreeLauncher.launch(null)
        },
        onExtractSelectedClick = {
            pendingSingleExtractPath = null
            extractSelectedOnly = true
            extractTreeLauncher.launch(null)
        },
        onAddFilesClick = { addFilesLauncher.launch(arrayOf("*/*")) },
        onDeleteSelectedClick = { viewModel.onDeleteSelectedEntries(deleteTitle) },
        onRetryClick = { viewModel.loadArchive() },
        onUnlockWithPassword = { pwd -> viewModel.onSubmitPassword(pwd) },
        onDismissPassword = {
            val shouldNavigateBack = uiState.allEntries.isEmpty() && uiState.error == null
            viewModel.dismissPasswordPrompt()
            if (shouldNavigateBack) {
                onNavigateBack()
            }
        },
        onRetryPreview = viewModel::onRetryPreview,
        onExtractPreviewEntry = { entryPath ->
            pendingSingleExtractPath = entryPath
            extractTreeLauncher.launch(null)
        },
        onPreviewExternalHandoff = viewModel::onMarkPreviewExternalHandoff,
        onClosePreview = viewModel::onClosePreview,
        onEnterSelectionMode = viewModel::enterSelectionMode,
        onExitSelectionMode = viewModel::exitSelectionMode,
        onRequestBulkDelete = viewModel::onRequestBulkDelete,
        onDismissBulkDelete = viewModel::onDismissBulkDelete,
        onConfirmBulkDelete = { viewModel.onConfirmBulkDeleteSelected(deleteTitle) },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ArchiveDetailContent(
    uiState: ArchiveDetailUiState,
    onBackClick: () -> Unit,
    onFolderClick: (String) -> Unit,
    onFilePreviewClick: (DisplayArchiveNode) -> Unit,
    onBreadcrumbClick: (String) -> Unit,
    onSearchQueryChange: (String) -> Unit,
    onToggleSelection: (String) -> Unit,
    onSelectAll: () -> Unit,
    onClearSelection: () -> Unit,
    onExtractAllClick: () -> Unit,
    onExtractSelectedClick: () -> Unit,
    onAddFilesClick: () -> Unit,
    onDeleteSelectedClick: () -> Unit,
    onRetryClick: () -> Unit,
    onUnlockWithPassword: (CharArray) -> Unit,
    onDismissPassword: () -> Unit,
    onRetryPreview: () -> Unit = {},
    onExtractPreviewEntry: (String) -> Unit = {},
    onPreviewExternalHandoff: () -> Unit = {},
    onClosePreview: () -> Unit = {},
    onEnterSelectionMode: (String?) -> Unit = {},
    onExitSelectionMode: () -> Unit = {},
    onRequestBulkDelete: () -> Unit = {},
    onDismissBulkDelete: () -> Unit = {},
    onConfirmBulkDelete: () -> Unit = {},
) {
    val canModify = uiState.format?.canModifyEntries == true && !uiState.isReadOnlyHeaderEncrypted
    val selectionActive = uiState.isSelectionMode || uiState.selectedPaths.isNotEmpty()

    BackHandler(enabled = selectionActive && uiState.previewState is PreviewUiState.Hidden) {
        onExitSelectionMode()
    }

    if (uiState.isBulkDeleteDialogVisible) {
        ArchiveEntriesBulkDeleteDialog(
            archiveName = uiState.archiveName,
            selectedCount = uiState.selectedPaths.size,
            onConfirm = onConfirmBulkDelete,
            onDismiss = onDismissBulkDelete,
        )
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val layout = rememberAdaptiveLayout(maxWidth = maxWidth, maxHeight = maxHeight)

        Scaffold(
            modifier = Modifier.fillMaxSize(),
            contentWindowInsets = WindowInsets.navigationBars,
            topBar = {
                ArchiveDetailTopBar(
                    uiState = uiState,
                    selectionActive = selectionActive,
                    canModify = canModify,
                    layout = layout,
                    onBackClick = onBackClick,
                    onSelectAll = onSelectAll,
                    onEnterSelectionMode = { onEnterSelectionMode(null) },
                    onExitSelectionMode = onExitSelectionMode,
                    onAddFilesClick = onAddFilesClick,
                    onExtractAllClick = onExtractAllClick,
                )
            },
            bottomBar = {
                if (selectionActive) {
                    DetailSelectionActionBar(
                        hasSelection = uiState.selectedPaths.isNotEmpty(),
                        canModify = canModify,
                        layout = layout,
                        onExtractSelectedClick = onExtractSelectedClick,
                        onRequestBulkDelete = onRequestBulkDelete,
                    )
                }
            },
        ) { innerPadding ->
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
                contentAlignment = Alignment.TopCenter,
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .widthIn(max = layout.contentMaxWidth),
                ) {
                    when {
                        uiState.isLoading -> {
                            Box(
                                modifier = Modifier.fillMaxSize(),
                                contentAlignment = Alignment.Center,
                            ) {
                                Column(
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(12.dp),
                                ) {
                                    CircularProgressIndicator()
                                    Text(
                                        text = stringResource(R.string.archive_loading),
                                        style = MaterialTheme.typography.bodyMedium,
                                    )
                                }
                            }
                        }

                        uiState.error != null -> {
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .verticalScroll(rememberScrollState())
                                    .padding(
                                        horizontal = layout.horizontalPadding,
                                        vertical = if (layout.isShortViewport) 12.dp else 24.dp,
                                    ),
                                contentAlignment = Alignment.Center,
                            ) {
                                ArchiveErrorCard(
                                    error = uiState.error,
                                    onRetry = onRetryClick,
                                    modifier = Modifier.widthIn(max = layout.dialogMaxWidth),
                                )
                            }
                        }

                        else -> {
                            OutlinedTextField(
                                value = uiState.searchQuery,
                                onValueChange = onSearchQueryChange,
                                singleLine = true,
                                leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                                trailingIcon = {
                                    if (uiState.searchQuery.isNotEmpty()) {
                                        IconButton(
                                            onClick = { onSearchQueryChange("") },
                                            modifier = Modifier.minimumInteractiveComponentSize(),
                                        ) {
                                            Icon(
                                                Icons.Filled.Close,
                                                contentDescription = stringResource(R.string.action_clear_selection),
                                            )
                                        }
                                    }
                                },
                                placeholder = {
                                    Text(
                                        text = stringResource(R.string.label_search_entries),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(
                                        horizontal = layout.horizontalPadding,
                                        vertical = if (layout.isShortViewport) 4.dp else 8.dp,
                                    )
                                    .testTag("detail_search_input"),
                            )

                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = layout.horizontalPadding)
                                    .horizontalScroll(rememberScrollState()),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                AssistChip(
                                    onClick = { onBreadcrumbClick("") },
                                    label = { Text(stringResource(R.string.label_root_folder)) },
                                )
                                if (uiState.currentFolder.isNotEmpty()) {
                                    val segments = uiState.currentFolder.split('/')
                                    var cumulative = ""
                                    segments.forEach { seg ->
                                        cumulative = if (cumulative.isEmpty()) seg else "$cumulative/$seg"
                                        val target = cumulative
                                        Icon(
                                            imageVector = Icons.Filled.ChevronRight,
                                            contentDescription = null,
                                            modifier = Modifier.size(18.dp),
                                        )
                                        AssistChip(
                                            onClick = { onBreadcrumbClick(target) },
                                            label = { Text(seg) },
                                        )
                                    }
                                }
                            }

                            if (uiState.isReadOnlyHeaderEncrypted) {
                                HeaderEncryptedReadOnlyBanner(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(
                                            horizontal = layout.horizontalPadding,
                                            vertical = if (layout.isShortViewport) 4.dp else 8.dp,
                                        ),
                                )
                            }

                            if (uiState.visibleNodes.isEmpty()) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .padding(horizontal = layout.horizontalPadding),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(
                                        text = if (uiState.searchQuery.isNotBlank()) {
                                            stringResource(R.string.archive_no_search_results)
                                        } else {
                                            stringResource(R.string.archive_empty_folder)
                                        },
                                        style = MaterialTheme.typography.bodyLarge,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            } else {
                                LazyColumn(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .testTag("detail_entry_list"),
                                    contentPadding = PaddingValues(
                                        horizontal = layout.horizontalPadding,
                                        vertical = if (layout.isShortViewport) 8.dp else 16.dp,
                                    ),
                                    verticalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    items(uiState.visibleNodes, key = { it.fullPath }) { node ->
                                        val isSelected = node.fullPath in uiState.selectedPaths
                                        ArchiveEntryRow(
                                            node = node,
                                            isSelectionMode = selectionActive,
                                            selected = isSelected,
                                            layout = layout,
                                            onOpenOrPreview = {
                                                if (node.isDirectory) {
                                                    onFolderClick(node.fullPath)
                                                } else {
                                                    onFilePreviewClick(node)
                                                }
                                            },
                                            onToggleSelection = { onToggleSelection(node.fullPath) },
                                            onEnterSelectionWithItem = { onEnterSelectionMode(node.fullPath) },
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (uiState.needsPassword) {
        PasswordPromptDialog(
            archiveName = uiState.archiveName,
            isInvalidPassword = uiState.passwordError,
            isVerifying = uiState.isVerifyingPassword,
            purpose = uiState.passwordPromptPurpose,
            onConfirm = onUnlockWithPassword,
            onDismiss = onDismissPassword,
        )
    }

    ArchivePreviewDialog(
        previewState = uiState.previewState,
        onRetry = onRetryPreview,
        onExtractEntry = onExtractPreviewEntry,
        onExternalHandoff = onPreviewExternalHandoff,
        onClose = onClosePreview,
    )
}
