package com.quire.pdf.feature.tools.utilities

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.CleaningServices
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.LockOpen
import androidx.compose.material.icons.outlined.PictureAsPdf
import androidx.compose.material.icons.outlined.Save
import androidx.compose.material.icons.outlined.Security
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.quire.pdf.core.common.PdfSourceResolver
import com.quire.pdf.core.common.QuireDispatchers
import com.quire.pdf.core.common.SafUriHelper
import com.quire.pdf.core.common.StagingAndPendingStore
import com.quire.pdf.core.model.PdfError
import com.quire.pdf.core.model.PdfPassword
import com.quire.pdf.core.model.PendingPdfOutput
import com.quire.pdf.core.pdfengine.PdfMutationEngine
import com.quire.pdf.core.pdfengine.PdfReadEngine
import com.quire.pdf.core.ui.components.ConfirmDiscardOrSaveSheet
import com.quire.pdf.core.ui.components.OperationProgressDialog
import com.quire.pdf.core.ui.components.PdfPasswordDialog
import com.quire.pdf.core.ui.components.QuireEmptyState
import com.quire.pdf.core.ui.components.QuireScaffold
import com.quire.pdf.core.ui.components.RecoverableErrorPanel
import com.quire.pdf.core.ui.theme.QuireMonoTextStyle
import com.quire.pdf.core.ui.util.formatFileSize
import com.quire.pdf.core.ui.util.toUserMessage

@Composable
fun SecurityToolsRouteEntry(
    initialUriString: String?,
    sourceResolver: PdfSourceResolver,
    readEngine: PdfReadEngine,
    mutationEngine: PdfMutationEngine,
    stagingStore: StagingAndPendingStore,
    safUriHelper: SafUriHelper,
    dispatchers: QuireDispatchers,
    onNavigateBack: () -> Unit,
    onOpenDocument: ((String) -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val factory = remember(
        sourceResolver,
        readEngine,
        mutationEngine,
        stagingStore,
        safUriHelper,
        dispatchers,
        initialUriString,
    ) {
        SecurityToolsViewModel.factory(
            sourceResolver = sourceResolver,
            readEngine = readEngine,
            mutationEngine = mutationEngine,
            stagingStore = stagingStore,
            safUriHelper = safUriHelper,
            dispatchers = dispatchers,
            initialUriString = initialUriString,
        )
    }
    val viewModel: SecurityToolsViewModel = viewModel(
        key = "security_tools_${initialUriString.orEmpty()}",
        factory = factory,
    )
    val state by viewModel.uiState.collectAsStateWithLifecycle()

    val openDocumentLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) {
            viewModel.selectSource(uri.toString())
        }
    }

    val saveDocumentLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/pdf"),
    ) { uri ->
        if (uri != null) {
            viewModel.exportPendingToUri(uri.toString())
        }
    }

    SecurityToolsScreen(
        state = state,
        onNavigateBack = onNavigateBack,
        onPickPdf = { openDocumentLauncher.launch(arrayOf("application/pdf")) },
        onSelectTab = viewModel::selectTab,
        onSetAllowPrinting = viewModel::setAllowPrinting,
        onSetAllowCopyingText = viewModel::setAllowCopyingText,
        onProtect = viewModel::protectPdf,
        onUnlock = viewModel::unlockPdf,
        onStripMetadata = { viewModel.stripMetadata() },
        onRequestInspectPassword = viewModel::requestInspectMetadataPassword,
        onSubmitPasswordPrompt = viewModel::submitPasswordPrompt,
        onDismissPasswordPrompt = viewModel::dismissPasswordPrompt,
        onCancelOperation = viewModel::cancelActiveOperation,
        onSaveCopy = {
            val suggested = state.pendingOutput?.suggestedFileName ?: "Secured.pdf"
            saveDocumentLauncher.launch(suggested)
        },
        onDiscardPending = viewModel::discardPendingOutput,
        onDismissError = viewModel::clearError,
        onOpenDocument = onOpenDocument,
        modifier = modifier,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SecurityToolsScreen(
    state: SecurityToolsUiState,
    onNavigateBack: () -> Unit,
    onPickPdf: () -> Unit,
    onSelectTab: (SecurityToolTab) -> Unit,
    onSetAllowPrinting: (Boolean) -> Unit,
    onSetAllowCopyingText: (Boolean) -> Unit,
    onProtect: (userPassword: PdfPassword, confirmPassword: PdfPassword, existingPassword: PdfPassword?) -> Unit,
    onUnlock: (currentPassword: PdfPassword) -> Unit,
    onStripMetadata: () -> Unit,
    onRequestInspectPassword: () -> Unit,
    onSubmitPasswordPrompt: (PdfPassword) -> Unit,
    onDismissPasswordPrompt: () -> Unit,
    onCancelOperation: () -> Unit,
    onSaveCopy: () -> Unit,
    onDiscardPending: () -> Unit,
    onDismissError: () -> Unit,
    onOpenDocument: ((String) -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val snackbarHostState = remember { SnackbarHostState() }
    var showDiscardSheet by remember { mutableStateOf(false) }

    val handleBackNavigation = {
        if (state.hasUnsavedPendingOutput) {
            showDiscardSheet = true
        } else {
            onNavigateBack()
        }
    }

    BackHandler(enabled = state.hasUnsavedPendingOutput) {
        showDiscardSheet = true
    }

    LaunchedEffect(state.error) {
        if (state.error == PdfError.Cancelled) {
            snackbarHostState.showSnackbar("Operation cancelled.")
            onDismissError()
        }
    }

    QuireScaffold(
        modifier = modifier,
        topBar = {
            TopAppBar(
                title = { Text(text = "Security & Metadata") },
                navigationIcon = {
                    IconButton(onClick = handleBackNavigation) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Outlined.ArrowBack,
                            contentDescription = "Navigate back",
                        )
                    }
                },
            )
        },
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
    ) { innerPadding ->
        if (!state.hasSource) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                QuireEmptyState(
                    icon = Icons.Outlined.Security,
                    title = "Protect, unlock, or clean PDFs",
                    description = "Encrypt with AES-256, unlock with your password, or clear document Info and XMP metadata completely offline. Your original file is never overwritten.",
                    primaryActionLabel = "Select PDF",
                    onPrimaryAction = onPickPdf,
                )
            }
        } else {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
            ) {
                PrimaryTabRow(
                    selectedTabIndex = state.selectedTab.ordinal,
                ) {
                    Tab(
                        selected = state.selectedTab == SecurityToolTab.PROTECT,
                        onClick = { onSelectTab(SecurityToolTab.PROTECT) },
                        text = {
                            Text(
                                text = "Protect",
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        },
                    )
                    Tab(
                        selected = state.selectedTab == SecurityToolTab.UNLOCK,
                        onClick = { onSelectTab(SecurityToolTab.UNLOCK) },
                        text = {
                            Text(
                                text = "Unlock",
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        },
                    )
                    Tab(
                        selected = state.selectedTab == SecurityToolTab.REMOVE_METADATA,
                        onClick = { onSelectTab(SecurityToolTab.REMOVE_METADATA) },
                        text = {
                            Text(
                                text = "Metadata",
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        },
                    )
                }

                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Column(
                        modifier = Modifier.widthIn(max = 600.dp),
                        verticalArrangement = Arrangement.spacedBy(16.dp),
                    ) {
                        SecuritySourceSummaryCard(
                            displayName = state.sourceDisplayName ?: "Selected PDF",
                            sizeBytes = state.sourceSizeBytes,
                            pageCount = state.pageCount,
                            isPasswordProtected = state.isPasswordProtected,
                            isInspecting = state.isInspecting,
                            enabled = !state.isBusy,
                            onChangePdf = onPickPdf,
                        )

                        if (state.exportedBytes != null) {
                            ExportedSuccessCard(
                                title = "${state.exportedOperationLabel ?: "Processed copy"} saved",
                                subtitle = "Saved ${formatFileSize(state.exportedBytes)}. Original PDF remains untouched.",
                                exportedUriString = state.exportedUriString,
                                onOpenDocument = onOpenDocument,
                                onChooseAnother = onPickPdf,
                            )
                        }

                        state.pendingOutput?.let { pending ->
                            PendingUtilityOutputCard(
                                pending = pending,
                                warnings = state.pendingWarnings,
                                enabled = !state.isBusy,
                                onSaveCopy = onSaveCopy,
                                onDiscard = onDiscardPending,
                            )
                        }

                        val activeError = state.error
                        if (activeError != null && activeError != PdfError.Cancelled) {
                            if (state.hasUnsavedPendingOutput) {
                                RecoverableErrorPanel(
                                    error = activeError,
                                    title = "Could not finish saving copy",
                                    primaryActionLabel = "Retry Save",
                                    onPrimaryAction = onSaveCopy,
                                    secondaryActionLabel = "Discard",
                                    onSecondaryAction = onDiscardPending,
                                )
                            } else {
                                RecoverableErrorPanel(
                                    error = activeError,
                                    primaryActionLabel = "Dismiss",
                                    onPrimaryAction = onDismissError,
                                )
                            }
                        }

                        when (state.selectedTab) {
                            SecurityToolTab.PROTECT -> ProtectTabContent(
                                isCurrentlyEncrypted = state.isPasswordProtected,
                                allowPrinting = state.allowPrinting,
                                allowCopyingText = state.allowCopyingText,
                                validationError = state.validationError,
                                enabled = !state.isBusy,
                                onSetAllowPrinting = onSetAllowPrinting,
                                onSetAllowCopyingText = onSetAllowCopyingText,
                                onProtect = onProtect,
                            )

                            SecurityToolTab.UNLOCK -> UnlockTabContent(
                                isPasswordProtected = state.isPasswordProtected,
                                validationError = state.validationError,
                                unlockError = state.unlockError,
                                enabled = !state.isBusy,
                                onUnlock = onUnlock,
                            )

                            SecurityToolTab.REMOVE_METADATA -> RemoveMetadataTabContent(
                                metadata = state.metadata,
                                isMetadataLocked = state.isMetadataLocked,
                                enabled = !state.isBusy,
                                onRequestInspectPassword = onRequestInspectPassword,
                                onStripMetadata = onStripMetadata,
                            )
                        }

                        Spacer(modifier = Modifier.height(16.dp))
                    }
                }
            }
        }
    }

    val progress = state.operationProgress
    if (progress != null) {
        OperationProgressDialog(
            progress = progress,
            title = state.activeOperationTitle ?: "Processing PDF",
            onCancel = onCancelOperation,
        )
    }

    val promptPurpose = state.passwordPromptPurpose
    if (promptPurpose != null) {
        PdfPasswordDialog(
            onSubmit = onSubmitPasswordPrompt,
            onDismiss = onDismissPasswordPrompt,
            documentName = state.sourceDisplayName,
            errorMessage = state.passwordPromptError?.toUserMessage(),
            confirmLabel = when (promptPurpose) {
                PendingPasswordPurpose.INSPECT_METADATA -> "Inspect"
                PendingPasswordPurpose.STRIP_METADATA -> "Remove Metadata"
            },
        )
    }

    if (showDiscardSheet) {
        ConfirmDiscardOrSaveSheet(
            title = "Unsaved processed copy",
            message = "Your updated PDF copy is ready locally. Save it as a new copy, or discard it. Your original file will stay untouched.",
            onSaveCopy = {
                showDiscardSheet = false
                onSaveCopy()
            },
            onDiscard = {
                showDiscardSheet = false
                onDiscardPending()
                onNavigateBack()
            },
            onKeepEditing = { showDiscardSheet = false },
        )
    }
}

@Composable
private fun SecuritySourceSummaryCard(
    displayName: String,
    sizeBytes: Long?,
    pageCount: Int?,
    isPasswordProtected: Boolean,
    isInspecting: Boolean,
    enabled: Boolean,
    onChangePdf: () -> Unit,
) {
    Surface(
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        tonalElevation = 1.dp,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Icon(
                    imageVector = if (isPasswordProtected) Icons.Outlined.Lock else Icons.Outlined.PictureAsPdf,
                    contentDescription = null,
                    tint = if (isPasswordProtected) {
                        MaterialTheme.colorScheme.tertiary
                    } else {
                        MaterialTheme.colorScheme.primary
                    },
                    modifier = Modifier.size(28.dp),
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = displayName,
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    val metaLine = buildList {
                        sizeBytes?.takeIf { it > 0L }?.let { add(formatFileSize(it)) }
                        pageCount?.takeIf { it > 0 }?.let {
                            add(if (it == 1) "1 page" else "$it pages")
                        }
                        add(if (isPasswordProtected) "Password-protected" else "Not encrypted")
                    }.joinToString(" \u2022 ")
                    Text(
                        text = if (isInspecting) "Inspecting PDF..." else metaLine,
                        style = QuireMonoTextStyle,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                TextButton(
                    onClick = onChangePdf,
                    enabled = enabled,
                    modifier = Modifier.heightIn(min = 48.dp),
                ) {
                    Text(text = "Change")
                }
            }
            if (isInspecting) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            }
        }
    }
}

@Composable
private fun ProtectTabContent(
    isCurrentlyEncrypted: Boolean,
    allowPrinting: Boolean,
    allowCopyingText: Boolean,
    validationError: String?,
    enabled: Boolean,
    onSetAllowPrinting: (Boolean) -> Unit,
    onSetAllowCopyingText: (Boolean) -> Unit,
    onProtect: (PdfPassword, PdfPassword, PdfPassword?) -> Unit,
) {
    var userPasswordRaw by remember { mutableStateOf("") }
    var confirmPasswordRaw by remember { mutableStateOf("") }
    var existingPasswordRaw by remember { mutableStateOf("") }
    var showPasswords by remember { mutableStateOf(false) }

    DisposableEffect(Unit) {
        onDispose {
            userPasswordRaw = ""
            confirmPasswordRaw = ""
            existingPasswordRaw = ""
        }
    }

    val strength = evaluatePasswordStrength(userPasswordRaw)

    fun submitProtect() {
        if (!enabled) return
        val userPwd = PdfPassword.from(userPasswordRaw)
        val confirmPwd = PdfPassword.from(confirmPasswordRaw)
        val existingPwd = existingPasswordRaw.takeIf { it.isNotEmpty() }?.let { PdfPassword.from(it) }
        userPasswordRaw = ""
        confirmPasswordRaw = ""
        existingPasswordRaw = ""
        onProtect(userPwd, confirmPwd, existingPwd)
    }

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(
            text = "Encrypt with AES-256",
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Text(
            text = "Sets an open password using 256-bit AES encryption and saves a new protected copy. Quire never stores or logs your password.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        if (isCurrentlyEncrypted) {
            OutlinedTextField(
                value = existingPasswordRaw,
                onValueChange = { existingPasswordRaw = it },
                modifier = Modifier.fillMaxWidth(),
                enabled = enabled,
                label = { Text(text = "Current PDF password") },
                singleLine = true,
                visualTransformation = if (showPasswords) {
                    VisualTransformation.None
                } else {
                    PasswordVisualTransformation()
                },
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Password,
                    imeAction = ImeAction.Next,
                    autoCorrectEnabled = false,
                ),
            )
        }

        OutlinedTextField(
            value = userPasswordRaw,
            onValueChange = { userPasswordRaw = it },
            modifier = Modifier.fillMaxWidth(),
            enabled = enabled,
            label = { Text(text = "New password") },
            singleLine = true,
            visualTransformation = if (showPasswords) {
                VisualTransformation.None
            } else {
                PasswordVisualTransformation()
            },
            trailingIcon = {
                IconButton(
                    onClick = { showPasswords = !showPasswords },
                    modifier = Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp),
                ) {
                    Icon(
                        imageVector = if (showPasswords) {
                            Icons.Outlined.VisibilityOff
                        } else {
                            Icons.Outlined.Visibility
                        },
                        contentDescription = if (showPasswords) "Hide passwords" else "Show passwords",
                    )
                }
            },
            keyboardOptions = KeyboardOptions(
                keyboardType = KeyboardType.Password,
                imeAction = ImeAction.Next,
                autoCorrectEnabled = false,
            ),
        )

        if (strength != PasswordStrength.EMPTY) {
            PasswordStrengthIndicator(strength = strength)
        }

        OutlinedTextField(
            value = confirmPasswordRaw,
            onValueChange = { confirmPasswordRaw = it },
            modifier = Modifier.fillMaxWidth(),
            enabled = enabled,
            label = { Text(text = "Confirm password") },
            singleLine = true,
            isError = !validationError.isNullOrBlank(),
            supportingText = if (!validationError.isNullOrBlank()) {
                {
                    Text(
                        text = validationError,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            } else {
                null
            },
            visualTransformation = if (showPasswords) {
                VisualTransformation.None
            } else {
                PasswordVisualTransformation()
            },
            keyboardOptions = KeyboardOptions(
                keyboardType = KeyboardType.Password,
                imeAction = ImeAction.Done,
                autoCorrectEnabled = false,
            ),
            keyboardActions = KeyboardActions(onDone = { submitProtect() }),
        )

        Surface(
            shape = MaterialTheme.shapes.medium,
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = "Advisory PDF permissions",
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                )

                PermissionCheckboxRow(
                    label = "Allow printing",
                    checked = allowPrinting,
                    enabled = enabled,
                    onCheckedChange = onSetAllowPrinting,
                )

                PermissionCheckboxRow(
                    label = "Allow copying text",
                    checked = allowCopyingText,
                    enabled = enabled,
                    onCheckedChange = onSetAllowCopyingText,
                )

                Text(
                    text = "PDF permission flags are advisory and may be ignored by some viewers.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }
        }

        Button(
            onClick = ::submitProtect,
            enabled = enabled && userPasswordRaw.isNotEmpty() && confirmPasswordRaw.isNotEmpty(),
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 52.dp),
        ) {
            Icon(
                imageVector = Icons.Outlined.Lock,
                contentDescription = null,
                modifier = Modifier.size(20.dp),
            )
            Spacer(modifier = Modifier.width(8.dp))
            Text(text = "Protect with AES-256")
        }
    }
}

@Composable
private fun PasswordStrengthIndicator(strength: PasswordStrength) {
    val (label, fraction, color) = when (strength) {
        PasswordStrength.EMPTY -> Triple("", 0f, MaterialTheme.colorScheme.outline)
        PasswordStrength.WEAK -> Triple("Weak password", 0.33f, MaterialTheme.colorScheme.error)
        PasswordStrength.FAIR -> Triple("Fair password", 0.66f, MaterialTheme.colorScheme.tertiary)
        PasswordStrength.STRONG -> Triple("Strong password", 1.0f, MaterialTheme.colorScheme.primary)
    }

    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        LinearProgressIndicator(
            progress = { fraction },
            modifier = Modifier.fillMaxWidth(),
            color = color,
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = color,
        )
    }
}

@Composable
private fun PermissionCheckboxRow(
    label: String,
    checked: Boolean,
    enabled: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .toggleable(
                value = checked,
                enabled = enabled,
                role = Role.Checkbox,
                onValueChange = onCheckedChange,
            ),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Checkbox(
            checked = checked,
            onCheckedChange = null,
            enabled = enabled,
        )
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface,
        )
    }
}

@Composable
private fun UnlockTabContent(
    isPasswordProtected: Boolean,
    validationError: String?,
    unlockError: PdfError?,
    enabled: Boolean,
    onUnlock: (PdfPassword) -> Unit,
) {
    var currentPasswordRaw by remember { mutableStateOf("") }
    var showPassword by remember { mutableStateOf(false) }

    DisposableEffect(Unit) {
        onDispose {
            currentPasswordRaw = ""
        }
    }

    fun submitUnlock() {
        if (!enabled) return
        val pwd = PdfPassword.from(currentPasswordRaw)
        currentPasswordRaw = ""
        onUnlock(pwd)
    }

    val errorCopy = unlockError?.toUserMessage() ?: validationError

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(
            text = "Unlock PDF",
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Text(
            text = if (isPasswordProtected) {
                "Enter the document's current password to remove encryption and save an unlocked copy."
            } else {
                "This PDF does not appear to require an open password. If it has owner restrictions, enter its password below to save an unlocked copy."
            },
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        OutlinedTextField(
            value = currentPasswordRaw,
            onValueChange = { currentPasswordRaw = it },
            modifier = Modifier.fillMaxWidth(),
            enabled = enabled,
            label = { Text(text = "Current password") },
            singleLine = true,
            isError = !errorCopy.isNullOrBlank(),
            supportingText = if (!errorCopy.isNullOrBlank()) {
                {
                    Text(
                        text = errorCopy,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            } else {
                null
            },
            visualTransformation = if (showPassword) {
                VisualTransformation.None
            } else {
                PasswordVisualTransformation()
            },
            trailingIcon = {
                IconButton(
                    onClick = { showPassword = !showPassword },
                    modifier = Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp),
                ) {
                    Icon(
                        imageVector = if (showPassword) {
                            Icons.Outlined.VisibilityOff
                        } else {
                            Icons.Outlined.Visibility
                        },
                        contentDescription = if (showPassword) "Hide password" else "Show password",
                    )
                }
            },
            keyboardOptions = KeyboardOptions(
                keyboardType = KeyboardType.Password,
                imeAction = ImeAction.Done,
                autoCorrectEnabled = false,
            ),
            keyboardActions = KeyboardActions(onDone = { submitUnlock() }),
        )

        Button(
            onClick = ::submitUnlock,
            enabled = enabled && currentPasswordRaw.isNotEmpty(),
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 52.dp),
        ) {
            Icon(
                imageVector = Icons.Outlined.LockOpen,
                contentDescription = null,
                modifier = Modifier.size(20.dp),
            )
            Spacer(modifier = Modifier.width(8.dp))
            Text(text = "Unlock & Stage Copy")
        }
    }
}

@Composable
private fun RemoveMetadataTabContent(
    metadata: DocumentMetadataSnapshot,
    isMetadataLocked: Boolean,
    enabled: Boolean,
    onRequestInspectPassword: () -> Unit,
    onStripMetadata: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(
            text = "Detected document metadata",
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface,
        )

        Surface(
            shape = MaterialTheme.shapes.medium,
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (isMetadataLocked) {
                    Text(
                        text = "This PDF is password-protected. Unlock it to inspect existing metadata fields, or tap Remove Metadata below to enter the password and clean it directly.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    OutlinedButton(
                        onClick = onRequestInspectPassword,
                        enabled = enabled,
                        modifier = Modifier.heightIn(min = 48.dp),
                    ) {
                        Text(text = "Enter Password to Inspect")
                    }
                } else if (!metadata.hasAnyField) {
                    Text(
                        text = "No standard Info fields (Title, Author, Creator, Producer) were detected. You can still run cleanup to clear any hidden XMP metadata streams.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else {
                    metadata.nonEmptyFields.forEachIndexed { index, (fieldLabel, value) ->
                        if (index > 0) {
                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                        }
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                text = fieldLabel,
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Text(
                                text = value,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                        }
                    }
                }
            }
        }

        Surface(
            shape = MaterialTheme.shapes.medium,
            color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.55f),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(12.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.Top,
            ) {
                Icon(
                    imageVector = Icons.Outlined.Info,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSecondaryContainer,
                    modifier = Modifier.size(20.dp),
                )
                Text(
                    text = "Clears Info and XMP metadata; does not guarantee removal of attachments, comments, or prior incremental revisions.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                )
            }
        }

        Button(
            onClick = onStripMetadata,
            enabled = enabled,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 52.dp),
        ) {
            Icon(
                imageVector = Icons.Outlined.CleaningServices,
                contentDescription = null,
                modifier = Modifier.size(20.dp),
            )
            Spacer(modifier = Modifier.width(8.dp))
            Text(text = "Remove Metadata & Save Copy")
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun PendingUtilityOutputCard(
    pending: PendingPdfOutput,
    warnings: List<String>,
    enabled: Boolean,
    onSaveCopy: () -> Unit,
    onDiscard: () -> Unit,
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.4f),
        ),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(
                    imageVector = Icons.Outlined.CheckCircle,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                )
                Text(
                    text = "${pending.operationLabel} ready",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
            }

            Text(
                text = "${pending.suggestedFileName} \u2022 ${formatFileSize(pending.byteSize)} \u2022 ${pending.pageCount} ${if (pending.pageCount == 1) "page" else "pages"}",
                style = QuireMonoTextStyle,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            warnings.forEach { warning ->
                WarningInlineRow(text = warning)
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Button(
                    onClick = onSaveCopy,
                    enabled = enabled,
                    modifier = Modifier.heightIn(min = 48.dp),
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Save,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(text = "Save a Copy")
                }

                OutlinedButton(
                    onClick = onDiscard,
                    enabled = enabled,
                    modifier = Modifier.heightIn(min = 48.dp),
                ) {
                    Icon(
                        imageVector = Icons.Outlined.DeleteOutline,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(text = "Discard")
                }
            }
        }
    }
}
