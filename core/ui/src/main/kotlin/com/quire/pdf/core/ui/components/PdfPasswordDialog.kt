package com.quire.pdf.core.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.quire.pdf.core.model.PdfPassword

/**
 * Accessible password entry dialog for encrypted PDFs.
 * Wraps the entry into a short-lived [PdfPassword] on submit and immediately clears local text
 * state on submit, dismiss, or disposal so secrets do not linger in composition state.
 */
@Composable
fun PdfPasswordDialog(
    onSubmit: (PdfPassword) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    documentName: String? = null,
    errorMessage: String? = null,
    isSubmitting: Boolean = false,
    confirmLabel: String = "Unlock",
) {
    var rawPassword by remember { mutableStateOf("") }
    var passwordVisible by remember { mutableStateOf(false) }

    DisposableEffect(Unit) {
        onDispose {
            rawPassword = ""
        }
    }

    fun submitIfValid() {
        if (rawPassword.isEmpty() || isSubmitting) return
        val password = PdfPassword.from(rawPassword)
        rawPassword = ""
        onSubmit(password)
    }

    fun dismissAndClear() {
        rawPassword = ""
        onDismiss()
    }

    AlertDialog(
        onDismissRequest = ::dismissAndClear,
        modifier = modifier,
        icon = {
            Icon(
                imageVector = Icons.Outlined.Lock,
                contentDescription = null,
            )
        },
        title = {
            Text(
                text = "Password required",
                style = MaterialTheme.typography.titleLarge,
            )
        },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                val prompt = if (!documentName.isNullOrBlank()) {
                    "Enter the password to open \"$documentName\"."
                } else {
                    "Enter the password to open this PDF."
                }
                Text(
                    text = prompt,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )

                OutlinedTextField(
                    value = rawPassword,
                    onValueChange = { rawPassword = it },
                    modifier = Modifier.fillMaxWidth(),
                    enabled = !isSubmitting,
                    label = { Text(text = "Password") },
                    singleLine = true,
                    isError = !errorMessage.isNullOrBlank(),
                    supportingText = if (!errorMessage.isNullOrBlank()) {
                        {
                            Text(
                                text = errorMessage,
                                color = MaterialTheme.colorScheme.error,
                            )
                        }
                    } else {
                        null
                    },
                    visualTransformation = if (passwordVisible) {
                        VisualTransformation.None
                    } else {
                        PasswordVisualTransformation()
                    },
                    trailingIcon = {
                        IconButton(
                            onClick = { passwordVisible = !passwordVisible },
                            modifier = Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp),
                        ) {
                            Icon(
                                imageVector = if (passwordVisible) {
                                    Icons.Outlined.VisibilityOff
                                } else {
                                    Icons.Outlined.Visibility
                                },
                                contentDescription = if (passwordVisible) {
                                    "Hide password"
                                } else {
                                    "Show password"
                                },
                            )
                        }
                    },
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Password,
                        imeAction = ImeAction.Done,
                        autoCorrectEnabled = false,
                    ),
                    keyboardActions = KeyboardActions(
                        onDone = { submitIfValid() },
                    ),
                )
            }
        },
        confirmButton = {
            Button(
                onClick = ::submitIfValid,
                enabled = rawPassword.isNotEmpty() && !isSubmitting,
                modifier = Modifier.heightIn(min = 48.dp),
            ) {
                Text(text = confirmLabel)
            }
        },
        dismissButton = {
            TextButton(
                onClick = ::dismissAndClear,
                enabled = !isSubmitting,
                modifier = Modifier.heightIn(min = 48.dp),
            ) {
                Text(text = "Cancel")
            }
        },
    )
}
