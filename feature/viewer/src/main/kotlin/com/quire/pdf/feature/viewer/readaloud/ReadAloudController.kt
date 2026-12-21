package com.quire.pdf.feature.viewer.readaloud

import com.quire.pdf.core.model.QuireResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class ReadAloudStatus {
    IDLE,
    INITIALIZING,
    EXTRACTING_TEXT,
    SPEAKING,
    PAUSED,
    NO_TEXT_ON_PAGE,
    NO_OFFLINE_VOICE,
    UNAVAILABLE,
}

data class ReadAloudUiState(
    val isVisible: Boolean = false,
    val status: ReadAloudStatus = ReadAloudStatus.IDLE,
    val currentPageIndex: Int = 0,
    val totalPages: Int = 0,
    val speechRate: Float = 1.0f,
    val voiceLabel: String? = null,
    val message: String? = null,
) {
    val isPlaying: Boolean get() = status == ReadAloudStatus.SPEAKING
}

/**
 * Coordinates strictly offline page-by-page Read Aloud playback inside the PDF viewer.
 * Never requests network access or voice downloads.
 */
class ReadAloudController(
    private val scope: CoroutineScope,
    private val ttsBackend: OfflineTtsBackend,
    private val extractPageText: suspend (pageIndex: Int) -> QuireResult<String>,
    private val onNavigateToPage: (pageIndex: Int) -> Unit,
) {
    private val _uiState = MutableStateFlow(ReadAloudUiState())
    val uiState: StateFlow<ReadAloudUiState> = _uiState.asStateFlow()

    private var activeJob: Job? = null
    private var currentChunks: List<String> = emptyList()
    private var currentChunkIndex: Int = 0
    private var isReady: Boolean = false

    fun startFromPage(pageIndex: Int, totalPages: Int) {
        if (totalPages <= 0) return
        val clamped = pageIndex.coerceIn(0, totalPages - 1)
        _uiState.update {
            it.copy(
                isVisible = true,
                currentPageIndex = clamped,
                totalPages = totalPages,
                message = null,
            )
        }
        speakPage(clamped, totalPages)
    }

    fun togglePlayPause() {
        val state = _uiState.value
        when (state.status) {
            ReadAloudStatus.SPEAKING -> pause()
            ReadAloudStatus.PAUSED -> resumeCurrentChunk()
            ReadAloudStatus.NO_TEXT_ON_PAGE,
            ReadAloudStatus.IDLE,
            -> speakPage(state.currentPageIndex, state.totalPages)
            else -> Unit
        }
    }

    fun pause() {
        if (_uiState.value.status != ReadAloudStatus.SPEAKING) return
        ttsBackend.stop()
        _uiState.update { it.copy(status = ReadAloudStatus.PAUSED, message = null) }
    }

    fun nextPage() {
        val state = _uiState.value
        val next = state.currentPageIndex + 1
        if (next >= state.totalPages) {
            stopAndClose()
            return
        }
        onNavigateToPage(next)
        speakPage(next, state.totalPages)
    }

    fun previousPage() {
        val state = _uiState.value
        val prev = (state.currentPageIndex - 1).coerceAtLeast(0)
        onNavigateToPage(prev)
        speakPage(prev, state.totalPages)
    }

    fun cycleSpeed() {
        val current = _uiState.value.speechRate
        val idx = SPEED_PRESETS.indexOfFirst { kotlin.math.abs(it - current) < 0.05f }
        val nextRate = SPEED_PRESETS[(idx + 1) % SPEED_PRESETS.size]
        setSpeechRate(nextRate)
    }

    fun setSpeechRate(rate: Float) {
        val clamped = rate.coerceIn(0.75f, 2.0f)
        ttsBackend.setSpeechRate(clamped)
        _uiState.update { it.copy(speechRate = clamped) }
        if (_uiState.value.status == ReadAloudStatus.SPEAKING && currentChunkIndex in currentChunks.indices) {
            ttsBackend.stop()
            speakCurrentChunk()
        }
    }

    fun stopAndClose() {
        activeJob?.cancel()
        activeJob = null
        currentChunks = emptyList()
        currentChunkIndex = 0
        ttsBackend.stop()
        _uiState.update {
            it.copy(
                isVisible = false,
                status = ReadAloudStatus.IDLE,
                message = null,
            )
        }
    }

    fun shutdown() {
        activeJob?.cancel()
        activeJob = null
        isReady = false
        ttsBackend.shutdown()
    }

    private fun speakPage(pageIndex: Int, totalPages: Int) {
        if (pageIndex !in 0 until totalPages) return
        activeJob?.cancel()
        ttsBackend.stop()

        activeJob = scope.launch {
            if (!isReady) {
                _uiState.update { it.copy(status = ReadAloudStatus.INITIALIZING, currentPageIndex = pageIndex, message = null) }
                when (val outcome = ttsBackend.initialize()) {
                    is TtsInitOutcome.Ready -> {
                        isReady = true
                        ttsBackend.setSpeechRate(_uiState.value.speechRate)
                        _uiState.update { it.copy(voiceLabel = outcome.voiceLabel) }
                    }
                    TtsInitOutcome.NoOfflineVoiceInstalled -> {
                        _uiState.update {
                            it.copy(
                                status = ReadAloudStatus.NO_OFFLINE_VOICE,
                                message = "No offline voice is installed on this device. Install an offline voice in Android Settings to use Read Aloud.",
                            )
                        }
                        return@launch
                    }
                    TtsInitOutcome.EngineUnavailable -> {
                        _uiState.update {
                            it.copy(
                                status = ReadAloudStatus.UNAVAILABLE,
                                message = "On-device text-to-speech is unavailable.",
                            )
                        }
                        return@launch
                    }
                }
            }

            _uiState.update {
                it.copy(
                    status = ReadAloudStatus.EXTRACTING_TEXT,
                    currentPageIndex = pageIndex,
                    totalPages = totalPages,
                    message = null,
                )
            }

            val textResult = try {
                extractPageText(pageIndex)
            } catch (ce: CancellationException) {
                throw ce
            }

            when (textResult) {
                is QuireResult.Failure -> {
                    _uiState.update {
                        it.copy(
                            status = ReadAloudStatus.UNAVAILABLE,
                            message = "Could not read text from page ${pageIndex + 1}.",
                        )
                    }
                }
                is QuireResult.Success -> {
                    val chunks = SpeechTextChunker.chunk(textResult.data)
                    if (chunks.isEmpty()) {
                        _uiState.update {
                            it.copy(
                                status = ReadAloudStatus.NO_TEXT_ON_PAGE,
                                message = "No selectable text on page ${pageIndex + 1} (scanned or image-only page).",
                            )
                        }
                        return@launch
                    }
                    currentChunks = chunks
                    currentChunkIndex = 0
                    speakCurrentChunk()
                }
            }
        }
    }

    private fun resumeCurrentChunk() {
        if (currentChunkIndex !in currentChunks.indices) {
            val state = _uiState.value
            speakPage(state.currentPageIndex, state.totalPages)
            return
        }
        speakCurrentChunk()
    }

    private fun speakCurrentChunk() {
        val text = currentChunks.getOrNull(currentChunkIndex) ?: return
        _uiState.update { it.copy(status = ReadAloudStatus.SPEAKING, message = null) }
        ttsBackend.speak(
            text = text,
            onDone = {
                scope.launch {
                    if (_uiState.value.status != ReadAloudStatus.SPEAKING) return@launch
                    if (currentChunkIndex + 1 < currentChunks.size) {
                        currentChunkIndex++
                        speakCurrentChunk()
                    } else {
                        val state = _uiState.value
                        val nextPage = state.currentPageIndex + 1
                        if (nextPage < state.totalPages) {
                            onNavigateToPage(nextPage)
                            speakPage(nextPage, state.totalPages)
                        } else {
                            _uiState.update {
                                it.copy(
                                    status = ReadAloudStatus.IDLE,
                                    message = "Reached end of document.",
                                )
                            }
                        }
                    }
                }
            },
            onError = {
                scope.launch {
                    _uiState.update {
                        it.copy(
                            status = ReadAloudStatus.UNAVAILABLE,
                            message = "Speech playback interrupted.",
                        )
                    }
                }
            },
        )
    }

    companion object {
        val SPEED_PRESETS: List<Float> = listOf(0.75f, 1.0f, 1.25f, 1.5f, 2.0f)
    }
}
