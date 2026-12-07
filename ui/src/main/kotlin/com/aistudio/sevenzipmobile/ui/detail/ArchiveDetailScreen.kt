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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ArchiveDetailTopBar(
    uiState: ArchiveDetailUiState,
    selectionActive: Boolean,
    canModify: Boolean,
    layout: AdaptiveLayoutMetrics,
    onBackClick: () -> Unit,
    onSelectAll: () -> Unit,
    onEnterSelectionMode: () -> Unit,
    onExitSelectionMode: () -> Unit,
    onAddFilesClick: () -> Unit,
    onExtractAllClick: () -> Unit,
) {
    if (selectionActive) {
        TopAppBar(
            expandedHeight = layout.topBarHeight(hasSubtitle = false),
            modifier = Modifier.testTag("detail_contextual_topbar"),
            navigationIcon = {
                IconButton(
                    onClick = onExitSelectionMode,
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("detail_selection_close"),
                ) {
                    Icon(
                        imageVector = Icons.Filled.Close,
                        contentDescription = stringResource(R.string.cd_exit_selection_mode),
                    )
                }
            },
            title = {
                Text(
                    text = stringResource(
                        R.string.selection_count_label,
                        uiState.selectedPaths.size,
                    ),
                    style = MaterialTheme.typography.titleLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.testTag("detail_selection_count"),
                )
            },
            actions = {
                IconButton(
                    onClick = onSelectAll,
                    enabled = uiState.visibleNodes.isNotEmpty(),
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("detail_select_all_button"),
                ) {
                    Icon(
                        imageVector = Icons.Filled.SelectAll,
                        contentDescription = stringResource(R.string.action_select_all),
                    )
                }
            },
            colors = TopAppBarDefaults.topAppBarColors(
                containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            ),
        )
    } else {
        TopAppBar(
            expandedHeight = layout.topBarHeight(hasSubtitle = uiState.format != null),
            navigationIcon = {
                IconButton(
                    onClick = onBackClick,
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("detail_back_button"),
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = stringResource(R.string.action_back),
                    )
                }
            },
            title = {
                Column {
                    Text(
                        text = uiState.archiveName,
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    val fmt = uiState.format
                    if (fmt != null) {
                        Text(
                            text = "${fmt.displayName} • " + if (fmt.canWrite && !uiState.isReadOnlyHeaderEncrypted) {
                                stringResource(R.string.badge_read_write)
                            } else {
                                stringResource(R.string.badge_read_only)
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.testTag("detail_format_badge"),
                        )
                    }
                }
            },
            actions = {
                if (!uiState.isLoading && uiState.error == null && uiState.visibleNodes.isNotEmpty()) {
                    if (layout.compactTopBarActions) {
                        IconButton(
                            onClick = onEnterSelectionMode,
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("detail_select_mode_button"),
                        ) {
                            Icon(
                                imageVector = Icons.Filled.SelectAll,
                                contentDescription = stringResource(R.string.cd_enter_selection_mode),
                            )
                        }
                    } else {
                        TextButton(
                            onClick = onEnterSelectionMode,
                            contentPadding = PaddingValues(horizontal = 8.dp),
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("detail_select_mode_button"),
                        ) {
                            Text(
                                text = stringResource(R.string.action_select),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
                if (canModify) {
                    IconButton(
                        onClick = onAddFilesClick,
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("detail_add_files_button"),
                    ) {
                        Icon(
                            imageVector = Icons.Filled.NoteAdd,
                            contentDescription = stringResource(R.string.action_add_files),
                        )
                    }
                }
                IconButton(
                    onClick = onExtractAllClick,
                    enabled = !uiState.isLoading && uiState.error == null,
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("detail_extract_all_button"),
                ) {
                    Icon(
                        imageVector = Icons.Filled.Unarchive,
                        contentDescription = stringResource(R.string.action_extract_all),
                    )
                }
            },
        )
    }
}

@Composable
private fun HeaderEncryptedReadOnlyBanner(
    modifier: Modifier = Modifier,
) {
    Surface(
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.secondaryContainer,
        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
        modifier = modifier.testTag("detail_header_encrypted_readonly_banner"),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.Top,
        ) {
            Icon(
                imageVector = Icons.Filled.Lock,
                contentDescription = stringResource(R.string.cd_encrypted_badge),
                modifier = Modifier
                    .padding(top = 2.dp)
                    .size(20.dp),
            )
            Text(
                text = stringResource(R.string.detail_7z_header_encrypted_readonly_notice),
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }
}

@Composable
private fun DetailSelectionActionBar(
    hasSelection: Boolean,
    canModify: Boolean,
    layout: AdaptiveLayoutMetrics,
    onExtractSelectedClick: () -> Unit,
    onRequestBulkDelete: () -> Unit,
) {
    val fontScale = LocalDensity.current.fontScale
    Surface(
        tonalElevation = 3.dp,
        shadowElevation = 4.dp,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("detail_bulk_action_bar"),
    ) {
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = layout.horizontalPadding, vertical = 10.dp),
            contentAlignment = Alignment.Center,
        ) {
            val effectiveWidth = minOf(maxWidth, layout.contentMaxWidth)
            val stackVertically = canModify && (
                effectiveWidth < 300.dp ||
                    (effectiveWidth < 350.dp && fontScale >= 1.35f) ||
                    fontScale >= 1.6f
                )
            val showIcons = !canModify || stackVertically || (effectiveWidth >= 340.dp && fontScale < 1.3f)
            val buttonContentPadding = if (showIcons) {
                PaddingValues(horizontal = 14.dp, vertical = 10.dp)
            } else {
                PaddingValues(horizontal = 10.dp, vertical = 10.dp)
            }
            val buttonMaxLines = if (stackVertically && fontScale >= 1.6f) 2 else 1

            if (stackVertically) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .widthIn(max = layout.contentMaxWidth),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    ExtractSelectedButton(
                        enabled = hasSelection,
                        showIcon = showIcons,
                        maxLines = buttonMaxLines,
                        contentPadding = buttonContentPadding,
                        onClick = onExtractSelectedClick,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    DeleteSelectedButton(
                        enabled = hasSelection,
                        showIcon = showIcons,
                        maxLines = buttonMaxLines,
                        contentPadding = buttonContentPadding,
                        onClick = onRequestBulkDelete,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            } else {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .widthIn(max = layout.contentMaxWidth),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    ExtractSelectedButton(
                        enabled = hasSelection,
                        showIcon = showIcons,
                        maxLines = 1,
                        contentPadding = buttonContentPadding,
                        onClick = onExtractSelectedClick,
                        modifier = Modifier.weight(1f),
                    )
                    if (canModify) {
                        DeleteSelectedButton(
                            enabled = hasSelection,
                            showIcon = showIcons,
                            maxLines = 1,
                            contentPadding = buttonContentPadding,
                            onClick = onRequestBulkDelete,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ExtractSelectedButton(
    enabled: Boolean,
    showIcon: Boolean,
    maxLines: Int,
    contentPadding: PaddingValues,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Button(
        onClick = onClick,
        enabled = enabled,
        contentPadding = contentPadding,
        modifier = modifier
            .defaultMinSize(minHeight = 44.dp)
            .minimumInteractiveComponentSize()
            .testTag("detail_extract_selected_button"),
    ) {
        if (showIcon) {
            Icon(
                imageVector = Icons.Filled.Unarchive,
                contentDescription = null,
                modifier = Modifier.size(18.dp),
            )
            Spacer(Modifier.width(6.dp))
        }
        Text(
            text = stringResource(R.string.action_extract_selected),
            maxLines = maxLines,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun DeleteSelectedButton(
    enabled: Boolean,
    showIcon: Boolean,
    maxLines: Int,
    contentPadding: PaddingValues,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    FilledTonalButton(
        onClick = onClick,
        enabled = enabled,
        contentPadding = contentPadding,
        colors = ButtonDefaults.filledTonalButtonColors(
            containerColor = MaterialTheme.colorScheme.errorContainer,
            contentColor = MaterialTheme.colorScheme.onErrorContainer,
        ),
        modifier = modifier
            .defaultMinSize(minHeight = 44.dp)
            .minimumInteractiveComponentSize()
            .testTag("detail_delete_selected_button"),
    ) {
        if (showIcon) {
            Icon(
                imageVector = Icons.Filled.Delete,
                contentDescription = null,
                modifier = Modifier.size(18.dp),
            )
            Spacer(Modifier.width(6.dp))
        }
        Text(
            text = stringResource(R.string.action_delete_selected),
            maxLines = maxLines,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ArchiveEntryRow(
    node: DisplayArchiveNode,
    isSelectionMode: Boolean,
    selected: Boolean,
    layout: AdaptiveLayoutMetrics,
    onOpenOrPreview: () -> Unit,
    onToggleSelection: () -> Unit,
    onEnterSelectionWithItem: () -> Unit,
) {
    val checkboxCd = stringResource(R.string.cd_select_entry_checkbox)

    OutlinedCard(
        colors = CardDefaults.outlinedCardColors(
            containerColor = if (selected) {
                MaterialTheme.colorScheme.secondaryContainer
            } else {
                MaterialTheme.colorScheme.surface
            },
        ),
        modifier = Modifier
            .fillMaxWidth()
            .combinedClickable(
                onClick = {
                    if (isSelectionMode) {
                        onToggleSelection()
                    } else {
                        onOpenOrPreview()
                    }
                },
                onLongClick = {
                    if (isSelectionMode) {
                        onToggleSelection()
                    } else {
                        onEnterSelectionWithItem()
                    }
                },
            )
            .testTag("archive_entry_row"),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            AnimatedVisibility(visible = isSelectionMode) {
                Checkbox(
                    checked = selected,
                    onCheckedChange = { onToggleSelection() },
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .padding(end = 4.dp)
                        .semantics { contentDescription = checkboxCd }
                        .testTag("entry_checkbox"),
                )
            }
            Surface(
                shape = MaterialTheme.shapes.small,
                color = if (node.isDirectory) {
                    MaterialTheme.colorScheme.secondaryContainer
                } else {
                    MaterialTheme.colorScheme.surfaceContainerHighest
                },
                modifier = Modifier.size(40.dp),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = if (node.isDirectory) {
                            Icons.Filled.Folder
                        } else {
                            Icons.Filled.Description
                        },
                        contentDescription = stringResource(R.string.cd_entry_icon),
                        tint = if (node.isDirectory) {
                            MaterialTheme.colorScheme.onSecondaryContainer
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                    )
                }
            }
            Spacer(Modifier.width(if (layout.isNarrowWidth) 10.dp else 12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = node.name,
                    style = MaterialTheme.typography.bodyLarge,
                    maxLines = layout.itemTitleMaxLines,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(2.dp))
                val sizeLabel = if (node.isDirectory) {
                    stringResource(R.string.badge_folder)
                } else {
                    formatByteSize(node.uncompressedSize)
                }
                val dateLabel = formatTimestamp(node.lastModifiedMillis)
                Text(
                    text = "$sizeLabel • $dateLabel",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = layout.itemSubtitleMaxLines,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (node.isEncrypted) {
                Spacer(Modifier.width(6.dp))
                Icon(
                    imageVector = Icons.Filled.Lock,
                    contentDescription = stringResource(R.string.cd_encrypted_badge),
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(18.dp),
                )
            }
        }
    }
}

@Composable
private fun ArchiveEntriesBulkDeleteDialog(
    archiveName: String,
    selectedCount: Int,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag("detail_bulk_delete_dialog"),
        icon = {
            Icon(
                imageVector = Icons.Filled.Delete,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.error,
            )
        },
        title = { Text(stringResource(R.string.bulk_delete_entries_title)) },
        text = {
            Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                Text(
                    text = stringResource(R.string.bulk_delete_entries_message, selectedCount, archiveName),
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
        },
        confirmButton = {
            Button(
                onClick = onConfirm,
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.error,
                    contentColor = MaterialTheme.colorScheme.onError,
                ),
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .testTag("detail_bulk_delete_confirm"),
            ) {
                Text(stringResource(R.string.action_confirm_delete))
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .testTag("detail_bulk_delete_cancel"),
            ) {
                Text(stringResource(R.string.action_cancel))
            }
        },
    )
}
