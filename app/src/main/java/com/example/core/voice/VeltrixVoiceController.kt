package com.example.core.voice

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.Log
import com.example.core.diagnostics.VeltrixDiagnostics
import com.example.domain.model.AssistantLanguage
import java.util.Locale
import java.util.UUID

/**
 * Abstraction over Android SpeechRecognizer + TextToSpeech so live voice sessions
 * support streaming mic capture, natural speech synthesis, instant barge-in interruption,
 * and deterministic Robolectric/JVM unit testing.
 */
interface VoiceSessionController {
    fun isSpeechRecognitionAvailable(): Boolean

    fun startListening(
        language: AssistantLanguage,
        onPartialText: (String) -> Unit,
        onFinalText: (String) -> Unit,
        onError: (String) -> Unit
    )

    fun stopListening()

    fun speak(
        text: String,
        language: AssistantLanguage,
        speechRate: Float,
        onStart: () -> Unit,
        onDone: () -> Unit,
        onError: (String) -> Unit
    )

    fun interruptSpeech()

    fun release()
}

class AndroidVeltrixVoiceController(
    context: Context
) : VoiceSessionController {

    private val appContext = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())

    private var speechRecognizer: SpeechRecognizer? = null
    private var textToSpeech: TextToSpeech? = null
    private var ttsReady = false
    private var ttsInitFailed = false
    private var pendingUtterance: PendingSpeechRequest? = null
    private var activeSpeechCallbacks: SpeechCallbacks? = null

    private data class PendingSpeechRequest(
        val text: String,
        val language: AssistantLanguage,
        val speechRate: Float,
        val callbacks: SpeechCallbacks
    )

    private data class SpeechCallbacks(
        val onStart: () -> Unit,
        val onDone: () -> Unit,
        val onError: (String) -> Unit
    )

    override fun isSpeechRecognitionAvailable(): Boolean {
        return runCatching {
            SpeechRecognizer.isRecognitionAvailable(appContext)
        }.getOrDefault(false)
    }

    override fun startListening(
        language: AssistantLanguage,
        onPartialText: (String) -> Unit,
        onFinalText: (String) -> Unit,
        onError: (String) -> Unit
    ) {
        runOnMain {
            if (!isSpeechRecognitionAvailable()) {
                VeltrixDiagnostics.logVoice(
                    event = "stt_unavailable",
                    details = "locale=${resolveLocaleTag(language)}",
                    isError = true
                )
                onError("On-device speech recognition service is unavailable on this device. You can still chat by typing below.")
                return@runOnMain
            }

            stopListeningInternal()

            val recognizer = runCatching {
                SpeechRecognizer.createSpeechRecognizer(appContext)
            }.getOrElse { err ->
                VeltrixDiagnostics.logVoice(
                    event = "stt_create_failed",
                    details = "${err.javaClass.simpleName}: ${err.message}",
                    isError = true
                )
                onError("Unable to start microphone speech recognition on this device.")
                return@runOnMain
            }

            speechRecognizer = recognizer
            var deliveredFinal = false

            recognizer.setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) {
                    VeltrixDiagnostics.logVoice(
                        event = "stt_ready",
                        details = "locale=${resolveLocaleTag(language)}"
                    )
                }
                override fun onBeginningOfSpeech() = Unit
                override fun onRmsChanged(rmsdB: Float) = Unit
                override fun onBufferReceived(buffer: ByteArray?) = Unit
                override fun onEndOfSpeech() = Unit

                override fun onError(error: Int) {
                    if (deliveredFinal) return
                    VeltrixDiagnostics.logVoice(
                        event = "stt_error",
                        details = "code=$error locale=${resolveLocaleTag(language)}",
                        isError = true
                    )
                    val message = when (error) {
                        SpeechRecognizer.ERROR_AUDIO -> "Audio recording error. Check microphone access."
                        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "Microphone permission is required for voice input."
                        SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT ->
                            "Network error during speech recognition. Please try again."
                        SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT ->
                            "Didn't catch that — tap the orb to speak again."
                        SpeechRecognizer.ERROR_RECOGNIZER_BUSY ->
                            "Speech recognizer is busy. Tap the orb to retry."
                        else -> "Voice recognition interrupted (code $error). You can retry or type below."
                    }
                    stopListeningInternal()
                    onError(message)
                }

                override fun onResults(results: Bundle?) {
                    val matches = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    val transcript = matches?.firstOrNull()?.trim().orEmpty()
                    stopListeningInternal()
                    if (transcript.isNotEmpty()) {
                        deliveredFinal = true
                        onFinalText(transcript)
                    } else {
                        onError("Didn't catch that — tap the orb to speak again.")
                    }
                }

                override fun onPartialResults(partialResults: Bundle?) {
                    val partial = partialResults
                        ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                        ?.firstOrNull()
                        ?.trim()
                        .orEmpty()
                    if (partial.isNotEmpty()) {
                        onPartialText(partial)
                    }
                }

                override fun onEvent(eventType: Int, params: Bundle?) = Unit
            })

            val localeTag = resolveLocaleTag(language)
            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(
                    RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                    RecognizerIntent.LANGUAGE_MODEL_FREE_FORM
                )
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, localeTag)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, localeTag)
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
                putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, appContext.packageName)
            }

            runCatching {
                recognizer.startListening(intent)
            }.onFailure { err ->
                Log.w(TAG, "SpeechRecognizer.startListening failed: ${err.message}")
                stopListeningInternal()
                onError("Unable to open speech recognizer. Please type your prompt below.")
            }
        }
    }

    override fun stopListening() {
        runOnMain {
            stopListeningInternal()
        }
    }

    override fun speak(
        text: String,
        language: AssistantLanguage,
        speechRate: Float,
        onStart: () -> Unit,
        onDone: () -> Unit,
        onError: (String) -> Unit
    ) {
        val cleanText = sanitizeForSpeech(text)
        if (cleanText.isEmpty()) {
            onDone()
            return
        }

        runOnMain {
            val callbacks = SpeechCallbacks(onStart, onDone, onError)
            if (ttsInitFailed) {
                onError("Text-to-speech engine is unavailable on this device.")
                return@runOnMain
            }

            if (textToSpeech == null) {
                pendingUtterance = PendingSpeechRequest(cleanText, language, speechRate, callbacks)
                initTextToSpeech()
                return@runOnMain
            }

            if (!ttsReady) {
                pendingUtterance = PendingSpeechRequest(cleanText, language, speechRate, callbacks)
                return@runOnMain
            }

            dispatchSpeak(cleanText, language, speechRate, callbacks)
        }
    }

    override fun interruptSpeech() {
        runOnMain {
            pendingUtterance = null
            activeSpeechCallbacks = null
            runCatching { textToSpeech?.stop() }
        }
    }

    override fun release() {
        runOnMain {
            stopListeningInternal()
            pendingUtterance = null
            activeSpeechCallbacks = null
            runCatching {
                textToSpeech?.stop()
                textToSpeech?.shutdown()
            }
            textToSpeech = null
            ttsReady = false
            ttsInitFailed = false
        }
    }

    private fun initTextToSpeech() {
        textToSpeech = TextToSpeech(appContext) { status ->
            runOnMain {
                if (status == TextToSpeech.SUCCESS) {
                    ttsReady = true
                    VeltrixDiagnostics.logVoice(event = "tts_initialized", details = "status=SUCCESS")
                    textToSpeech?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                        override fun onStart(utteranceId: String?) {
                            runOnMain { activeSpeechCallbacks?.onStart?.invoke() }
                        }

                        override fun onDone(utteranceId: String?) {
                            runOnMain {
                                val cb = activeSpeechCallbacks
                                activeSpeechCallbacks = null
                                cb?.onDone?.invoke()
                            }
                        }

                        @Deprecated("Deprecated in Java")
                        override fun onError(utteranceId: String?) {
                            VeltrixDiagnostics.logVoice(event = "tts_playback_error", details = "legacy_callback", isError = true)
                            runOnMain {
                                val cb = activeSpeechCallbacks
                                activeSpeechCallbacks = null
                                cb?.onError?.invoke("Voice playback encountered an audio error.")
                            }
                        }

                        override fun onError(utteranceId: String?, errorCode: Int) {
                            VeltrixDiagnostics.logVoice(event = "tts_playback_error", details = "code=$errorCode", isError = true)
                            runOnMain {
                                val cb = activeSpeechCallbacks
                                activeSpeechCallbacks = null
                                cb?.onError?.invoke("Voice playback encountered an error (code $errorCode).")
                            }
                        }
                    })

                    val queued = pendingUtterance
                    pendingUtterance = null
                    if (queued != null) {
                        dispatchSpeak(queued.text, queued.language, queued.speechRate, queued.callbacks)
                    }
                } else {
                    ttsInitFailed = true
                    VeltrixDiagnostics.logVoice(event = "tts_init_failed", details = "status=$status", isError = true)
                    val queued = pendingUtterance
                    pendingUtterance = null
                    queued?.callbacks?.onError?.invoke("Text-to-speech engine could not be initialised.")
                }
            }
        }
    }

    private fun dispatchSpeak(
        cleanText: String,
        language: AssistantLanguage,
        speechRate: Float,
        callbacks: SpeechCallbacks
    ) {
        val tts = textToSpeech ?: return
        val locale = when (language) {
            AssistantLanguage.HINDI -> Locale.forLanguageTag("hi-IN")
            AssistantLanguage.ENGLISH, AssistantLanguage.HINGLISH -> Locale.forLanguageTag("en-IN")
        }
        val langResult = tts.setLanguage(locale)
        if (langResult == TextToSpeech.LANG_MISSING_DATA || langResult == TextToSpeech.LANG_NOT_SUPPORTED) {
            tts.setLanguage(Locale.US)
        }
        tts.setSpeechRate(speechRate.coerceIn(0.6f, 1.8f))
        activeSpeechCallbacks = callbacks

        val utteranceId = "veltrix_${UUID.randomUUID()}"
        val speakResult = tts.speak(cleanText, TextToSpeech.QUEUE_FLUSH, null, utteranceId)
        if (speakResult == TextToSpeech.ERROR) {
            activeSpeechCallbacks = null
            callbacks.onError("Unable to play spoken response on this device.")
        }
    }

    private fun stopListeningInternal() {
        runCatching {
            speechRecognizer?.cancel()
            speechRecognizer?.destroy()
        }
        speechRecognizer = null
    }

    private fun runOnMain(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            block()
        } else {
            mainHandler.post(block)
        }
    }

    private fun resolveLocaleTag(language: AssistantLanguage): String = when (language) {
        AssistantLanguage.HINDI -> "hi-IN"
        AssistantLanguage.ENGLISH, AssistantLanguage.HINGLISH -> "en-IN"
    }

    companion object {
        private const val TAG = "VeltrixVoiceController"

        fun sanitizeForSpeech(raw: String): String {
            return raw
                .replace(Regex("\\[([^\\]]+)]\\([^)]+\\)"), "$1")
                .replace(Regex("[*_`#~>]"), " ")
                .replace(Regex("\\s+"), " ")
                .trim()
                .take(1200)
        }
    }
}
