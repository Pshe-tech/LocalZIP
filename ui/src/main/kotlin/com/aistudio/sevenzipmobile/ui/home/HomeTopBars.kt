package com.aistudio.sevenzipmobile.ui.home

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.SelectAll
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.aistudio.sevenzipmobile.domain.model.ArchiveFormat
import com.aistudio.sevenzipmobile.ui.R
import com.aistudio.sevenzipmobile.ui.common.AdaptiveLayoutMetrics

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun HomeTopBar(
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
internal fun HomeSelectionBottomBar(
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
internal fun HomePinnedSearchHeader(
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
