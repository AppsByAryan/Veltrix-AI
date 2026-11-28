package com.example.core.voice

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.os.SystemClock
import androidx.core.content.ContextCompat
import com.example.core.ai.FirebaseVeltrixAiClient
import com.example.core.diagnostics.VeltrixDiagnostics
import com.example.domain.model.AssistantLanguage
import com.google.firebase.Firebase
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.AudioTranscriptionConfig
import com.google.firebase.ai.type.InlineData
import com.google.firebase.ai.type.LiveSession
import com.google.firebase.ai.type.PublicPreviewAPI
import com.google.firebase.ai.type.ResponseModality
import com.google.firebase.ai.type.SpeechConfig
import com.google.firebase.ai.type.Voice
import com.google.firebase.ai.type.content
import com.google.firebase.ai.type.liveGenerationConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout

/**
 * Abstraction for real-time full-duplex Gemini Live API voice conversations (`gemini-3.8-live`)
 * via Firebase AI Logic. Enables bidirectional streaming audio, barge-in interruption,
 * real-time input/output transcriptions, and live camera snapshot streaming (`sendVideoRealtime`).
 */
interface LiveVoiceSessionClient {
    val isConnected: Boolean

    suspend fun startLiveConversation(
        systemInstruction: String,
        language: AssistantLanguage,
        enableInterruptions: Boolean,
        onConnected: () -> Unit,
        onUserTranscript: (String) -> Unit,
        onAssistantTranscript: (String) -> Unit,
        onGoAway: (String) -> Unit,
        onError: (String) -> Unit
    ): Result<Unit>

    suspend fun sendVideoFrame(jpegBytes: ByteArray): Result<Unit>

    suspend fun sendTextPrompt(text: String): Result<Unit>

    suspend fun stopLiveConversation()

    fun release()
}

@OptIn(PublicPreviewAPI::class)
class FirebaseGeminiLiveVoiceClient(
    context: Context
) : LiveVoiceSessionClient {

    private val appContext = context.applicationContext
    private val sessionMutex = Mutex()
    private val cleanupScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile
    private var activeSession: LiveSession? = null

    override val isConnected: Boolean
        get() = activeSession?.let { !it.isClosed() } == true

    @SuppressLint("MissingPermission")
    override suspend fun startLiveConversation(
        systemInstruction: String,
        language: AssistantLanguage,
        enableInterruptions: Boolean,
        onConnected: () -> Unit,
        onUserTranscript: (String) -> Unit,
        onAssistantTranscript: (String) -> Unit,
        onGoAway: (String) -> Unit,
        onError: (String) -> Unit
    ): Result<Unit> {
        val hasAudioPermission = ContextCompat.checkSelfPermission(
            appContext,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
        if (!hasAudioPermission) {
            VeltrixDiagnostics.logVoice(
                event = "live_mic_permission_missing",
                details = "model=${FirebaseVeltrixAiClient.MODEL_LIVE_CONVERSATION}",
                isError = true
            )
            return Result.failure(
                SecurityException("Microphone permission (RECORD_AUDIO) is required for Gemini Live conversations.")
            )
        }

        // Ensure any previous session is closed cleanly before opening a new WebSocket session
        stopLiveConversation()

        val startMs = runCatching { SystemClock.elapsedRealtime() }.getOrDefault(System.currentTimeMillis())
        VeltrixDiagnostics.logGemini(
            event = "live_connecting",
            details = "model=${FirebaseVeltrixAiClient.MODEL_LIVE_CONVERSATION} lang=${language.name} interruptions=$enableInterruptions"
        )

        return try {
            val liveConfig = liveGenerationConfig {
                responseModality = ResponseModality.AUDIO
                speechConfig = SpeechConfig(voice = Voice(DEFAULT_LIVE_VOICE))
                inputAudioTranscription = AudioTranscriptionConfig()
                outputAudioTranscription = AudioTranscriptionConfig()
            }

            val languageDirective = when (language) {
                AssistantLanguage.ENGLISH -> "Speak naturally in English."
                AssistantLanguage.HINDI -> "Speak naturally in Hindi."
                AssistantLanguage.HINGLISH -> "Speak naturally in conversational Hinglish (Hindi + English)."
            }

            val liveModel = Firebase.ai.liveModel(
                modelName = FirebaseVeltrixAiClient.MODEL_LIVE_CONVERSATION,
                generationConfig = liveConfig,
                systemInstruction = content {
                    text(
                        "$systemInstruction\n\n" +
                            "LIVE VOICE CONVERSATION MODE: $languageDirective " +
                            "Respond conversationally in short, clear spoken turns suitable for real-time audio dialogue."
                    )
                }
            )

            val session = withTimeout(LIVE_CONNECT_TIMEOUT_MS) {
                liveModel.connect()
            }

            sessionMutex.withLock {
                activeSession = session
            }

            val connectMs = runCatching { SystemClock.elapsedRealtime() }.getOrDefault(System.currentTimeMillis()) - startMs
            VeltrixDiagnostics.logGemini(
                event = "live_connected",
                details = "model=${FirebaseVeltrixAiClient.MODEL_LIVE_CONVERSATION} connectMs=$connectMs"
            )
            onConnected()

            session.startAudioConversation(
                functionCallHandler = null,
                transcriptHandler = { inputTranscription, outputTranscription ->
                    val inputChunk = inputTranscription?.text
                    if (!inputChunk.isNullOrBlank()) {
                        onUserTranscript(inputChunk)
                    }
                    val outputChunk = outputTranscription?.text
                    if (!outputChunk.isNullOrBlank()) {
                        onAssistantTranscript(outputChunk)
                    }
                },
                goAwayHandler = { goAway ->
                    val timeLeft = goAway.timeLeft?.toString() ?: "soon"
                    VeltrixDiagnostics.logGemini(
                        event = "live_go_away",
                        details = "model=${FirebaseVeltrixAiClient.MODEL_LIVE_CONVERSATION} timeLeft=$timeLeft"
                    )
                    onGoAway("Gemini Live session is wrapping up ($timeLeft). Tap the orb to start a fresh session.")
                },
                enableInterruptions = enableInterruptions
            )

            VeltrixDiagnostics.logVoice(
                event = "live_audio_started",
                details = "model=${FirebaseVeltrixAiClient.MODEL_LIVE_CONVERSATION} interruptions=$enableInterruptions"
            )
            Result.success(Unit)
        } catch (e: TimeoutCancellationException) {
            VeltrixDiagnostics.logGemini(
                event = "live_connect_timeout",
                details = "model=${FirebaseVeltrixAiClient.MODEL_LIVE_CONVERSATION} timeoutMs=$LIVE_CONNECT_TIMEOUT_MS",
                isError = true
            )
            stopLiveConversation()
            val message = "Gemini Live timed out while connecting. Check your internet connection and try again."
            onError(message)
            Result.failure(IllegalStateException(message, e))
        } catch (e: CancellationException) {
            stopLiveConversation()
            throw e
        } catch (e: Exception) {
            val elapsedMs = runCatching { SystemClock.elapsedRealtime() }.getOrDefault(System.currentTimeMillis()) - startMs
            VeltrixDiagnostics.logGemini(
                event = "live_session_failed",
                details = "model=${FirebaseVeltrixAiClient.MODEL_LIVE_CONVERSATION} elapsedMs=$elapsedMs type=${e.javaClass.simpleName} msg=${e.message}",
                isError = true
            )
            stopLiveConversation()
            val message = e.localizedMessage?.takeIf { it.isNotBlank() }
                ?: "Unable to start Gemini Live voice conversation right now. Please try again."
            onError(message)
            Result.failure(e)
        }
    }

    override suspend fun sendVideoFrame(jpegBytes: ByteArray): Result<Unit> {
        val session = activeSession
            ?: return Result.failure(IllegalStateException("Start a Gemini Live voice session first to share a camera frame."))
        if (session.isClosed()) {
            return Result.failure(IllegalStateException("Gemini Live session is closed."))
        }
        if (jpegBytes.isEmpty()) {
            return Result.failure(IllegalArgumentException("Captured JPEG frame is empty."))
        }

        return try {
            session.sendVideoRealtime(InlineData(jpegBytes, "image/jpeg"))
            VeltrixDiagnostics.logGemini(
                event = "live_video_frame_sent",
                details = "model=${FirebaseVeltrixAiClient.MODEL_LIVE_CONVERSATION} bytes=${jpegBytes.size}"
            )
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            VeltrixDiagnostics.logGemini(
                event = "live_video_frame_failed",
                details = "type=${e.javaClass.simpleName} msg=${e.message}",
                isError = true
            )
            Result.failure(e)
        }
    }

    override suspend fun sendTextPrompt(text: String): Result<Unit> {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return Result.success(Unit)
        val session = activeSession
            ?: return Result.failure(IllegalStateException("Gemini Live session is not active."))
        if (session.isClosed()) {
            return Result.failure(IllegalStateException("Gemini Live session is closed."))
        }
        return try {
            session.send(trimmed, turnComplete = true)
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    override suspend fun stopLiveConversation() {
        val sessionToClose = sessionMutex.withLock {
            val current = activeSession
            activeSession = null
            current
        } ?: return

        runCatching {
            if (sessionToClose.isAudioConversationActive()) {
                sessionToClose.stopAudioConversation()
            }
        }
        runCatching {
            if (!sessionToClose.isClosed()) {
                sessionToClose.close()
            }
        }
        VeltrixDiagnostics.logVoice(
            event = "live_session_stopped",
            details = "model=${FirebaseVeltrixAiClient.MODEL_LIVE_CONVERSATION}"
        )
    }

    override fun release() {
        val sessionToClose = activeSession
        activeSession = null
        if (sessionToClose != null) {
            runCatching {
                if (sessionToClose.isAudioConversationActive()) {
                    sessionToClose.stopAudioConversation()
                }
            }
            cleanupScope.launch {
                runCatching {
                    if (!sessionToClose.isClosed()) {
                        sessionToClose.close()
                    }
                }
                cleanupScope.cancel()
            }
        } else {
            cleanupScope.cancel()
        }
    }

    companion object {
        private const val DEFAULT_LIVE_VOICE = "Aoede"
        private const val LIVE_CONNECT_TIMEOUT_MS = 30_000L
    }
}
