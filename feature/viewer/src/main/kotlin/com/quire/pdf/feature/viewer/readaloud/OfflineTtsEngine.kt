package com.quire.pdf.feature.viewer.readaloud

import android.content.Context
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import kotlinx.coroutines.CompletableDeferred
import java.util.Locale
import java.util.UUID

/** Pure descriptor of an installed TTS voice for deterministic offline filtering tests. */
data class OfflineVoiceDescriptor(
    val name: String,
    val locale: Locale,
    val isNetworkConnectionRequired: Boolean,
    val quality: Int = 300,
)

/**
 * Strictly offline voice selector: NEVER picks any voice where
 * `isNetworkConnectionRequired == true` (ADR-002 / Agent 14).
 */
object OfflineVoiceSelector {

    fun selectBestOfflineVoice(
        voices: Collection<OfflineVoiceDescriptor>,
        preferredLocale: Locale = Locale.getDefault(),
    ): OfflineVoiceDescriptor? {
        val offlineOnly = voices.filter { !it.isNetworkConnectionRequired }
        if (offlineOnly.isEmpty()) return null

        // 1. Exact language + country match, highest quality
        offlineOnly
            .filter {
                it.locale.language.equals(preferredLocale.language, ignoreCase = true) &&
                    it.locale.country.equals(preferredLocale.country, ignoreCase = true)
            }
            .maxByOrNull { it.quality }
            ?.let { return it }

        // 2. Same language match, highest quality
        offlineOnly
            .filter { it.locale.language.equals(preferredLocale.language, ignoreCase = true) }
            .maxByOrNull { it.quality }
            ?.let { return it }

        // 3. Fallback to any installed offline voice (never a network voice)
        return offlineOnly.maxByOrNull { it.quality }
    }
}

/** Splits long page text into <= [maxChunkChars] sentence-friendly chunks for Android TTS. */
object SpeechTextChunker {
    const val DEFAULT_MAX_CHUNK_CHARS: Int = 3_200

    fun chunk(text: String, maxChunkChars: Int = DEFAULT_MAX_CHUNK_CHARS): List<String> {
        val normalized = text.trim()
        if (normalized.isEmpty()) return emptyList()
        val limit = maxChunkChars.coerceAtLeast(100)
        if (normalized.length <= limit) return listOf(normalized)

        val chunks = mutableListOf<String>()
        var cursor = 0
        while (cursor < normalized.length) {
            val remaining = normalized.length - cursor
            if (remaining <= limit) {
                chunks += normalized.substring(cursor).trim()
                break
            }
            val end = cursor + limit
            val window = normalized.substring(cursor, end)
            val splitAt = findNaturalSplitIndex(window)
            val nextEnd = if (splitAt > limit / 3) cursor + splitAt else end
            val piece = normalized.substring(cursor, nextEnd).trim()
            if (piece.isNotEmpty()) chunks += piece
            cursor = nextEnd
            while (cursor < normalized.length && normalized[cursor].isWhitespace()) {
                cursor++
            }
        }
        return chunks
    }

    private fun findNaturalSplitIndex(window: String): Int {
        for (i in window.length - 1 downTo 0) {
            val c = window[i]
            if (c == '.' || c == '!' || c == '?' || c == '\n' || c == '।') {
                return i + 1
            }
        }
        val lastSpace = window.lastIndexOf(' ')
        return if (lastSpace > 0) lastSpace else window.length
    }
}

sealed interface TtsInitOutcome {
    data class Ready(val voiceLabel: String) : TtsInitOutcome
    data object NoOfflineVoiceInstalled : TtsInitOutcome
    data object EngineUnavailable : TtsInitOutcome
}

interface OfflineTtsBackend {
    suspend fun initialize(): TtsInitOutcome
    fun setSpeechRate(rate: Float)
    fun speak(
        text: String,
        onDone: () -> Unit,
        onError: () -> Unit,
    )
    fun stop()
    fun shutdown()
}

/**
 * Production Android `TextToSpeech` adapter restricted strictly to installed offline voices
 * (`Voice.isNetworkConnectionRequired == false`). Never initiates voice downloads.
 */
class AndroidOfflineTtsBackend(
    private val appContext: Context,
    private val preferredLocaleProvider: () -> Locale = { Locale.getDefault() },
) : OfflineTtsBackend {

    private var tts: TextToSpeech? = null
    private var initOutcome: TtsInitOutcome? = null

    @Volatile
    private var activeUtteranceId: String? = null
    @Volatile
    private var activeOnDone: (() -> Unit)? = null
    @Volatile
    private var activeOnError: (() -> Unit)? = null

    override suspend fun initialize(): TtsInitOutcome {
        initOutcome?.let { return it }

        val deferred = CompletableDeferred<TtsInitOutcome>()
        var instance: TextToSpeech? = null
        instance = TextToSpeech(appContext.applicationContext) { status ->
            if (status != TextToSpeech.SUCCESS) {
                deferred.complete(TtsInitOutcome.EngineUnavailable)
                return@TextToSpeech
            }
            val engine = instance
            if (engine == null) {
                deferred.complete(TtsInitOutcome.EngineUnavailable)
                return@TextToSpeech
            }
            val availableVoices: Set<Voice> = runCatching { engine.voices.orEmpty() }.getOrDefault(emptySet())
            val descriptors = availableVoices.map { voice ->
                OfflineVoiceDescriptor(
                    name = voice.name,
                    locale = voice.locale ?: Locale.ROOT,
                    isNetworkConnectionRequired = voice.isNetworkConnectionRequired,
                    quality = voice.quality,
                )
            }
            val chosen = OfflineVoiceSelector.selectBestOfflineVoice(
                voices = descriptors,
                preferredLocale = preferredLocaleProvider(),
            )
            if (chosen == null) {
                deferred.complete(TtsInitOutcome.NoOfflineVoiceInstalled)
                return@TextToSpeech
            }

            val androidVoice = availableVoices.firstOrNull { it.name == chosen.name && !it.isNetworkConnectionRequired }
            if (androidVoice == null) {
                deferred.complete(TtsInitOutcome.NoOfflineVoiceInstalled)
                return@TextToSpeech
            }

            engine.voice = androidVoice
            engine.setOnUtteranceProgressListener(
                object : UtteranceProgressListener() {
                    override fun onStart(utteranceId: String?) = Unit

                    override fun onDone(utteranceId: String?) {
                        if (utteranceId == activeUtteranceId) {
                            activeOnDone?.invoke()
                        }
                    }

                    @Deprecated("Deprecated in Android API")
                    override fun onError(utteranceId: String?) {
                        if (utteranceId == activeUtteranceId) {
                            activeOnError?.invoke()
                        }
                    }

                    override fun onError(utteranceId: String?, errorCode: Int) {
                        if (utteranceId == activeUtteranceId) {
                            activeOnError?.invoke()
                        }
                    }
                },
            )
            val label = androidVoice.locale?.displayName?.ifBlank { chosen.name } ?: chosen.name
            deferred.complete(TtsInitOutcome.Ready(voiceLabel = label))
        }
        tts = instance

        val result = deferred.await()
        initOutcome = result
        if (result !is TtsInitOutcome.Ready) {
            shutdown()
        }
        return result
    }

    override fun setSpeechRate(rate: Float) {
        tts?.setSpeechRate(rate.coerceIn(0.5f, 2.5f))
    }

    override fun speak(
        text: String,
        onDone: () -> Unit,
        onError: () -> Unit,
    ) {
        val engine = tts ?: run {
            onError()
            return
        }
        val utteranceId = UUID.randomUUID().toString()
        activeUtteranceId = utteranceId
        activeOnDone = onDone
        activeOnError = onError
        val code = engine.speak(text, TextToSpeech.QUEUE_FLUSH, null, utteranceId)
        if (code != TextToSpeech.SUCCESS) {
            onError()
        }
    }

    override fun stop() {
        activeUtteranceId = null
        activeOnDone = null
        activeOnError = null
        runCatching { tts?.stop() }
    }

    override fun shutdown() {
        stop()
        runCatching { tts?.shutdown() }
        tts = null
        initOutcome = null
    }
}
