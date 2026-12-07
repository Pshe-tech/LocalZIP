package com.aistudio.sevenzipmobile.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.aistudio.sevenzipmobile.ui.R

sealed interface PasswordPromptPurpose {
    data object OpenArchive : PasswordPromptPurpose
    data class PreviewEntry(val fileName: String) : PasswordPromptPurpose
    data class Extract(val selectedCount: Int? = null) : PasswordPromptPurpose
    data class AddFiles(val fileCount: Int) : PasswordPromptPurpose
    data class DeleteEntries(val selectedCount: Int) : PasswordPromptPurpose
}

@Composable
fun PasswordPromptDialog(
    archiveName: String,
    isInvalidPassword: Boolean,
    onConfirm: (CharArray) -> Unit,
    onDismiss: () -> Unit,
    purpose: PasswordPromptPurpose = PasswordPromptPurpose.OpenArchive,
    isVerifying: Boolean = false,
) {
    var passwordText by remember { mutableStateOf("") }
    var passwordVisible by rememberSaveable { mutableStateOf(false) }
    var editedSinceError by remember(isInvalidPassword) { mutableStateOf(false) }
    val showError = isInvalidPassword && !editedSinceError

    val messageText = when (purpose) {
        PasswordPromptPurpose.OpenArchive ->
            stringResource(R.string.password_dialog_message, archiveName)
        is PasswordPromptPurpose.PreviewEntry ->
            stringResource(R.string.password_dialog_message_preview, purpose.fileName, archiveName)
        is PasswordPromptPurpose.Extract -> {
            val count = purpose.selectedCount
            if (count != null && count > 0) {
                stringResource(R.string.password_dialog_message_extract_selected, count, archiveName)
            } else {
                stringResource(R.string.password_dialog_message_extract_all, archiveName)
            }
        }
        is PasswordPromptPurpose.AddFiles ->
            stringResource(R.string.password_dialog_message_add, purpose.fileCount, archiveName)
        is PasswordPromptPurpose.DeleteEntries ->
            stringResource(R.string.password_dialog_message_delete, purpose.selectedCount, archiveName)
    }

    val confirmLabel = when (purpose) {
        PasswordPromptPurpose.OpenArchive,
        is PasswordPromptPurpose.PreviewEntry -> stringResource(R.string.action_unlock)
        is PasswordPromptPurpose.Extract -> stringResource(R.string.action_password_extract)
        is PasswordPromptPurpose.AddFiles -> stringResource(R.string.action_password_add)
        is PasswordPromptPurpose.DeleteEntries -> stringResource(R.string.action_password_continue_delete)
    }

    val submitPassword = {
        if (passwordText.isNotEmpty() && !isVerifying) {
            val chars = passwordText.toCharArray()
            passwordText = ""
            editedSinceError = false
            onConfirm(chars)
        }
    }

    AlertDialog(
        onDismissRequest = {
            if (!isVerifying) {
                onDismiss()
            }
        },
        modifier = Modifier.testTag("password_prompt_dialog"),
        icon = {
            Icon(
                imageVector = Icons.Filled.Lock,
                contentDescription = stringResource(R.string.cd_encrypted_badge),
                tint = MaterialTheme.colorScheme.primary,
            )
        },
        title = { Text(text = stringResource(R.string.password_dialog_title)) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    text = messageText,
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.testTag("password_prompt_message"),
                )
                OutlinedTextField(
                    value = passwordText,
                    onValueChange = { next ->
                        passwordText = next
                        if (isInvalidPassword) {
                            editedSinceError = true
                        }
                    },
                    enabled = !isVerifying,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("password_prompt_input"),
                    singleLine = true,
                    label = { Text(stringResource(R.string.password_dialog_hint)) },
                    isError = showError,
                    supportingText = if (showError) {
                        { Text(stringResource(R.string.error_invalid_password)) }
                    } else {
                        null
                    },
                    visualTransformation = if (passwordVisible) {
                        VisualTransformation.None
                    } else {
                        PasswordVisualTransformation()
                    },
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Password,
                        imeAction = ImeAction.Done,
                    ),
                    keyboardActions = KeyboardActions(
                        onDone = { submitPassword() },
                    ),
                    trailingIcon = {
                        IconButton(
                            onClick = { passwordVisible = !passwordVisible },
                            modifier = Modifier.minimumInteractiveComponentSize(),
                        ) {
                            Icon(
                                imageVector = if (passwordVisible) {
                                    Icons.Filled.VisibilityOff
                                } else {
                                    Icons.Filled.Visibility
                                },
                                contentDescription = stringResource(R.string.cd_toggle_password_visibility),
                            )
                        }
                    },
                )
            }
        },
        confirmButton = {
            Button(
                onClick = submitPassword,
                enabled = passwordText.isNotEmpty() && !isVerifying,
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .testTag("password_unlock_button"),
            ) {
                if (isVerifying) {
                    CircularProgressIndicator(
                        strokeWidth = 2.dp,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(Modifier.width(8.dp))
                }
                Text(confirmLabel)
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                enabled = !isVerifying,
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .testTag("password_cancel_button"),
            ) {
                Text(stringResource(R.string.action_cancel))
            }
        },
    )
}
