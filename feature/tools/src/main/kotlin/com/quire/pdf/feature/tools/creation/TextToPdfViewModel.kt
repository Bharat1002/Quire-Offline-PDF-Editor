package com.quire.pdf.feature.tools.creation

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.quire.pdf.core.common.QuireDispatchers
import com.quire.pdf.core.common.StagingAndPendingStore
import com.quire.pdf.core.model.PageMargin
import com.quire.pdf.core.model.PdfError
import com.quire.pdf.core.model.PdfOperationProgress
import com.quire.pdf.core.model.PdfOperationStage
import com.quire.pdf.core.model.PdfPageSize
import com.quire.pdf.core.model.PendingPdfOutput
import com.quire.pdf.core.model.QuireResult
import com.quire.pdf.core.model.TextToPdfRequest
import com.quire.pdf.core.pdfengine.PdfMutationEngine
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class TextEditorTab {
    WRITE,
    PREVIEW,
}

enum class TextFormatAction {
    HEADING_1,
    HEADING_2,
    BOLD,
    ITALIC,
    BULLET_LIST,
    NUMBERED_LIST,
    DIVIDER,
}

data class TextFormatResult(
    val text: String,
    val selectionStart: Int,
    val selectionEnd: Int,
)

data class TextToPdfUiState(
    val title: String = "",
    val bodyText: String = "",
    val activeTab: TextEditorTab = TextEditorTab.WRITE,
    val pageSize: PdfPageSize = PdfPageSize.A4,
    val margin: PageMargin = PageMargin.NORMAL,
    val isGenerating: Boolean = false,
    val isExporting: Boolean = false,
    val progress: PdfOperationProgress? = null,
    val pendingOutput: PendingPdfOutput? = null,
    val savedUriString: String? = null,
    val error: PdfError? = null,
    val exportError: PdfError? = null,
) {
    val hasContent: Boolean
        get() = title.isNotBlank() || bodyText.isNotBlank()

    val canGenerate: Boolean
        get() = hasContent && !isGenerating && !isExporting

    val hasUnsavedPendingOutput: Boolean
        get() = pendingOutput != null && savedUriString.isNullOrBlank()

    val suggestedFileName: String
        get() = sanitizeSuggestedPdfFileName(
            rawName = title,
            fallback = DEFAULT_NOTE_PDF_NAME,
        )

    companion object {
        const val DEFAULT_NOTE_PDF_NAME: String = "Quire_Note.pdf"
    }
}

class TextToPdfViewModel(
    private val mutationEngine: PdfMutationEngine,
    private val stagingStore: StagingAndPendingStore,
    private val dispatchers: QuireDispatchers,
) : ViewModel() {

    private val _uiState = MutableStateFlow(TextToPdfUiState())
    val uiState: StateFlow<TextToPdfUiState> = _uiState.asStateFlow()

    private var activeOperationJob: Job? = null

    fun updateTitle(title: String) {
        _uiState.update { it.copy(title = title, error = null) }
    }

    fun updateBodyText(bodyText: String) {
        _uiState.update { it.copy(bodyText = bodyText, error = null) }
    }

    fun applyFormat(
        action: TextFormatAction,
        selectionStart: Int,
        selectionEnd: Int,
    ): TextFormatResult {
        val currentText = _uiState.value.bodyText
        val result = applyTextFormat(
            text = currentText,
            selectionStart = selectionStart,
            selectionEnd = selectionEnd,
            action = action,
        )
        _uiState.update { it.copy(bodyText = result.text, error = null) }
        return result
    }

    fun selectTab(tab: TextEditorTab) {
        _uiState.update { it.copy(activeTab = tab) }
    }

    fun setPageSize(pageSize: PdfPageSize) {
        val supported = when (pageSize) {
            PdfPageSize.A4, PdfPageSize.LETTER -> pageSize
            PdfPageSize.FIT_TO_IMAGE -> PdfPageSize.A4
        }
        _uiState.update { it.copy(pageSize = supported) }
    }

    fun setMargin(margin: PageMargin) {
        val supported = when (margin) {
            PageMargin.SMALL, PageMargin.NORMAL -> margin
            PageMargin.NONE -> PageMargin.SMALL
        }
        _uiState.update { it.copy(margin = supported) }
    }

    fun generatePdf() {
        val snapshot = _uiState.value
        if (snapshot.isGenerating || snapshot.isExporting) return

        if (!snapshot.hasContent) {
            _uiState.update {
                it.copy(error = PdfError.Unknown("Enter a title or note text before creating a PDF."))
            }
            return
        }

        discardStaleUnsavedPendingIfPresent()

        val request = TextToPdfRequest(
            title = snapshot.title.trim(),
            bodyText = snapshot.bodyText,
            pageSize = snapshot.pageSize,
            margin = snapshot.margin,
            suggestedFileName = snapshot.suggestedFileName,
        )

        activeOperationJob?.cancel()
        _uiState.update {
            it.copy(
                isGenerating = true,
                progress = PdfOperationProgress(stage = PdfOperationStage.PREPARING),
                pendingOutput = null,
                savedUriString = null,
                error = null,
                exportError = null,
            )
        }

        activeOperationJob = viewModelScope.launch(dispatchers.io) {
            try {
                val result = mutationEngine.createFromText(request) { progress ->
                    _uiState.update { state ->
                        if (state.isGenerating) state.copy(progress = progress) else state
                    }
                }
                when (result) {
                    is QuireResult.Success -> {
                        _uiState.update {
                            it.copy(
                                isGenerating = false,
                                progress = null,
                                pendingOutput = result.data,
                                savedUriString = null,
                                error = null,
                                exportError = null,
                            )
                        }
                    }
                    is QuireResult.Failure -> {
                        _uiState.update {
                            it.copy(
                                isGenerating = false,
                                progress = null,
                                error = result.error,
                            )
                        }
                    }
                }
            } catch (ce: CancellationException) {
                _uiState.update {
                    it.copy(
                        isGenerating = false,
                        progress = null,
                        error = PdfError.Cancelled,
                    )
                }
                throw ce
            }
        }
    }

    fun exportPendingToUri(destinationUri: Uri) {
        val snapshot = _uiState.value
        val pending = snapshot.pendingOutput ?: return
        if (snapshot.isGenerating || snapshot.isExporting) return

        activeOperationJob?.cancel()
        _uiState.update {
            it.copy(
                isExporting = true,
                progress = PdfOperationProgress(stage = PdfOperationStage.EXPORTING),
                exportError = null,
            )
        }

        activeOperationJob = viewModelScope.launch(dispatchers.io) {
            try {
                val result = stagingStore.exportPendingToUri(
                    pendingId = pending.id,
                    destinationUri = destinationUri,
                ) { progress ->
                    _uiState.update { state ->
                        if (state.isExporting) state.copy(progress = progress) else state
                    }
                }
                when (result) {
                    is QuireResult.Success -> {
                        _uiState.update {
                            it.copy(
                                isExporting = false,
                                progress = null,
                                savedUriString = destinationUri.toString(),
                                exportError = null,
                            )
                        }
                    }
                    is QuireResult.Failure -> {
                        // Retain pendingOutput on failure so user can retry saving.
                        _uiState.update {
                            it.copy(
                                isExporting = false,
                                progress = null,
                                exportError = result.error,
                            )
                        }
                    }
                }
            } catch (ce: CancellationException) {
                _uiState.update {
                    it.copy(
                        isExporting = false,
                        progress = null,
                        exportError = PdfError.Cancelled,
                    )
                }
                throw ce
            }
        }
    }

    fun cancelOperation() {
        val wasGenerating = _uiState.value.isGenerating
        val wasExporting = _uiState.value.isExporting
        if (!wasGenerating && !wasExporting) return

        activeOperationJob?.cancel()
        activeOperationJob = null

        _uiState.update {
            it.copy(
                isGenerating = false,
                isExporting = false,
                progress = null,
                error = if (wasGenerating) PdfError.Cancelled else it.error,
                exportError = if (wasExporting) PdfError.Cancelled else it.exportError,
            )
        }
    }

    fun discardPendingOutput() {
        val pending = _uiState.value.pendingOutput
        val wasSaved = !_uiState.value.savedUriString.isNullOrBlank()
        _uiState.update {
            it.copy(
                pendingOutput = null,
                savedUriString = null,
                error = null,
                exportError = null,
            )
        }
        if (pending != null && !wasSaved) {
            viewModelScope.launch(dispatchers.io) {
                stagingStore.discardPending(pending.id)
            }
        }
    }

    fun returnToEditing() {
        discardPendingOutput()
    }

    fun dismissError() {
        _uiState.update { it.copy(error = null) }
    }

    fun dismissExportError() {
        _uiState.update { it.copy(exportError = null) }
    }

    private fun discardStaleUnsavedPendingIfPresent() {
        val current = _uiState.value
        val stale = current.pendingOutput
        if (stale != null && current.savedUriString.isNullOrBlank()) {
            viewModelScope.launch(dispatchers.io) {
                stagingStore.discardPending(stale.id)
            }
        }
    }

    override fun onCleared() {
        activeOperationJob?.cancel()
        super.onCleared()
    }
}

class TextToPdfViewModelFactory(
    private val mutationEngine: PdfMutationEngine,
    private val stagingStore: StagingAndPendingStore,
    private val dispatchers: QuireDispatchers,
) : ViewModelProvider.Factory {
    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: Class<T>): T {
        require(modelClass.isAssignableFrom(TextToPdfViewModel::class.java)) {
            "Unknown ViewModel class: ${modelClass.name}"
        }
        return TextToPdfViewModel(
            mutationEngine = mutationEngine,
            stagingStore = stagingStore,
            dispatchers = dispatchers,
        ) as T
    }
}

private val NUMBERED_PREFIX_REGEX = Regex("""^(\d+)\.\s+""")
private val ANY_LINE_PREFIX_REGEX = Regex("""^(##\s+|#\s+|-\s+|\*\s+|•\s+|\d+[.)]\s+)""")

/**
 * Pure formatting helper inserting or toggling lightweight Markdown-subset syntax
 * understood natively by `PdfMutationEngine.createFromText`.
 */
fun applyTextFormat(
    text: String,
    selectionStart: Int,
    selectionEnd: Int,
    action: TextFormatAction,
): TextFormatResult {
    val start = minOf(selectionStart, selectionEnd).coerceIn(0, text.length)
    val end = maxOf(selectionStart, selectionEnd).coerceIn(start, text.length)

    return when (action) {
        TextFormatAction.BOLD -> wrapSelection(text, start, end, marker = "**")
        TextFormatAction.ITALIC -> wrapSelection(text, start, end, marker = "*")
        TextFormatAction.HEADING_1 -> toggleLinePrefix(text, start, end, targetPrefix = "# ")
        TextFormatAction.HEADING_2 -> toggleLinePrefix(text, start, end, targetPrefix = "## ")
        TextFormatAction.BULLET_LIST -> toggleLinePrefix(text, start, end, targetPrefix = "- ")
        TextFormatAction.NUMBERED_LIST -> {
            val lineStart = findLineStart(text, start)
            val nextNumber = inferNextListNumber(text, lineStart)
            toggleLinePrefix(text, start, end, targetPrefix = "$nextNumber. ")
        }
        TextFormatAction.DIVIDER -> insertDivider(text, start, end)
    }
}

private fun wrapSelection(
    text: String,
    start: Int,
    end: Int,
    marker: String,
): TextFormatResult {
    val selected = text.substring(start, end)
    val before = text.substring(0, start)
    val after = text.substring(end)

    return if (selected.isEmpty()) {
        val updated = "$before$marker$marker$after"
        val cursor = start + marker.length
        TextFormatResult(updated, cursor, cursor)
    } else if (selected.startsWith(marker) && selected.endsWith(marker) && selected.length > marker.length * 2) {
        val unwrapped = selected.removePrefix(marker).removeSuffix(marker)
        val updated = "$before$unwrapped$after"
        TextFormatResult(updated, start, start + unwrapped.length)
    } else {
        val wrapped = "$marker$selected$marker"
        val updated = "$before$wrapped$after"
        TextFormatResult(updated, start + marker.length, start + marker.length + selected.length)
    }
}

private fun findLineStart(text: String, cursor: Int): Int {
    if (cursor <= 0) return 0
    val prevNewline = text.lastIndexOf('\n', cursor - 1)
    return if (prevNewline == -1) 0 else prevNewline + 1
}

private fun inferNextListNumber(text: String, currentLineStart: Int): Int {
    if (currentLineStart <= 1) return 1
    val prevLineEnd = currentLineStart - 1
    val prevLineStart = findLineStart(text, prevLineEnd)
    val prevLine = text.substring(prevLineStart, prevLineEnd).trimStart()
    val match = NUMBERED_PREFIX_REGEX.find(prevLine)
    return match?.groupValues?.getOrNull(1)?.toIntOrNull()?.plus(1) ?: 1
}

private fun toggleLinePrefix(
    text: String,
    start: Int,
    end: Int,
    targetPrefix: String,
): TextFormatResult {
    val lineStart = findLineStart(text, start)
    val lineTail = text.substring(lineStart)
    val before = text.substring(0, lineStart)

    return if (lineTail.startsWith(targetPrefix)) {
        val updated = before + lineTail.removePrefix(targetPrefix)
        val delta = -targetPrefix.length
        val newStart = (start + delta).coerceAtLeast(lineStart)
        val newEnd = (end + delta).coerceAtLeast(newStart)
        TextFormatResult(updated, newStart, newEnd)
    } else {
        val existingMatch = ANY_LINE_PREFIX_REGEX.find(lineTail)
        val strippedLength = existingMatch?.value?.length ?: 0
        val remainder = lineTail.substring(strippedLength)
        val updated = before + targetPrefix + remainder
        val delta = targetPrefix.length - strippedLength
        val newStart = (start + delta).coerceIn(lineStart, updated.length)
        val newEnd = (end + delta).coerceIn(newStart, updated.length)
        TextFormatResult(updated, newStart, newEnd)
    }
}

private fun insertDivider(
    text: String,
    start: Int,
    end: Int,
): TextFormatResult {
    val before = text.substring(0, start)
    val after = text.substring(end)
    val needsLeadingNewline = before.isNotEmpty() && !before.endsWith('\n')
    val insertion = buildString {
        if (needsLeadingNewline) append('\n')
        append("---\n")
    }
    val updated = "$before$insertion$after"
    val cursor = before.length + insertion.length
    return TextFormatResult(updated, cursor, cursor)
}

/**
 * Lightweight preview AST mirroring `TextDocumentParser` in `:core:pdf-engine`
 * so the Compose **Preview** tab renders faithfully offline.
 */
internal data class NotePreviewInlineRun(
    val text: String,
    val isBold: Boolean = false,
    val isItalic: Boolean = false,
)

internal sealed interface NotePreviewBlock {
    data class Title(val text: String) : NotePreviewBlock
    data class Heading1(val text: String) : NotePreviewBlock
    data class Heading2(val text: String) : NotePreviewBlock
    data object Divider : NotePreviewBlock
    data class BulletItem(val runs: List<NotePreviewInlineRun>) : NotePreviewBlock
    data class NumberedItem(val numberLabel: String, val runs: List<NotePreviewInlineRun>) : NotePreviewBlock
    data class Paragraph(val runs: List<NotePreviewInlineRun>) : NotePreviewBlock
    data object Spacer : NotePreviewBlock
}

private val PREVIEW_NUMBERED_REGEX = Regex("""^(\d+[.)])\s+(.+)$""")
private val PREVIEW_DIVIDER_REGEX = Regex("""^([-*_])\1{2,}\s*$""")

internal fun parseNotePreviewBlocks(title: String, bodyText: String): List<NotePreviewBlock> {
    val blocks = ArrayList<NotePreviewBlock>()
    val trimmedTitle = title.trim()
    if (trimmedTitle.isNotEmpty()) {
        blocks.add(NotePreviewBlock.Title(trimmedTitle))
    }

    val normalizedBody = bodyText.replace("\r\n", "\n").replace('\r', '\n')
    if (normalizedBody.isEmpty()) return blocks

    for (rawLine in normalizedBody.split('\n')) {
        val trimmed = rawLine.trim()
        when {
            trimmed.isEmpty() -> {
                if (blocks.isNotEmpty() && blocks.last() !is NotePreviewBlock.Spacer) {
                    blocks.add(NotePreviewBlock.Spacer)
                }
            }
            PREVIEW_DIVIDER_REGEX.matches(trimmed) -> {
                blocks.add(NotePreviewBlock.Divider)
            }
            trimmed.startsWith("## ") -> {
                blocks.add(NotePreviewBlock.Heading2(trimmed.removePrefix("## ").trim()))
            }
            trimmed.startsWith("# ") -> {
                blocks.add(NotePreviewBlock.Heading1(trimmed.removePrefix("# ").trim()))
            }
            trimmed.startsWith("- ") || trimmed.startsWith("* ") || trimmed.startsWith("• ") -> {
                blocks.add(NotePreviewBlock.BulletItem(parsePreviewInlineRuns(trimmed.substring(2).trim())))
            }
            else -> {
                val numbered = PREVIEW_NUMBERED_REGEX.matchEntire(trimmed)
                if (numbered != null) {
                    blocks.add(
                        NotePreviewBlock.NumberedItem(
                            numberLabel = numbered.groupValues[1],
                            runs = parsePreviewInlineRuns(numbered.groupValues[2].trim()),
                        ),
                    )
                } else {
                    blocks.add(NotePreviewBlock.Paragraph(parsePreviewInlineRuns(rawLine.trimEnd())))
                }
            }
        }
    }

    while (blocks.lastOrNull() is NotePreviewBlock.Spacer) {
        blocks.removeAt(blocks.lastIndex)
    }
    return blocks
}

internal fun parsePreviewInlineRuns(line: String): List<NotePreviewInlineRun> {
    if (line.isEmpty()) return emptyList()
    val runs = ArrayList<NotePreviewInlineRun>()
    val buffer = StringBuilder()
    var index = 0
    val length = line.length

    fun flushPlain() {
        if (buffer.isNotEmpty()) {
            runs.add(NotePreviewInlineRun(buffer.toString()))
            buffer.clear()
        }
    }

    while (index < length) {
        when {
            line.startsWith("***", index) -> {
                val end = line.indexOf("***", index + 3)
                if (end > index + 3) {
                    flushPlain()
                    runs.add(
                        NotePreviewInlineRun(
                            text = line.substring(index + 3, end),
                            isBold = true,
                            isItalic = true,
                        ),
                    )
                    index = end + 3
                } else {
                    buffer.append(line[index])
                    index++
                }
            }
            line.startsWith("**", index) -> {
                val end = line.indexOf("**", index + 2)
                if (end > index + 2) {
                    flushPlain()
                    runs.add(
                        NotePreviewInlineRun(
                            text = line.substring(index + 2, end),
                            isBold = true,
                        ),
                    )
                    index = end + 2
                } else {
                    buffer.append(line[index])
                    index++
                }
            }
            line[index] == '*' -> {
                val end = line.indexOf('*', index + 1)
                if (end > index + 1 && !line.startsWith("**", index)) {
                    flushPlain()
                    runs.add(
                        NotePreviewInlineRun(
                            text = line.substring(index + 1, end),
                            isItalic = true,
                        ),
                    )
                    index = end + 1
                } else {
                    buffer.append(line[index])
                    index++
                }
            }
            else -> {
                buffer.append(line[index])
                index++
            }
        }
    }
    flushPlain()
    return runs
}
