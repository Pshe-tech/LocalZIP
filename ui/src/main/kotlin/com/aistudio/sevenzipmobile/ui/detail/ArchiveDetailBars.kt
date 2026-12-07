package com.aistudio.sevenzipmobile.ui.detail

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.NoteAdd
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.SelectAll
import androidx.compose.material.icons.filled.Unarchive
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.aistudio.sevenzipmobile.ui.R
import com.aistudio.sevenzipmobile.ui.common.AdaptiveLayoutMetrics

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ArchiveDetailTopBar(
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
                            imageVector = Icons.AutoMirrored.Filled.NoteAdd,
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
internal fun HeaderEncryptedReadOnlyBanner(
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
internal fun DetailSelectionActionBar(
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
