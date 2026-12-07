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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun HomeTopBar(
    uiState: HomeUiState,
    layout: AdaptiveLayoutMetrics,
    onEnterSelectionMode: () -> Unit,
    onExitSelectionMode: () -> Unit,
    onSelectAllVisibleClick: () -> Unit,
) {
    if (uiState.isSelectionMode) {
        TopAppBar(
            expandedHeight = layout.topBarHeight(hasSubtitle = false),
            modifier = Modifier.testTag("home_contextual_topbar"),
            navigationIcon = {
                IconButton(
                    onClick = onExitSelectionMode,
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("home_selection_close"),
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
                        uiState.selectedArchiveUris.size,
                    ),
                    style = MaterialTheme.typography.titleLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.testTag("home_selection_count"),
                )
            },
            actions = {
                IconButton(
                    onClick = onSelectAllVisibleClick,
                    enabled = uiState.recentArchives.isNotEmpty(),
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("home_select_all_button"),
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
            expandedHeight = layout.topBarHeight(hasSubtitle = true),
            title = {
                Column {
                    Text(
                        text = stringResource(R.string.ui_title_home),
                        style = MaterialTheme.typography.titleLarge,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Shield,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(14.dp),
                        )
                        Text(
                            text = stringResource(R.string.ui_subtitle_home),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            },
            actions = {
                if (uiState.allRecentArchives.isNotEmpty()) {
                    if (layout.compactTopBarActions) {
                        IconButton(
                            onClick = onEnterSelectionMode,
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("home_select_mode_button"),
                        ) {
                            Icon(
                                imageVector = Icons.Filled.SelectAll,
                                contentDescription = stringResource(R.string.cd_enter_selection_mode),
                            )
                        }
                    } else {
                        TextButton(
                            onClick = onEnterSelectionMode,
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("home_select_mode_button"),
                        ) {
                            Icon(
                                imageVector = Icons.Filled.SelectAll,
                                contentDescription = stringResource(R.string.cd_enter_selection_mode),
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = stringResource(R.string.action_select),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            },
            colors = TopAppBarDefaults.topAppBarColors(
                containerColor = MaterialTheme.colorScheme.background,
            ),
        )
    }
}

@Composable
private fun HomeSelectionBottomBar(
    selectedCount: Int,
    layout: AdaptiveLayoutMetrics,
    onRequestBulkDelete: () -> Unit,
) {
    Surface(
        tonalElevation = 3.dp,
        shadowElevation = 4.dp,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("home_bulk_delete_bar"),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = layout.horizontalPadding, vertical = 10.dp),
            contentAlignment = Alignment.Center,
        ) {
            Button(
                onClick = onRequestBulkDelete,
                enabled = selectedCount > 0,
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.error,
                    contentColor = MaterialTheme.colorScheme.onError,
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = layout.contentMaxWidth)
                    .defaultMinSize(minHeight = 46.dp)
                    .minimumInteractiveComponentSize()
                    .testTag("home_bulk_delete_button"),
            ) {
                Icon(Icons.Filled.Delete, contentDescription = null)
                Spacer(Modifier.width(8.dp))
                Text(
                    text = stringResource(
                        R.string.action_delete_selected_home,
                        selectedCount,
                    ),
                    maxLines = layout.itemTitleMaxLines,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun HomePinnedSearchHeader(
    searchQuery: String,
    selectedFormat: ArchiveFormat?,
    layout: AdaptiveLayoutMetrics,
    onSearchQueryChange: (String) -> Unit,
    onFormatFilterSelect: (ArchiveFormat?) -> Unit,
) {
    val focusManager = LocalFocusManager.current
    Surface(
        color = MaterialTheme.colorScheme.background,
        tonalElevation = 0.dp,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(
                    top = if (layout.isShortViewport) 2.dp else 4.dp,
                    bottom = if (layout.isShortViewport) 4.dp else 8.dp,
                ),
            verticalArrangement = Arrangement.spacedBy(if (layout.isShortViewport) 4.dp else 8.dp),
        ) {
            OutlinedTextField(
                value = searchQuery,
                onValueChange = onSearchQueryChange,
                singleLine = true,
                shape = RoundedCornerShape(28.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                    unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                    unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant,
                ),
                leadingIcon = {
                    Icon(
                        imageVector = Icons.Filled.Search,
                        contentDescription = stringResource(R.string.cd_search_archives),
                    )
                },
                trailingIcon = {
                    if (searchQuery.isNotEmpty()) {
                        IconButton(
                            onClick = { onSearchQueryChange("") },
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("home_search_clear"),
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Close,
                                contentDescription = stringResource(R.string.cd_clear_search),
                            )
                        }
                    }
                },
                placeholder = {
                    Text(
                        text = stringResource(R.string.home_search_placeholder),
                        style = MaterialTheme.typography.bodyMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { focusManager.clearFocus() }),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = layout.horizontalPadding)
                    .testTag("home_search_input"),
            )

            LazyRow(
                contentPadding = PaddingValues(horizontal = layout.horizontalPadding),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.testTag("home_format_filter_row"),
            ) {
                item(key = "ALL") {
                    val isSelected = selectedFormat == null
                    FilterChip(
                        selected = isSelected,
                        onClick = { onFormatFilterSelect(null) },
                        leadingIcon = if (isSelected) {
                            {
                                Icon(
                                    imageVector = Icons.Filled.Check,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp),
                                )
                            }
                        } else {
                            null
                        },
                        label = { Text(stringResource(R.string.home_filter_all)) },
                        modifier = Modifier.testTag("home_format_chip_ALL"),
                    )
                }
                items(ArchiveFormat.entries, key = { it.name }) { fmt ->
                    val isSelected = selectedFormat == fmt
                    FilterChip(
                        selected = isSelected,
                        onClick = { onFormatFilterSelect(fmt) },
                        leadingIcon = if (isSelected) {
                            {
                                Icon(
                                    imageVector = Icons.Filled.Check,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp),
                                )
                            }
                        } else {
                            null
                        },
                        label = {
                            Text(
                                text = if (fmt.canWrite) {
                                    "${fmt.displayName} • R/W"
                                } else {
                                    "${fmt.displayName} • R"
                                },
                                style = MaterialTheme.typography.labelMedium,
                            )
                        },
                        modifier = Modifier.testTag("home_format_chip_${fmt.name}"),
                    )
                }
            }
        }
    }
}

@Composable
private fun HomeFilteredEmptyCard(
    onClearFilters: () -> Unit,
) {
    OutlinedCard(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("home_search_empty_state"),
        colors = CardDefaults.outlinedCardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        ),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Icon(
                imageVector = Icons.Filled.SearchOff,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(40.dp),
            )
            Text(
                text = stringResource(R.string.home_search_empty_title),
                style = MaterialTheme.typography.titleMedium,
                textAlign = TextAlign.Center,
            )
            Text(
                text = stringResource(R.string.home_search_empty_subtitle),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
            FilledTonalButton(
                onClick = onClearFilters,
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .testTag("home_clear_filters_button"),
            ) {
                Text(stringResource(R.string.action_clear_filters))
            }
        }
    }
}

@Composable
private fun HomeEmptyStateCard() {
    OutlinedCard(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("home_empty_state"),
        colors = CardDefaults.outlinedCardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        ),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Surface(
                shape = MaterialTheme.shapes.medium,
                color = MaterialTheme.colorScheme.primaryContainer,
                modifier = Modifier.size(44.dp),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = Icons.Outlined.Inventory2,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.size(22.dp),
                    )
                }
            }
            Spacer(Modifier.height(2.dp))
            Text(
                text = stringResource(R.string.home_empty_title),
                style = MaterialTheme.typography.titleMedium,
                textAlign = TextAlign.Center,
            )
            Text(
                text = stringResource(R.string.home_empty_subtitle),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun RecentArchiveCard(
    metadata: ArchiveMetadata,
    isSelectionMode: Boolean,
    selected: Boolean,
    layout: AdaptiveLayoutMetrics,
    onOpenClick: () -> Unit,
    onExtractClick: () -> Unit,
    onRemoveClick: () -> Unit,
    onToggleSelection: () -> Unit,
    onLongClick: () -> Unit,
) {
    var menuExpanded by remember { mutableStateOf(false) }
    val checkboxCd = stringResource(R.string.cd_select_archive_checkbox)

    ElevatedCard(
        colors = CardDefaults.elevatedCardColors(
            containerColor = if (selected) {
                MaterialTheme.colorScheme.secondaryContainer
            } else {
                MaterialTheme.colorScheme.surfaceContainerLow
            },
        ),
        modifier = Modifier
            .fillMaxWidth()
            .combinedClickable(
                onClick = {
                    if (isSelectionMode) {
                        onToggleSelection()
                    } else {
                        onOpenClick()
                    }
                },
                onLongClick = {
                    if (isSelectionMode) {
                        onToggleSelection()
                    } else {
                        onLongClick()
                    }
                },
            )
            .testTag("recent_archive_card"),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(
                    start = if (layout.isNarrowWidth) 12.dp else 16.dp,
                    top = 12.dp,
                    bottom = 12.dp,
                    end = 4.dp,
                ),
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
                        .testTag("recent_archive_checkbox"),
                )
            }
            Surface(
                shape = MaterialTheme.shapes.medium,
                color = if (metadata.format.canWrite) {
                    MaterialTheme.colorScheme.primaryContainer
                } else {
                    MaterialTheme.colorScheme.tertiaryContainer
                },
                modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp),
            ) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 4.dp),
                ) {
                    Text(
                        text = metadata.format.displayName,
                        style = MaterialTheme.typography.labelMedium,
                        maxLines = 1,
                        softWrap = false,
                        color = if (metadata.format.canWrite) {
                            MaterialTheme.colorScheme.onPrimaryContainer
                        } else {
                            MaterialTheme.colorScheme.onTertiaryContainer
                        },
                    )
                }
            }
            Spacer(Modifier.width(if (layout.isNarrowWidth) 10.dp else 14.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = metadata.displayName,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = layout.itemTitleMaxLines,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = "${formatByteSize(metadata.sizeBytes)} • ${formatTimestamp(metadata.lastOpenedMillis)}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = layout.itemSubtitleMaxLines,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            AnimatedVisibility(visible = !isSelectionMode) {
                Box {
                    IconButton(
                        onClick = { menuExpanded = true },
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("recent_archive_menu_button"),
                    ) {
                        Icon(
                            imageVector = Icons.Filled.MoreVert,
                            contentDescription = stringResource(R.string.action_more_options),
                        )
                    }
                    DropdownMenu(
                        expanded = menuExpanded,
                        onDismissRequest = { menuExpanded = false },
                    ) {
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.action_inspect)) },
                            leadingIcon = { Icon(Icons.Filled.FolderOpen, contentDescription = null) },
                            onClick = {
                                menuExpanded = false
                                onOpenClick()
                            },
                        )
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.action_extract_all)) },
                            leadingIcon = { Icon(Icons.Filled.Unarchive, contentDescription = null) },
                            onClick = {
                                menuExpanded = false
                                onExtractClick()
                            },
                        )
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.action_remove_recent)) },
                            leadingIcon = { Icon(Icons.Filled.DeleteOutline, contentDescription = null) },
                            onClick = {
                                menuExpanded = false
                                onRemoveClick()
                            },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun HomeBulkDeleteDialog(
    selectedCount: Int,
    onConfirm: (Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    var deleteFromStorage by rememberSaveable { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag("home_bulk_delete_dialog"),
        icon = {
            Icon(
                imageVector = Icons.Filled.Delete,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.error,
            )
        },
        title = { Text(stringResource(R.string.bulk_delete_home_title)) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    text = stringResource(R.string.bulk_delete_home_message, selectedCount),
                    style = MaterialTheme.typography.bodyMedium,
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .minimumInteractiveComponentSize()
                        .clickable { deleteFromStorage = !deleteFromStorage }
                        .testTag("home_bulk_delete_storage_checkbox_row"),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Checkbox(
                        checked = deleteFromStorage,
                        onCheckedChange = { deleteFromStorage = it },
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("home_bulk_delete_storage_checkbox"),
                    )
                    Spacer(Modifier.width(4.dp))
                    Text(
                        text = stringResource(R.string.bulk_delete_storage_checkbox),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onConfirm(deleteFromStorage) },
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.error,
                    contentColor = MaterialTheme.colorScheme.onError,
                ),
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .testTag("home_bulk_delete_confirm"),
            ) {
                Text(stringResource(R.string.action_confirm_delete))
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .testTag("home_bulk_delete_cancel"),
            ) {
                Text(stringResource(R.string.action_cancel))
            }
        },
    )
}
