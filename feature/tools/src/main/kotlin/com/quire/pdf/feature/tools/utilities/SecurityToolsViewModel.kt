package com.quire.pdf.feature.tools.utilities

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.quire.pdf.core.common.PdfSourceResolver
import com.quire.pdf.core.common.QuireDispatchers
import com.quire.pdf.core.common.SafUriHelper
import com.quire.pdf.core.common.StagingAndPendingStore
import com.quire.pdf.core.model.EncryptionConfig
import com.quire.pdf.core.model.PdfError
import com.quire.pdf.core.model.PdfOperationProgress
import com.quire.pdf.core.model.PdfOperationStage
import com.quire.pdf.core.model.PdfPassword
import com.quire.pdf.core.model.PendingPdfOutput
import com.quire.pdf.core.model.QuireResult
import com.quire.pdf.core.pdfengine.PdfMutationEngine
import com.quire.pdf.core.pdfengine.PdfReadEngine
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class SecurityToolTab {
    PROTECT,
    UNLOCK,
    REMOVE_METADATA,
}

enum class PasswordStrength {
    EMPTY,
    WEAK,
    FAIR,
    STRONG,
}

/** Pure password strength estimator; never logs or retains input. */
fun evaluatePasswordStrength(raw: String): PasswordStrength {
    if (raw.isEmpty()) return PasswordStrength.EMPTY
    var score = 0
    if (raw.length >= 8) score++
    if (raw.length >= 12) score++
    if (raw.any { it.isLowerCase() } && raw.any { it.isUpperCase() }) score++
    if (raw.any { it.isDigit() }) score++
    if (raw.any { !it.isLetterOrDigit() }) score++
    return when {
        raw.length < 6 || score <= 1 -> PasswordStrength.WEAK
        score <= 3 -> PasswordStrength.FAIR
        else -> PasswordStrength.STRONG
    }
}

data class DocumentMetadataSnapshot(
    val title: String? = null,
    val author: String? = null,
    val subject: String? = null,
    val keywords: String? = null,
    val creator: String? = null,
    val producer: String? = null,
) {
    val nonEmptyFields: List<Pair<String, String>>
        get() = buildList {
            title?.takeIf { it.isNotBlank() }?.let { add("Title" to it) }
            author?.takeIf { it.isNotBlank() }?.let { add("Author" to it) }
            subject?.takeIf { it.isNotBlank() }?.let { add("Subject" to it) }
            keywords?.takeIf { it.isNotBlank() }?.let { add("Keywords" to it) }
            creator?.takeIf { it.isNotBlank() }?.let { add("Creator" to it) }
            producer?.takeIf { it.isNotBlank() }?.let { add("Producer" to it) }
        }

    val hasAnyField: Boolean
        get() = nonEmptyFields.isNotEmpty()
}

enum class PendingPasswordPurpose {
    INSPECT_METADATA,
    STRIP_METADATA,
}

data class SecurityToolsUiState(
    val sourceUriString: String? = null,
    val sourceDisplayName: String? = null,
    val sourceSizeBytes: Long? = null,
    val pageCount: Int? = null,
    val isPasswordProtected: Boolean = false,
    val isMetadataLocked: Boolean = false,
    val metadata: DocumentMetadataSnapshot = DocumentMetadataSnapshot(),
    val selectedTab: SecurityToolTab = SecurityToolTab.PROTECT,
    val allowPrinting: Boolean = true,
    val allowCopyingText: Boolean = true,
    val validationError: String? = null,
    val unlockError: PdfError? = null,
    val pendingOutput: PendingPdfOutput? = null,
    val pendingWarnings: List<String> = emptyList(),
    val operationProgress: PdfOperationProgress? = null,
    val activeOperationTitle: String? = null,
    val passwordPromptPurpose: PendingPasswordPurpose? = null,
    val passwordPromptError: PdfError? = null,
    val exportedBytes: Long? = null,
    val exportedUriString: String? = null,
    val exportedOperationLabel: String? = null,
    val error: PdfError? = null,
    val isInspecting: Boolean = false,
) {
    val hasSource: Boolean
        get() = !sourceUriString.isNullOrBlank()

    val hasUnsavedPendingOutput: Boolean
        get() = pendingOutput != null

    val isBusy: Boolean
        get() = operationProgress != null || isInspecting
}

class SecurityToolsViewModel(
    private val sourceResolver: PdfSourceResolver,
    private val readEngine: PdfReadEngine,
    private val mutationEngine: PdfMutationEngine,
    private val stagingStore: StagingAndPendingStore,
    private val safUriHelper: SafUriHelper,
    private val dispatchers: QuireDispatchers,
    initialUriString: String? = null,
) : ViewModel() {

    private val _uiState = MutableStateFlow(SecurityToolsUiState())
    val uiState: StateFlow<SecurityToolsUiState> = _uiState.asStateFlow()

    private var activeJob: Job? = null
    private var cancelledByUser: Boolean = false

    init {
        if (!initialUriString.isNullOrBlank()) {
            selectSource(initialUriString)
        }
    }

    fun selectSource(uriString: String) {
        if (uriString.isBlank()) return
        val previousPendingId = _uiState.value.pendingOutput?.id
        cancelActiveJobInternal(userInitiated = false)

        activeJob = viewModelScope.launch {
            _uiState.update {
                SecurityToolsUiState(
                    sourceUriString = uriString,
                    selectedTab = it.selectedTab,
                    allowPrinting = it.allowPrinting,
                    allowCopyingText = it.allowCopyingText,
                    isInspecting = true,
                )
            }

            if (previousPendingId != null) {
                runCatching { stagingStore.discardPending(previousPendingId) }
            }

            inspectSourceInternal(uriString = uriString, password = null, autoSelectUnlockIfLocked = true)
        }
    }

    fun inspectWithPassword(password: PdfPassword) {
        val uriString = _uiState.value.sourceUriString
        if (uriString.isNullOrBlank() || _uiState.value.isBusy) {
            password.clear()
            return
        }
        cancelledByUser = false
        val job = viewModelScope.launch {
            try {
                _uiState.update {
                    it.copy(
                        isInspecting = true,
                        passwordPromptError = null,
                        error = null,
                    )
                }
                inspectSourceInternal(
                    uriString = uriString,
                    password = password,
                    autoSelectUnlockIfLocked = false,
                )
            } finally {
                password.clear()
            }
        }
        job.invokeOnCompletion { password.clear() }
        activeJob = job
    }

    private suspend fun inspectSourceInternal(
        uriString: String,
        password: PdfPassword?,
        autoSelectUnlockIfLocked: Boolean,
    ) {
        try {
            val uri = Uri.parse(uriString)
            val (displayName, fileSize) = withContext(dispatchers.io) {
                safUriHelper.queryDisplayName(uri) to safUriHelper.queryFileSizeBytes(uri)
            }

            _uiState.update {
                it.copy(
                    sourceDisplayName = displayName,
                    sourceSizeBytes = fileSize,
                )
            }

            when (val resolvedResult = sourceResolver.resolveSeekable(uri)) {
                is QuireResult.Failure -> {
                    _uiState.update {
                        it.copy(
                            isInspecting = false,
                            error = resolvedResult.error,
                        )
                    }
                }

                is QuireResult.Success -> {
                    resolvedResult.data.use { resolvedSource ->
                        when (val openResult = readEngine.openSession(resolvedSource, password)) {
                            is QuireResult.Success -> {
                                val info = openResult.data.use { it.info }
                                _uiState.update { state ->
                                    state.copy(
                                        sourceDisplayName = resolvedSource.displayName.ifBlank { displayName },
                                        sourceSizeBytes = resolvedSource.byteSize ?: fileSize,
                                        pageCount = info.pageCount,
                                        isPasswordProtected = info.isPasswordProtected || password != null,
                                        isMetadataLocked = false,
                                        metadata = DocumentMetadataSnapshot(
                                            title = info.title,
                                            author = info.author,
                                            subject = info.subject,
                                            keywords = info.keywords,
                                            creator = info.creator,
                                            producer = info.producer,
                                        ),
                                        passwordPromptPurpose = null,
                                        passwordPromptError = null,
                                        isInspecting = false,
                                        error = null,
                                    )
                                }
                            }

                            is QuireResult.Failure -> {
                                when (val err = openResult.error) {
                                    is PdfError.PasswordRequired -> {
                                        _uiState.update { state ->
                                            state.copy(
                                                sourceDisplayName = resolvedSource.displayName.ifBlank { displayName },
                                                sourceSizeBytes = resolvedSource.byteSize ?: fileSize,
                                                isPasswordProtected = true,
                                                isMetadataLocked = true,
                                                metadata = DocumentMetadataSnapshot(),
                                                selectedTab = if (autoSelectUnlockIfLocked) {
                                                    SecurityToolTab.UNLOCK
                                                } else {
                                                    state.selectedTab
                                                },
                                                isInspecting = false,
                                                error = null,
                                            )
                                        }
                                    }

                                    PdfError.InvalidPassword -> {
                                        _uiState.update { state ->
                                            state.copy(
                                                isPasswordProtected = true,
                                                isMetadataLocked = true,
                                                passwordPromptPurpose = PendingPasswordPurpose.INSPECT_METADATA,
                                                passwordPromptError = err,
                                                isInspecting = false,
                                            )
                                        }
                                    }

                                    else -> {
                                        _uiState.update {
                                            it.copy(
                                                isInspecting = false,
                                                error = err,
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        } catch (ce: CancellationException) {
            _uiState.update { it.copy(isInspecting = false) }
            throw ce
        } catch (_: Throwable) {
            _uiState.update {
                it.copy(
                    isInspecting = false,
                    error = PdfError.Unknown("Could not inspect this PDF."),
                )
            }
        }
    }

    fun selectTab(tab: SecurityToolTab) {
        _uiState.update {
            it.copy(
                selectedTab = tab,
                validationError = null,
                unlockError = null,
                error = null,
            )
        }
    }

    fun setAllowPrinting(allow: Boolean) {
        _uiState.update { it.copy(allowPrinting = allow) }
    }

    fun setAllowCopyingText(allow: Boolean) {
        _uiState.update { it.copy(allowCopyingText = allow) }
    }

    fun requestInspectMetadataPassword() {
        _uiState.update {
            it.copy(
                passwordPromptPurpose = PendingPasswordPurpose.INSPECT_METADATA,
                passwordPromptError = null,
            )
        }
    }

    fun dismissPasswordPrompt() {
        _uiState.update {
            it.copy(
                passwordPromptPurpose = null,
                passwordPromptError = null,
            )
        }
    }

    fun submitPasswordPrompt(password: PdfPassword) {
        when (_uiState.value.passwordPromptPurpose) {
            PendingPasswordPurpose.INSPECT_METADATA -> inspectWithPassword(password)
            PendingPasswordPurpose.STRIP_METADATA -> stripMetadata(password)
            null -> password.clear()
        }
    }

    /**
     * Encrypts the selected PDF with AES-256.
     * Validates password non-empty and confirmation match before invoking the engine.
     * Always zeroes all [PdfPassword] buffers on validation failure, completion, error, or cancel.
     */
    fun protectPdf(
        userPassword: PdfPassword,
        confirmPassword: PdfPassword,
        existingPassword: PdfPassword? = null,
    ) {
        val currentState = _uiState.value
        val uriString = currentState.sourceUriString
        if (uriString.isNullOrBlank() || currentState.isBusy) {
            userPassword.clear()
            confirmPassword.clear()
            existingPassword?.clear()
            return
        }

        val userChars = userPassword.asCharArrayCopy()
        val confirmChars = confirmPassword.asCharArrayCopy()
        val isEmpty = userChars.isEmpty()
        val matches = userChars.contentEquals(confirmChars)
        val ownerPassword = if (!isEmpty && matches) PdfPassword(userChars) else null
        userChars.fill('\u0000')
        confirmChars.fill('\u0000')
        confirmPassword.clear()

        if (isEmpty) {
            userPassword.clear()
            ownerPassword?.clear()
            existingPassword?.clear()
            _uiState.update {
                it.copy(validationError = "Enter a password to protect this PDF.")
            }
            return
        }

        if (!matches) {
            userPassword.clear()
            ownerPassword?.clear()
            existingPassword?.clear()
            _uiState.update {
                it.copy(validationError = "Passwords do not match.")
            }
            return
        }

        val previousPendingId = currentState.pendingOutput?.id
        val config = EncryptionConfig(
            userPassword = userPassword,
            ownerPassword = ownerPassword!!,
            allowPrinting = currentState.allowPrinting,
            allowCopyingText = currentState.allowCopyingText,
        )

        cancelledByUser = false
        val job = viewModelScope.launch {
            try {
                _uiState.update {
                    it.copy(
                        validationError = null,
                        unlockError = null,
                        error = null,
                        pendingOutput = null,
                        pendingWarnings = emptyList(),
                        exportedBytes = null,
                        exportedUriString = null,
                        exportedOperationLabel = null,
                        operationProgress = PdfOperationProgress(PdfOperationStage.PREPARING),
                        activeOperationTitle = "Encrypting PDF (AES-256)",
                    )
                }

                if (previousPendingId != null) {
                    runCatching { stagingStore.discardPending(previousPendingId) }
                }

                val result = mutationEngine.encrypt(
                    sourceUri = Uri.parse(uriString),
                    config = config,
                    existingPassword = existingPassword,
                ) { progress ->
                    updateProgressIfActive(progress)
                }

                when (result) {
                    is QuireResult.Success -> {
                        val mergedWarnings = (result.warnings + result.data.warnings).distinct()
                        _uiState.update {
                            it.copy(
                                pendingOutput = result.data,
                                pendingWarnings = mergedWarnings,
                                operationProgress = null,
                                activeOperationTitle = null,
                                error = null,
                            )
                        }
                    }

                    is QuireResult.Failure -> {
                        _uiState.update {
                            it.copy(
                                error = result.error,
                                operationProgress = null,
                                activeOperationTitle = null,
                            )
                        }
                    }
                }
            } catch (ce: CancellationException) {
                handleCancellation()
                throw ce
            } finally {
                config.userPassword.clear()
                config.ownerPassword.clear()
                existingPassword?.clear()
            }
        }
        job.invokeOnCompletion {
            config.userPassword.clear()
            config.ownerPassword.clear()
            existingPassword?.clear()
        }
        activeJob = job
    }

    /**
     * Unlocks a password-protected PDF using [currentPassword] and stages an unlocked copy.
     * Always clears [currentPassword] immediately after mutation or error.
     */
    fun unlockPdf(currentPassword: PdfPassword) {
        val currentState = _uiState.value
        val uriString = currentState.sourceUriString
        if (uriString.isNullOrBlank() || currentState.isBusy) {
            currentPassword.clear()
            return
        }

        if (currentPassword.isEmpty()) {
            currentPassword.clear()
            _uiState.update {
                it.copy(validationError = "Enter the current password to unlock this PDF.")
            }
            return
        }

        val previousPendingId = currentState.pendingOutput?.id
        cancelledByUser = false
        val job = viewModelScope.launch {
            try {
                _uiState.update {
                    it.copy(
                        validationError = null,
                        unlockError = null,
                        error = null,
                        pendingOutput = null,
                        pendingWarnings = emptyList(),
                        exportedBytes = null,
                        exportedUriString = null,
                        exportedOperationLabel = null,
                        operationProgress = PdfOperationProgress(PdfOperationStage.PREPARING),
                        activeOperationTitle = "Unlocking PDF",
                    )
                }

                if (previousPendingId != null) {
                    runCatching { stagingStore.discardPending(previousPendingId) }
                }

                val result = mutationEngine.decrypt(
                    sourceUri = Uri.parse(uriString),
                    currentPassword = currentPassword,
                ) { progress ->
                    updateProgressIfActive(progress)
                }

                when (result) {
                    is QuireResult.Success -> {
                        val mergedWarnings = (result.warnings + result.data.warnings).distinct()
                        _uiState.update {
                            it.copy(
                                pendingOutput = result.data,
                                pendingWarnings = mergedWarnings,
                                unlockError = null,
                                operationProgress = null,
                                activeOperationTitle = null,
                                error = null,
                            )
                        }
                    }

                    is QuireResult.Failure -> {
                        if (result.error == PdfError.InvalidPassword) {
                            _uiState.update {
                                it.copy(
                                    unlockError = PdfError.InvalidPassword,
                                    operationProgress = null,
                                    activeOperationTitle = null,
                                )
                            }
                        } else {
                            _uiState.update {
                                it.copy(
                                    error = result.error,
                                    operationProgress = null,
                                    activeOperationTitle = null,
                                )
                            }
                        }
                    }
                }
            } catch (ce: CancellationException) {
                handleCancellation()
                throw ce
            } finally {
                currentPassword.clear()
            }
        }
        job.invokeOnCompletion { currentPassword.clear() }
        activeJob = job
    }

    /**
     * Strips Info dictionary and XMP metadata streams and stages a clean copy.
     * Clears optional [password] immediately after completion or error.
     */
    fun stripMetadata(password: PdfPassword? = null) {
        val currentState = _uiState.value
        val uriString = currentState.sourceUriString
        if (uriString.isNullOrBlank() || currentState.isBusy) {
            password?.clear()
            return
        }

        val previousPendingId = currentState.pendingOutput?.id
        cancelledByUser = false
        val job = viewModelScope.launch {
            try {
                _uiState.update {
                    it.copy(
                        validationError = null,
                        error = null,
                        passwordPromptPurpose = null,
                        passwordPromptError = null,
                        pendingOutput = null,
                        pendingWarnings = emptyList(),
                        exportedBytes = null,
                        exportedUriString = null,
                        exportedOperationLabel = null,
                        operationProgress = PdfOperationProgress(PdfOperationStage.PREPARING),
                        activeOperationTitle = "Removing Document Metadata",
                    )
                }

                if (previousPendingId != null) {
                    runCatching { stagingStore.discardPending(previousPendingId) }
                }

                val result = mutationEngine.stripMetadata(
                    sourceUri = Uri.parse(uriString),
                    password = password,
                ) { progress ->
                    updateProgressIfActive(progress)
                }

                when (result) {
                    is QuireResult.Success -> {
                        val mergedWarnings = (result.warnings + result.data.warnings).distinct()
                        _uiState.update {
                            it.copy(
                                pendingOutput = result.data,
                                pendingWarnings = mergedWarnings,
                                operationProgress = null,
                                activeOperationTitle = null,
                                error = null,
                            )
                        }
                    }

                    is QuireResult.Failure -> {
                        when (val err = result.error) {
                            is PdfError.PasswordRequired -> {
                                _uiState.update {
                                    it.copy(
                                        passwordPromptPurpose = PendingPasswordPurpose.STRIP_METADATA,
                                        passwordPromptError = null,
                                        operationProgress = null,
                                        activeOperationTitle = null,
                                    )
                                }
                            }

                            PdfError.InvalidPassword -> {
                                _uiState.update {
                                    it.copy(
                                        passwordPromptPurpose = PendingPasswordPurpose.STRIP_METADATA,
                                        passwordPromptError = err,
                                        operationProgress = null,
                                        activeOperationTitle = null,
                                    )
                                }
                            }

                            else -> {
                                _uiState.update {
                                    it.copy(
                                        error = err,
                                        operationProgress = null,
                                        activeOperationTitle = null,
                                    )
                                }
                            }
                        }
                    }
                }
            } catch (ce: CancellationException) {
                handleCancellation()
                throw ce
            } finally {
                password?.clear()
            }
        }
        job.invokeOnCompletion { password?.clear() }
        activeJob = job
    }

    fun exportPendingToUri(destinationUriString: String) {
        val currentState = _uiState.value
        val pending = currentState.pendingOutput ?: return
        if (currentState.isBusy || destinationUriString.isBlank()) return

        cancelledByUser = false
        activeJob = viewModelScope.launch {
            try {
                _uiState.update {
                    it.copy(
                        error = null,
                        operationProgress = PdfOperationProgress(PdfOperationStage.EXPORTING),
                        activeOperationTitle = "Saving Copy",
                    )
                }

                val result = stagingStore.exportPendingToUri(
                    pendingId = pending.id,
                    destinationUri = Uri.parse(destinationUriString),
                ) { progress ->
                    updateProgressIfActive(progress)
                }

                when (result) {
                    is QuireResult.Success -> {
                        _uiState.update {
                            it.copy(
                                pendingOutput = null,
                                pendingWarnings = emptyList(),
                                exportedBytes = result.data,
                                exportedUriString = destinationUriString,
                                exportedOperationLabel = pending.operationLabel,
                                operationProgress = null,
                                activeOperationTitle = null,
                                error = null,
                            )
                        }
                    }

                    is QuireResult.Failure -> {
                        // Retain pendingOutput for retry/discard (ADR-004).
                        _uiState.update {
                            it.copy(
                                error = result.error,
                                operationProgress = null,
                                activeOperationTitle = null,
                            )
                        }
                    }
                }
            } catch (ce: CancellationException) {
                handleCancellation()
                throw ce
            }
        }
    }

    fun discardPendingOutput() {
        val pendingId = _uiState.value.pendingOutput?.id
        _uiState.update {
            it.copy(
                pendingOutput = null,
                pendingWarnings = emptyList(),
                error = null,
            )
        }
        if (pendingId != null) {
            viewModelScope.launch {
                runCatching { stagingStore.discardPending(pendingId) }
            }
        }
    }

    fun cancelActiveOperation() {
        cancelActiveJobInternal(userInitiated = true)
    }

    fun clearError() {
        _uiState.update {
            it.copy(
                error = null,
                validationError = null,
                unlockError = null,
            )
        }
    }

    private fun updateProgressIfActive(progress: PdfOperationProgress) {
        _uiState.update { state ->
            if (state.operationProgress != null) {
                state.copy(operationProgress = progress)
            } else {
                state
            }
        }
    }

    private fun handleCancellation() {
        val wasUserCancel = cancelledByUser
        _uiState.update {
            it.copy(
                operationProgress = null,
                activeOperationTitle = null,
                isInspecting = false,
                error = if (wasUserCancel) PdfError.Cancelled else it.error,
            )
        }
    }

    private fun cancelActiveJobInternal(userInitiated: Boolean) {
        cancelledByUser = userInitiated
        activeJob?.cancel()
        activeJob = null
    }

    companion object {
        fun factory(
            sourceResolver: PdfSourceResolver,
            readEngine: PdfReadEngine,
            mutationEngine: PdfMutationEngine,
            stagingStore: StagingAndPendingStore,
            safUriHelper: SafUriHelper,
            dispatchers: QuireDispatchers,
            initialUriString: String? = null,
        ): ViewModelProvider.Factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                require(modelClass.isAssignableFrom(SecurityToolsViewModel::class.java)) {
                    "Unsupported ViewModel class: ${modelClass.name}"
                }
                return SecurityToolsViewModel(
                    sourceResolver = sourceResolver,
                    readEngine = readEngine,
                    mutationEngine = mutationEngine,
                    stagingStore = stagingStore,
                    safUriHelper = safUriHelper,
                    dispatchers = dispatchers,
                    initialUriString = initialUriString,
                ) as T
            }
        }
    }
}
