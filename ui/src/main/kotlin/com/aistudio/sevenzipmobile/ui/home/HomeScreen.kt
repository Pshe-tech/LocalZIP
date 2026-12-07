package com.aistudio.sevenzipmobile.ui.home

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.SearchOff
import androidx.compose.material.icons.filled.SelectAll
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Unarchive
import androidx.compose.material.icons.outlined.Inventory2
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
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
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.aistudio.sevenzipmobile.domain.model.ArchiveFormat
import com.aistudio.sevenzipmobile.domain.model.ArchiveMetadata
import com.aistudio.sevenzipmobile.ui.R
import com.aistudio.sevenzipmobile.ui.common.AdaptiveLayoutMetrics
import com.aistudio.sevenzipmobile.ui.common.formatByteSize
import com.aistudio.sevenzipmobile.ui.common.formatTimestamp
import com.aistudio.sevenzipmobile.ui.common.rememberAdaptiveLayout
import com.aistudio.sevenzipmobile.ui.components.ArchiveErrorDialog
import com.aistudio.sevenzipmobile.ui.components.PasswordPromptDialog
import com.aistudio.sevenzipmobile.ui.components.PasswordPromptPurpose

@Composable
fun HomeRouteScreen(
    onOpenArchiveDetail: (uriString: String, displayName: String) -> Unit,
    onOpenProgress: (operationId: String, title: String) -> Unit,
    externalArchiveUri: String? = null,
    onExternalArchiveConsumed: () -> Unit = {},
    viewModel: HomeViewModel = hiltViewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()

    val extractTitle = stringResource(R.string.progress_title_extract)
    val createTitle = stringResource(R.string.progress_title_create)

    val openArchiveLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) {
            viewModel.onArchiveFilePicked(uri.toString())
        }
    }

    val extractTreeLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree(),
    ) { treeUri ->
        if (treeUri != null) {
            viewModel.onExtractDestinationPicked(treeUri.toString(), extractTitle)
        } else {
            viewModel.onClearPendingExtract()
        }
    }

    val pickFilesForCreateLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments(),
    ) { uris ->
        if (uris.isNotEmpty()) {
            viewModel.onCreateSourcesPicked(uris.map { it.toString() }, isTree = false)
        }
    }

    val pickSingleFileForCreateLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) {
            viewModel.onCreateSourcesPicked(listOf(uri.toString()), isTree = false)
        }
    }

    val pickFolderForCreateLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree(),
    ) { treeUri ->
        if (treeUri != null) {
            viewModel.onCreateSourcesPicked(listOf(treeUri.toString()), isTree = true)
        }
    }

    val createDocumentLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("*/*"),
    ) { destUri ->
        if (destUri != null) {
            viewModel.onCreateDestinationPicked(
                destinationUri = destUri.toString(),
                progressTitle = createTitle,
            )
        } else {
            viewModel.onCancelPendingCreateArchive()
        }
    }

    LaunchedEffect(externalArchiveUri) {
        if (!externalArchiveUri.isNullOrBlank()) {
            onExternalArchiveConsumed()
            viewModel.onArchiveFilePicked(externalArchiveUri)
        }
    }

    LaunchedEffect(Unit) {
        viewModel.navigationEvents.collect { event ->
            when (event) {
                is HomeNavigationEvent.OpenArchiveDetail ->
                    onOpenArchiveDetail(event.uriString, event.displayName)
                is HomeNavigationEvent.OpenProgress ->
                    onOpenProgress(event.operationId, event.operationTitle)
            }
        }
    }

    HomeScreenContent(
        uiState = uiState,
        onOpenArchiveClick = { openArchiveLauncher.launch(arrayOf("*/*")) },
        onCreateArchiveClick = viewModel::onOpenCreateSheet,
        onArchiveCardClick = viewModel::onOpenArchiveDetails,
        onExtractArchiveClick = { metadata ->
            viewModel.onPrepareExtract(metadata)
            extractTreeLauncher.launch(null)
        },
        onRemoveRecentClick = viewModel::onRemoveRecent,
        onDismissError = viewModel::dismissErrorDialog,
        onSearchQueryChange = viewModel::onSearchQueryChanged,
        onFormatFilterSelect = viewModel::onFormatFilterSelected,
        onClearFilters = viewModel::onClearSearchFilters,
        onEnterSelectionMode = viewModel::enterSelectionMode,
        onExitSelectionMode = viewModel::exitSelectionMode,
        onToggleArchiveSelection = viewModel::onToggleArchiveSelection,
        onSelectAllVisibleClick = viewModel::onSelectAllVisibleArchives,
        onRequestBulkDelete = viewModel::onRequestBulkDelete,
        onDismissBulkDelete = viewModel::onDismissBulkDelete,
        onConfirmBulkDelete = viewModel::onConfirmBulkDelete,
        onSubmitExtractPassword = viewModel::onSubmitExtractPassword,
        onDismissExtractPassword = viewModel::onDismissExtractPassword,
    )

    if (uiState.isCreateSheetVisible) {
        CreateArchiveBottomSheet(
            sources = uiState.createSources,
            selectedFormat = uiState.selectedCreateFormat,
            archiveName = uiState.createArchiveName,
            onFormatSelected = viewModel::onCreateFormatChanged,
            onArchiveNameChanged = viewModel::onCreateArchiveNameChanged,
            onPickFilesClick = {
                if (uiState.selectedCreateFormat.isMultiFileContainer) {
                    pickFilesForCreateLauncher.launch(arrayOf("*/*"))
                } else {
                    pickSingleFileForCreateLauncher.launch(arrayOf("*/*"))
                }
            },
            onPickFolderClick = { pickFolderForCreateLauncher.launch(null) },
            onRemoveSource = viewModel::onRemoveCreateSource,
            onConfirmCreate = { pwd ->
                viewModel.onPrepareCreateArchive(pwd)
                createDocumentLauncher.launch(uiState.createArchiveName)
            },
            onDismiss = viewModel::onDismissCreateSheet,
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreenContent(
    uiState: HomeUiState,
    onOpenArchiveClick: () -> Unit,
    onCreateArchiveClick: () -> Unit,
    onArchiveCardClick: (ArchiveMetadata) -> Unit,
    onExtractArchiveClick: (ArchiveMetadata) -> Unit,
    onRemoveRecentClick: (String) -> Unit,
    onDismissError: () -> Unit,
    onSearchQueryChange: (String) -> Unit = {},
    onFormatFilterSelect: (ArchiveFormat?) -> Unit = {},
    onClearFilters: () -> Unit = {},
    onEnterSelectionMode: (String?) -> Unit = {},
    onExitSelectionMode: () -> Unit = {},
    onToggleArchiveSelection: (String) -> Unit = {},
    onSelectAllVisibleClick: () -> Unit = {},
    onRequestBulkDelete: () -> Unit = {},
    onDismissBulkDelete: () -> Unit = {},
    onConfirmBulkDelete: (Boolean) -> Unit = {},
    onSubmitExtractPassword: (CharArray) -> Unit = {},
    onDismissExtractPassword: () -> Unit = {},
) {
    BackHandler(enabled = uiState.isSelectionMode) {
        onExitSelectionMode()
    }

    val activeError = uiState.activeError
    if (activeError != null) {
        ArchiveErrorDialog(
            error = activeError,
            primaryActionLabel = if (uiState.isCreateSheetVisible) {
                stringResource(R.string.action_retry)
            } else {
                stringResource(R.string.action_choose_another_file)
            },
            onPrimaryAction = {
                onDismissError()
                if (!uiState.isCreateSheetVisible) {
                    onOpenArchiveClick()
                }
            },
            onDismiss = onDismissError,
        )
    }

    val pendingExtract = uiState.pendingExtractArchive
    if (uiState.needsExtractPassword && pendingExtract != null) {
        PasswordPromptDialog(
            archiveName = pendingExtract.displayName,
            isInvalidPassword = uiState.extractPasswordError,
            isVerifying = uiState.isVerifyingExtractPassword,
            purpose = PasswordPromptPurpose.Extract(selectedCount = null),
            onConfirm = onSubmitExtractPassword,
            onDismiss = onDismissExtractPassword,
        )
    }

    if (uiState.isBulkDeleteDialogVisible) {
        HomeBulkDeleteDialog(
            selectedCount = uiState.selectedArchiveUris.size,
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
                HomeTopBar(
                    uiState = uiState,
                    layout = layout,
                    onEnterSelectionMode = { onEnterSelectionMode(null) },
                    onExitSelectionMode = onExitSelectionMode,
                    onSelectAllVisibleClick = onSelectAllVisibleClick,
                )
            },
            bottomBar = {
                if (uiState.isSelectionMode) {
                    HomeSelectionBottomBar(
                        selectedCount = uiState.selectedArchiveUris.size,
                        layout = layout,
                        onRequestBulkDelete = onRequestBulkDelete,
                    )
                }
            },
            floatingActionButton = {
                if (!uiState.isSelectionMode) {
                    ExtendedFloatingActionButton(
                        onClick = onCreateArchiveClick,
                        icon = {
                            Icon(
                                imageVector = Icons.Filled.Add,
                                contentDescription = stringResource(R.string.cd_create_fab),
                            )
                        },
                        text = {
                            Text(
                                text = stringResource(R.string.action_create_archive),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        },
                        modifier = Modifier
                            .widthIn(max = (layout.windowWidth - 32.dp).coerceAtLeast(140.dp))
                            .testTag("create_archive_fab"),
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
                    if (uiState.isLoading) {
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    }

                    HomePinnedSearchHeader(
                        searchQuery = uiState.searchQuery,
                        selectedFormat = uiState.selectedFormatFilter,
                        layout = layout,
                        onSearchQueryChange = onSearchQueryChange,
                        onFormatFilterSelect = onFormatFilterSelect,
                    )

                    LazyColumn(
                        modifier = Modifier
                            .fillMaxSize()
                            .testTag("home_archive_list"),
                        contentPadding = PaddingValues(
                            start = layout.horizontalPadding,
                            end = layout.horizontalPadding,
                            top = if (layout.isShortViewport) 6.dp else 10.dp,
                            bottom = if (uiState.isSelectionMode) 24.dp else layout.fabBottomPadding,
                        ),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        item(key = "quick_actions") {
                            Button(
                                onClick = onOpenArchiveClick,
                                shape = MaterialTheme.shapes.large,
                                contentPadding = PaddingValues(
                                    horizontal = if (layout.isNarrowWidth) 16.dp else 20.dp,
                                    vertical = if (layout.isShortViewport) 10.dp else 14.dp,
                                ),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .defaultMinSize(minHeight = 54.dp)
                                    .minimumInteractiveComponentSize()
                                    .testTag("open_archive_button"),
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.FolderOpen,
                                    contentDescription = stringResource(R.string.cd_open_archive_button),
                                    modifier = Modifier.size(22.dp),
                                )
                                Spacer(Modifier.width(10.dp))
                                Text(
                                    text = stringResource(R.string.action_open_archive),
                                    style = MaterialTheme.typography.titleMedium,
                                    maxLines = layout.itemTitleMaxLines,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }

                        item(key = "recent_header") {
                            val headerText = if (uiState.hasActiveFilters && uiState.allRecentArchives.isNotEmpty()) {
                                stringResource(
                                    R.string.section_recent_archives_filtered,
                                    uiState.recentArchives.size,
                                    uiState.allRecentArchives.size,
                                )
                            } else {
                                stringResource(R.string.section_recent_archives)
                            }
                            Text(
                                text = headerText,
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }

                        when {
                            uiState.recentArchives.isEmpty() && !uiState.hasActiveFilters -> {
                                item(key = "empty_state") {
                                    HomeEmptyStateCard()
                                }
                            }
                            uiState.recentArchives.isEmpty() && uiState.hasActiveFilters -> {
                                item(key = "filtered_empty_state") {
                                    HomeFilteredEmptyCard(onClearFilters = onClearFilters)
                                }
                            }
                            else -> {
                                items(
                                    items = uiState.recentArchives,
                                    key = { it.uriString },
                                ) { archive ->
                                    RecentArchiveCard(
                                        metadata = archive,
                                        isSelectionMode = uiState.isSelectionMode,
                                        selected = archive.uriString in uiState.selectedArchiveUris,
                                        layout = layout,
                                        onOpenClick = { onArchiveCardClick(archive) },
                                        onExtractClick = { onExtractArchiveClick(archive) },
                                        onRemoveClick = { onRemoveRecentClick(archive.uriString) },
                                        onToggleSelection = { onToggleArchiveSelection(archive.uriString) },
                                        onLongClick = { onEnterSelectionMode(archive.uriString) },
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
