package com.aistudio.sevenzipmobile.ui.progress

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Cancel
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material3.Button
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.aistudio.sevenzipmobile.domain.model.OperationProgress
import com.aistudio.sevenzipmobile.domain.model.OperationType
import com.aistudio.sevenzipmobile.ui.R
import com.aistudio.sevenzipmobile.ui.common.formatByteSize
import com.aistudio.sevenzipmobile.ui.common.rememberAdaptiveLayout
import com.aistudio.sevenzipmobile.ui.components.ArchiveErrorMessageBlock
import com.aistudio.sevenzipmobile.ui.components.icon

@Composable
fun OperationProgressRouteScreen(
    onFinished: () -> Unit,
    viewModel: OperationProgressViewModel = hiltViewModel(),
) {
    val progress by viewModel.progress.collectAsStateWithLifecycle()

    OperationProgressContent(
        title = viewModel.operationTitle,
        progress = progress,
        onCancelClick = viewModel::cancel,
        onDoneClick = onFinished,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OperationProgressContent(
    title: String,
    progress: OperationProgress,
    onCancelClick: () -> Unit,
    onDoneClick: () -> Unit,
) {
    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val layout = rememberAdaptiveLayout(maxWidth = maxWidth, maxHeight = maxHeight)

        Scaffold(
            modifier = Modifier.fillMaxSize(),
            contentWindowInsets = WindowInsets.navigationBars,
            topBar = {
                TopAppBar(
                    expandedHeight = layout.topBarHeight(hasSubtitle = false),
                    title = {
                        Text(
                            text = title.ifBlank { stringResource(R.string.ui_title_home) },
                            style = MaterialTheme.typography.titleLarge,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                )
            },
        ) { innerPadding ->
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .verticalScroll(rememberScrollState())
                    .padding(
                        horizontal = layout.horizontalPadding,
                        vertical = if (layout.isShortViewport) 12.dp else 20.dp,
                    ),
                contentAlignment = Alignment.Center,
            ) {
                ElevatedCard(
                    modifier = Modifier
                        .fillMaxWidth()
                        .widthIn(max = layout.dialogMaxWidth)
                        .testTag("operation_progress_card"),
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(if (layout.isNarrowWidth) 18.dp else 24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(16.dp),
                    ) {
                        when (progress) {
                            OperationProgress.Idle,
                            is OperationProgress.Running -> {
                                Icon(
                                    imageVector = Icons.Filled.Sync,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(48.dp),
                                )
                                val running = progress as? OperationProgress.Running
                                if (running != null && (running.totalBytes > 0L || running.totalEntries > 0)) {
                                    LinearProgressIndicator(
                                        progress = { running.fraction },
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .testTag("progress_bar"),
                                    )
                                    Text(
                                        text = "${(running.fraction * 100).toInt()}% • " +
                                            "${formatByteSize(running.processedBytes)} / ${formatByteSize(running.totalBytes)}",
                                        style = MaterialTheme.typography.labelMedium,
                                        textAlign = TextAlign.Center,
                                    )
                                } else {
                                    LinearProgressIndicator(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .testTag("progress_bar"),
                                    )
                                }
                                if (running != null && running.currentEntry.isNotBlank()) {
                                    Text(
                                        text = running.currentEntry,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 3,
                                        overflow = TextOverflow.Ellipsis,
                                        textAlign = TextAlign.Center,
                                    )
                                }
                                if (running != null && running.totalEntries > 0) {
                                    Text(
                                        text = stringResource(
                                            R.string.progress_running_entries,
                                            running.completedEntries,
                                            running.totalEntries,
                                        ),
                                        style = MaterialTheme.typography.bodyMedium,
                                        textAlign = TextAlign.Center,
                                    )
                                }
                                OutlinedButton(
                                    onClick = onCancelClick,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .defaultMinSize(minHeight = 46.dp)
                                        .minimumInteractiveComponentSize()
                                        .testTag("progress_cancel_button"),
                                ) {
                                    Text(stringResource(R.string.action_cancel))
                                }
                            }

                            is OperationProgress.Succeeded -> {
                                Icon(
                                    imageVector = Icons.Filled.CheckCircle,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(56.dp),
                                )
                                val summaryText = if (progress.operationType == OperationType.DELETE_ENTRIES) {
                                    pluralStringResource(
                                        R.plurals.progress_deleted_files,
                                        progress.processedEntries,
                                        progress.processedEntries,
                                    )
                                } else {
                                    stringResource(
                                        R.string.progress_succeeded,
                                        progress.outputName,
                                        progress.processedEntries,
                                    )
                                }
                                Text(
                                    text = summaryText,
                                    style = MaterialTheme.typography.titleMedium,
                                    textAlign = TextAlign.Center,
                                    modifier = Modifier.testTag("progress_succeeded_text"),
                                )
                                if (progress.operationType == OperationType.DELETE_ENTRIES && progress.outputName.isNotBlank()) {
                                    Text(
                                        text = progress.outputName,
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        textAlign = TextAlign.Center,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.testTag("progress_succeeded_archive_name"),
                                    )
                                }
                                Button(
                                    onClick = onDoneClick,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .defaultMinSize(minHeight = 46.dp)
                                        .minimumInteractiveComponentSize()
                                        .testTag("progress_done_button"),
                                ) {
                                    Text(stringResource(R.string.action_done))
                                }
                            }

                            OperationProgress.Cancelled -> {
                                Icon(
                                    imageVector = Icons.Filled.Cancel,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(56.dp),
                                )
                                Text(
                                    text = stringResource(R.string.progress_cancelled),
                                    style = MaterialTheme.typography.titleMedium,
                                    textAlign = TextAlign.Center,
                                )
                                Button(
                                    onClick = onDoneClick,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .defaultMinSize(minHeight = 46.dp)
                                        .minimumInteractiveComponentSize()
                                        .testTag("progress_done_button"),
                                ) {
                                    Text(stringResource(R.string.action_done))
                                }
                            }

                            is OperationProgress.Failed -> {
                                Icon(
                                    imageVector = progress.error.icon(),
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.error,
                                    modifier = Modifier.size(56.dp),
                                )
                                Text(
                                    text = stringResource(R.string.progress_failed_title),
                                    style = MaterialTheme.typography.titleMedium,
                                    color = MaterialTheme.colorScheme.error,
                                    textAlign = TextAlign.Center,
                                )
                                ArchiveErrorMessageBlock(
                                    error = progress.error,
                                    centered = true,
                                )
                                Spacer(Modifier.height(4.dp))
                                Button(
                                    onClick = onDoneClick,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .defaultMinSize(minHeight = 46.dp)
                                        .minimumInteractiveComponentSize()
                                        .testTag("progress_done_button"),
                                ) {
                                    Text(stringResource(R.string.action_done))
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
