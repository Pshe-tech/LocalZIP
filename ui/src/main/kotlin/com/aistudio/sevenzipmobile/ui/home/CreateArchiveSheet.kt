package com.aistudio.sevenzipmobile.ui.home

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.NoteAdd
import androidx.compose.material.icons.filled.Archive
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CreateNewFolder
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.aistudio.sevenzipmobile.domain.model.ArchiveFormat
import com.aistudio.sevenzipmobile.domain.model.SafSourceItem
import com.aistudio.sevenzipmobile.ui.R
import com.aistudio.sevenzipmobile.ui.common.formatByteSize
import com.aistudio.sevenzipmobile.ui.common.rememberAdaptiveLayout

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CreateArchiveBottomSheet(
    sources: List<SafSourceItem>,
    selectedFormat: ArchiveFormat,
    archiveName: String,
    onFormatSelected: (ArchiveFormat) -> Unit,
    onArchiveNameChanged: (String) -> Unit,
    onPickFilesClick: () -> Unit,
    onPickFolderClick: () -> Unit,
    onRemoveSource: (String) -> Unit,
    onConfirmCreate: (password: CharArray?) -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var usePassword by rememberSaveable { mutableStateOf(false) }
    var password by remember { mutableStateOf("") }
    var confirmPassword by remember { mutableStateOf("") }
    var showPassword by rememberSaveable { mutableStateOf(false) }

    val isSingleStreamInvalid = !selectedFormat.isMultiFileContainer &&
        (sources.size != 1 || sources.any { it.isDirectory })
    val passwordInvalid = usePassword && selectedFormat.supportsEncryption &&
        (password.isEmpty() || password != confirmPassword)
    val canProceed = sources.isNotEmpty() &&
        archiveName.isNotBlank() &&
        !isSingleStreamInvalid &&
        !passwordInvalid

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
    ) {
        BoxWithConstraints(
            modifier = Modifier.fillMaxWidth(),
            contentAlignment = Alignment.TopCenter,
        ) {
            val layout = rememberAdaptiveLayout(maxWidth = maxWidth, maxHeight = maxHeight)
            val sheetHorizontalPadding = if (layout.isNarrowWidth) 16.dp else 20.dp
            val innerWidth = (maxWidth - sheetHorizontalPadding * 2).coerceAtLeast(200.dp)
            val stackSourceButtons = layout.shouldStackDualButtons(
                availableWidth = innerWidth,
                minSideBySideWidth = 300.dp,
            )

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 640.dp)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = sheetHorizontalPadding)
                    .navigationBarsPadding()
                    .padding(bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Text(
                    text = stringResource(R.string.create_sheet_title),
                    style = MaterialTheme.typography.titleLarge,
                )

                if (stackSourceButtons) {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        PickFilesButton(
                            onClick = onPickFilesClick,
                            maxLines = 2,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        PickFolderButton(
                            onClick = onPickFolderClick,
                            enabled = selectedFormat.isMultiFileContainer,
                            maxLines = 2,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                } else {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        PickFilesButton(
                            onClick = onPickFilesClick,
                            maxLines = 1,
                            modifier = Modifier.weight(1f),
                        )
                        PickFolderButton(
                            onClick = onPickFolderClick,
                            enabled = selectedFormat.isMultiFileContainer,
                            maxLines = 1,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }

                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = stringResource(R.string.create_sources_label, sources.size),
                        style = MaterialTheme.typography.labelLarge,
                    )
                    if (sources.isEmpty()) {
                        Text(
                            text = if (selectedFormat.isMultiFileContainer) {
                                stringResource(R.string.create_sources_empty)
                            } else {
                                stringResource(R.string.create_sources_empty_single_file)
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.testTag("create_sources_empty_hint"),
                        )
                    }
                }
                if (sources.isNotEmpty()) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        sources.forEach { src ->
                            OutlinedCard(modifier = Modifier.fillMaxWidth()) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 12.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Icon(
                                        imageVector = if (src.isDirectory) {
                                            Icons.Filled.Folder
                                        } else {
                                            Icons.Filled.Description
                                        },
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.primary,
                                    )
                                    Spacer(Modifier.width(10.dp))
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = src.displayName,
                                            style = MaterialTheme.typography.bodyLarge,
                                            maxLines = layout.itemTitleMaxLines,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        Text(
                                            text = if (src.isDirectory) {
                                                stringResource(R.string.badge_folder)
                                            } else {
                                                formatByteSize(src.sizeBytes)
                                            },
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                    IconButton(
                                        onClick = { onRemoveSource(src.uriString) },
                                        modifier = Modifier.minimumInteractiveComponentSize(),
                                    ) {
                                        Icon(
                                            imageVector = Icons.Filled.Close,
                                            contentDescription = stringResource(R.string.action_cancel),
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                Text(
                    text = stringResource(R.string.create_format_label),
                    style = MaterialTheme.typography.labelLarge,
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .testTag("create_format_scroll_row"),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    ArchiveFormat.writableFormats.forEach { fmt ->
                        val isSelected = fmt == selectedFormat
                        FilterChip(
                            selected = isSelected,
                            onClick = { onFormatSelected(fmt) },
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
                            label = { Text(fmt.displayName) },
                            modifier = Modifier.testTag("format_chip_${fmt.primaryExtension}"),
                        )
                    }
                }

                if (!selectedFormat.isMultiFileContainer) {
                    Text(
                        text = stringResource(R.string.create_single_stream_hint),
                        style = MaterialTheme.typography.bodySmall,
                        color = if (isSingleStreamInvalid && sources.isNotEmpty()) {
                            MaterialTheme.colorScheme.error
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        modifier = Modifier.testTag("create_single_stream_hint_text"),
                    )
                }

                OutlinedTextField(
                    value = archiveName,
                    onValueChange = onArchiveNameChanged,
                    singleLine = true,
                    label = { Text(stringResource(R.string.create_archive_name_label)) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("create_archive_name_input"),
                )

                if (selectedFormat.supportsEncryption) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .minimumInteractiveComponentSize()
                            .clickable { usePassword = !usePassword },
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.weight(1f),
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Lock,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                            )
                            Spacer(Modifier.width(10.dp))
                            Text(
                                text = stringResource(R.string.create_password_toggle),
                                style = MaterialTheme.typography.bodyLarge,
                            )
                        }
                        Switch(
                            checked = usePassword,
                            onCheckedChange = { usePassword = it },
                            modifier = Modifier.testTag("create_password_switch"),
                        )
                    }

                    if (usePassword) {
                        val visual = if (showPassword) {
                            VisualTransformation.None
                        } else {
                            PasswordVisualTransformation()
                        }
                        OutlinedTextField(
                            value = password,
                            onValueChange = { password = it },
                            singleLine = true,
                            label = { Text(stringResource(R.string.create_password_label)) },
                            visualTransformation = visual,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                            trailingIcon = {
                                IconButton(
                                    onClick = { showPassword = !showPassword },
                                    modifier = Modifier.minimumInteractiveComponentSize(),
                                ) {
                                    Icon(
                                        imageVector = if (showPassword) {
                                            Icons.Filled.VisibilityOff
                                        } else {
                                            Icons.Filled.Visibility
                                        },
                                        contentDescription = stringResource(R.string.cd_toggle_password_visibility),
                                    )
                                }
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("create_password_input"),
                        )
                        OutlinedTextField(
                            value = confirmPassword,
                            onValueChange = { confirmPassword = it },
                            singleLine = true,
                            label = { Text(stringResource(R.string.create_password_confirm_label)) },
                            visualTransformation = visual,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                            isError = confirmPassword.isNotEmpty() && password != confirmPassword,
                            supportingText = when {
                                password.isEmpty() -> {
                                    { Text(stringResource(R.string.create_password_empty)) }
                                }
                                confirmPassword.isNotEmpty() && password != confirmPassword -> {
                                    { Text(stringResource(R.string.create_password_mismatch)) }
                                }
                                else -> null
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("create_password_confirm_input"),
                        )
                    }
                }

                Spacer(Modifier.height(4.dp))
                Button(
                    onClick = {
                        val pwdChars = if (usePassword && selectedFormat.supportsEncryption && password.isNotEmpty()) {
                            password.toCharArray()
                        } else {
                            null
                        }
                        password = ""
                        confirmPassword = ""
                        onConfirmCreate(pwdChars)
                    },
                    enabled = canProceed,
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 48.dp)
                        .minimumInteractiveComponentSize()
                        .testTag("confirm_create_archive_button"),
                ) {
                    Icon(Icons.Filled.Archive, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = stringResource(R.string.action_choose_destination),
                        maxLines = layout.itemTitleMaxLines,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

@Composable
private fun PickFilesButton(
    onClick: () -> Unit,
    maxLines: Int,
    modifier: Modifier = Modifier,
) {
    OutlinedButton(
        onClick = onClick,
        modifier = modifier
            .defaultMinSize(minHeight = 44.dp)
            .minimumInteractiveComponentSize()
            .testTag("pick_files_for_archive_button"),
    ) {
        Icon(Icons.AutoMirrored.Filled.NoteAdd, contentDescription = null)
        Spacer(Modifier.width(8.dp))
        Text(
            text = stringResource(R.string.action_browse_files),
            maxLines = maxLines,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun PickFolderButton(
    onClick: () -> Unit,
    enabled: Boolean,
    maxLines: Int,
    modifier: Modifier = Modifier,
) {
    OutlinedButton(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier
            .defaultMinSize(minHeight = 44.dp)
            .minimumInteractiveComponentSize()
            .testTag("pick_folder_for_archive_button"),
    ) {
        Icon(Icons.Filled.CreateNewFolder, contentDescription = null)
        Spacer(Modifier.width(8.dp))
        Text(
            text = stringResource(R.string.action_browse_folder),
            maxLines = maxLines,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
