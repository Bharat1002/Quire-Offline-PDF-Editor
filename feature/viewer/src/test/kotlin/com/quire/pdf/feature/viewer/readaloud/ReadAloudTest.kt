package com.quire.pdf.feature.viewer.readaloud

import com.google.common.truth.Truth.assertThat
import com.quire.pdf.core.model.QuireResult
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Test
import java.util.Locale

class ReadAloudTest {

    @Test
    fun voiceSelector_strictlyRejectsNetworkRequiredVoices() {
        val voices = listOf(
            OfflineVoiceDescriptor("en-us-cloud-hd", Locale.US, isNetworkConnectionRequired = true, quality = 500),
            OfflineVoiceDescriptor("en-gb-local", Locale.UK, isNetworkConnectionRequired = false, quality = 300),
            OfflineVoiceDescriptor("fr-fr-local", Locale.FRANCE, isNetworkConnectionRequired = false, quality = 400),
        )
        val chosen = OfflineVoiceSelector.selectBestOfflineVoice(voices, preferredLocale = Locale.US)
        assertThat(chosen).isNotNull()
        assertThat(chosen!!.name).isEqualTo("en-gb-local")
        assertThat(chosen.isNetworkConnectionRequired).isFalse()

        val networkOnly = listOf(
            OfflineVoiceDescriptor("en-us-cloud", Locale.US, isNetworkConnectionRequired = true, quality = 500),
        )
        assertThat(OfflineVoiceSelector.selectBestOfflineVoice(networkOnly, Locale.US)).isNull()
    }

    @Test
    fun textChunker_splitsLongTextAtSentenceBoundariesWithinLimit() {
        val longText = (1..25).joinToString(" ") { "Sentence number $it is clean and clear." }
        val chunks = SpeechTextChunker.chunk(longText, maxChunkChars = 150)
        assertThat(chunks.size).isGreaterThan(3)
        chunks.forEach { chunk ->
            assertThat(chunk.length).isAtMost(150)
            assertThat(chunk).isNotEmpty()
        }
        assertThat(chunks.joinToString(" ")).contains("Sentence number 1")
        assertThat(chunks.joinToString(" ")).contains("Sentence number 25")
    }

    @Test
    fun controller_speaksAutoAdvancesAndHandlesScannedPagesGracefully() = runTest {
        val backend = FakeOfflineTtsBackend(TtsInitOutcome.Ready("English (US)"))
        val pages = mapOf(
            0 to "First page spoken text.",
            1 to "",
            2 to "Third page text.",
        )
        val navigated = mutableListOf<Int>()
        val controller = ReadAloudController(
            scope = this,
            ttsBackend = backend,
            extractPageText = { idx -> QuireResult.Success(pages[idx].orEmpty()) },
            onNavigateToPage = { navigated += it },
        )

        controller.startFromPage(pageIndex = 0, totalPages = 3)
        advanceUntilIdle()

        assertThat(controller.uiState.value.status).isEqualTo(ReadAloudStatus.SPEAKING)
        assertThat(backend.lastSpoken).isEqualTo("First page spoken text.")

        // Pause & resume
        controller.pause()
        assertThat(controller.uiState.value.status).isEqualTo(ReadAloudStatus.PAUSED)
        controller.togglePlayPause()
        assertThat(controller.uiState.value.status).isEqualTo(ReadAloudStatus.SPEAKING)

        // Cycle speed
        controller.cycleSpeed()
        assertThat(controller.uiState.value.speechRate).isWithin(0.01f).of(1.25f)
        assertThat(backend.lastRate).isWithin(0.01f).of(1.25f)

        // Complete page 0 -> auto-advances to scanned/blank page 1
        backend.finishCurrentUtterance()
        advanceUntilIdle()
        assertThat(navigated).containsExactly(1)
        assertThat(controller.uiState.value.status).isEqualTo(ReadAloudStatus.NO_TEXT_ON_PAGE)
        assertThat(controller.uiState.value.message).contains("No selectable text")

        // Next page -> speaks page 2
        controller.nextPage()
        advanceUntilIdle()
        assertThat(controller.uiState.value.status).isEqualTo(ReadAloudStatus.SPEAKING)
        assertThat(backend.lastSpoken).isEqualTo("Third page text.")

        controller.stopAndClose()
        assertThat(controller.uiState.value.isVisible).isFalse()
    }

    @Test
    fun controller_degradesGracefullyWhenNoOfflineVoiceInstalled() = runTest {
        val backend = FakeOfflineTtsBackend(TtsInitOutcome.NoOfflineVoiceInstalled)
        val controller = ReadAloudController(
            scope = this,
            ttsBackend = backend,
            extractPageText = { QuireResult.Success("Hello") },
            onNavigateToPage = {},
        )

        controller.startFromPage(0, 2)
        advanceUntilIdle()

        assertThat(controller.uiState.value.status).isEqualTo(ReadAloudStatus.NO_OFFLINE_VOICE)
        assertThat(controller.uiState.value.message).contains("No offline voice")
    }

    private class FakeOfflineTtsBackend(
        private val initOutcome: TtsInitOutcome,
    ) : OfflineTtsBackend {
        var lastRate: Float = 1.0f
        var lastSpoken: String? = null
        private var pendingDone: (() -> Unit)? = null

        override suspend fun initialize(): TtsInitOutcome = initOutcome

        override fun setSpeechRate(rate: Float) {
            lastRate = rate
        }

        override fun speak(text: String, onDone: () -> Unit, onError: () -> Unit) {
            lastSpoken = text
            pendingDone = onDone
        }

        fun finishCurrentUtterance() {
            val cb = pendingDone
            pendingDone = null
            cb?.invoke()
        }

        override fun stop() {
            pendingDone = null
        }

        override fun shutdown() {
            pendingDone = null
        }
    }
}
