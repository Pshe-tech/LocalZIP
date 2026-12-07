package com.aistudio.sevenzipmobile.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BrokenImage
import androidx.compose.material.icons.filled.DiscFull
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.GppBad
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.aistudio.sevenzipmobile.domain.model.ArchiveError
import com.aistudio.sevenzipmobile.ui.R
import com.aistudio.sevenzipmobile.ui.common.toLocalizedMessage

@Composable
fun ArchiveError.icon(): ImageVector = when (this) {
    is ArchiveError.CorruptedArchive -> Icons.Filled.BrokenImage
    ArchiveError.PasswordRequired, ArchiveError.InvalidPassword -> Icons.Filled.Lock
    is ArchiveError.InsufficientSpace -> Icons.Filled.DiscFull
    is ArchiveError.AccessDenied, is ArchiveError.PathTraversalDetected -> Icons.Filled.GppBad
    is ArchiveError.UnsupportedFormat,
    is ArchiveError.UnsupportedOperation,
    is ArchiveError.IoFailure -> Icons.Filled.ErrorOutline
}

@Composable
fun ArchiveErrorMessageBlock(
    error: ArchiveError,
    modifier: Modifier = Modifier,
    centered: Boolean = true,
) {
    val context = LocalContext.current
    var detailsExpanded by rememberSaveable(error.toString()) { mutableStateOf(false) }

    Column(
        modifier = modifier.fillMaxWidth(),
        horizontalAlignment = if (centered) Alignment.CenterHorizontally else Alignment.Start,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = error.toLocalizedMessage(context),
            style = MaterialTheme.typography.bodyLarge,
            textAlign = if (centered) TextAlign.Center else TextAlign.Start,
        )

        val detail = error.technicalDetail?.takeIf { it.isNotBlank() }
        if (detail != null) {
            TextButton(
                onClick = { detailsExpanded = !detailsExpanded },
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .testTag("error_details_toggle"),
            ) {
                Icon(
                    imageVector = if (detailsExpanded) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(4.dp))
                Text(
                    text = if (detailsExpanded) {
                        stringResource(R.string.error_hide_details)
                    } else {
                        stringResource(R.string.error_show_details)
                    },
                )
            }

            AnimatedVisibility(visible = detailsExpanded) {
                Surface(
                    shape = MaterialTheme.shapes.small,
                    color = MaterialTheme.colorScheme.surfaceContainerHighest,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = detail,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier
                            .padding(12.dp)
                            .testTag("error_technical_detail_text"),
                    )
                }
            }
        }
    }
}

@Composable
fun ArchiveErrorCard(
    error: ArchiveError,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
    retryLabel: String = stringResource(R.string.action_retry),
) {
    OutlinedCard(
        modifier = modifier
            .fillMaxWidth()
            .testTag("archive_error_card"),
        colors = CardDefaults.outlinedCardColors(
            containerColor = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.28f),
        ),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Icon(
                imageVector = error.icon(),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.error,
                modifier = Modifier.size(48.dp),
            )
            Text(
                text = stringResource(R.string.error_dialog_title),
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.error,
                textAlign = TextAlign.Center,
            )
            ArchiveErrorMessageBlock(error = error, centered = true)
            Row(
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Button(
                    onClick = onRetry,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 44.dp)
                        .minimumInteractiveComponentSize()
                        .testTag("error_retry_button"),
                ) {
                    Icon(Icons.Filled.Refresh, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = retryLabel,
                        textAlign = TextAlign.Center,
                    )
                }
            }
        }
    }
}

@Composable
fun ArchiveErrorDialog(
    error: ArchiveError,
    primaryActionLabel: String,
    onPrimaryAction: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag("archive_error_dialog"),
        icon = {
            Icon(
                imageVector = error.icon(),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.error,
            )
        },
        title = { Text(stringResource(R.string.error_dialog_title)) },
        text = {
            Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                ArchiveErrorMessageBlock(error = error, centered = false)
            }
        },
        confirmButton = {
            Button(
                onClick = onPrimaryAction,
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .testTag("error_retry_button"),
            ) {
                Text(primaryActionLabel)
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.minimumInteractiveComponentSize(),
            ) {
                Text(stringResource(R.string.action_close))
            }
        },
    )
}
