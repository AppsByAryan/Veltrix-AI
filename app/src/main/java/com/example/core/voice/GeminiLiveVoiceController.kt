package com.example.core.voice

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.os.SystemClock
import android.util.Base64
import androidx.core.content.ContextCompat
import com.example.core.ai.DirectGeminiAiClient
import com.example.core.diagnostics.VeltrixDiagnostics
import com.example.core.supabase.SupabaseHttpClient
import com.example.domain.model.AssistantLanguage
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.cancel
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import org.json.JSONArray
import org.json.JSONObject

/**
 * Abstraction for real-time full-duplex Gemini Live API voice conversations.
 * Enables bidirectional streaming audio, barge-in interruption, real-time input/output
 * transcriptions, and live camera frame streaming.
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

/**
 * Direct Gemini Live API WebSocket client authenticated with short-lived, single-use ephemeral
 * tokens minted by the `gemini-live-token` Supabase Edge Function.
 *
 * Audio pipeline:
 * - Microphone input: 16 kHz mono 16-bit PCM -> `realtimeInput.audio` (`audio/pcm;rate=16000`)
 * - Speaker output: 24 kHz mono 16-bit PCM <- `serverContent.modelTurn.parts[].inlineData`
 * - Barge-in: `serverContent.interrupted == true` immediately pauses and flushes playback.
 */
class DirectGeminiLiveVoiceClient(
    context: Context,
    private val httpClient: SupabaseHttpClient,
    private val wsOkHttpClient: OkHttpClient = defaultWebSocketClient()
) : LiveVoiceSessionClient {

    private val appContext = context.applicationContext
    private val sessionMutex = Mutex()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val connectedFlag = AtomicBoolean(false)

    @Volatile
    private var webSocket: WebSocket? = null

    @Volatile
    private var audioRecord: AudioRecord? = null

    @Volatile
    private var audioTrack: AudioTrack? = null

    @Volatile
    private var captureJob: Job? = null

    override val isConnected: Boolean
        get() = connectedFlag.get() && webSocket != null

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
                details = "model=${DirectGeminiAiClient.MODEL_LIVE_CONVERSATION}",
                isError = true
            )
            return Result.failure(
                SecurityException("Microphone permission (RECORD_AUDIO) is required for Gemini Live conversations.")
            )
        }

        stopLiveConversation()

        val startMs = runCatching { SystemClock.elapsedRealtime() }.getOrDefault(System.currentTimeMillis())
        VeltrixDiagnostics.logGemini(
            event = "live_connecting",
            details = "lang=${language.name} interruptions=$enableInterruptions"
        )

        return try {
            // 1. Mint short-lived ephemeral token from Supabase Edge Function
            val tokenPayload = withTimeout(TOKEN_TIMEOUT_MS) {
                httpClient.invokeEdgeFunctionJson(
                    functionName = LIVE_TOKEN_FUNCTION,
                    payload = JSONObject(),
                    authenticated = true
                )
            }
            val ephemeralToken = tokenPayload.optString("token")
            val modelName = tokenPayload.optString(
                "model",
                "models/${DirectGeminiAiClient.MODEL_LIVE_CONVERSATION}"
            )
            val wsBase = tokenPayload.optString("wsUrl", DEFAULT_LIVE_WS_URL)
            if (ephemeralToken.isBlank()) {
                throw IllegalStateException("Unable to obtain a Gemini Live session token.")
            }

            val languageDirective = when (language) {
                AssistantLanguage.ENGLISH -> "Speak naturally in English."
                AssistantLanguage.HINDI -> "Speak naturally in Hindi."
                AssistantLanguage.HINGLISH -> "Speak naturally in conversational Hinglish (Hindi + English)."
            }
            val fullInstruction = "$systemInstruction\n\n" +
                "LIVE VOICE CONVERSATION MODE: $languageDirective " +
                "Respond conversationally in short, clear spoken turns suitable for real-time audio dialogue."

            val setupMessage = buildSetupPayload(modelName, fullInstruction)
            val setupReady = CompletableDeferred<Unit>()

            // Convert wss:// to https:// for HttpUrl.Builder query encoding, then restore wss://
            val httpsBase = wsBase.replaceFirst("wss://", "https://")
            val wsUrl = httpsBase.toHttpUrl().newBuilder()
                .addQueryParameter("access_token", ephemeralToken)
                .build()
                .toString()
                .replaceFirst("https://", "wss://")

            val request = Request.Builder().url(wsUrl).build()

            val socket = wsOkHttpClient.newWebSocket(
                request,
                object : WebSocketListener() {
                    override fun onOpen(ws: WebSocket, response: Response) {
                        ws.send(setupMessage.toString())
                    }

                    override fun onMessage(ws: WebSocket, text: String) {
                        handleServerFrame(
                            rawText = text,
                            setupReady = setupReady,
                            enableInterruptions = enableInterruptions,
                            onUserTranscript = onUserTranscript,
                            onAssistantTranscript = onAssistantTranscript,
                            onGoAway = onGoAway
                        )
                    }

                    override fun onMessage(ws: WebSocket, bytes: ByteString) {
                        handleServerFrame(
                            rawText = bytes.utf8(),
                            setupReady = setupReady,
                            enableInterruptions = enableInterruptions,
                            onUserTranscript = onUserTranscript,
                            onAssistantTranscript = onAssistantTranscript,
                            onGoAway = onGoAway
                        )
                    }

                    override fun onFailure(ws: WebSocket, t: Throwable, response: Response?) {
                        connectedFlag.set(false)
                        if (!setupReady.isCompleted) {
                            setupReady.completeExceptionally(t)
                        } else {
                            VeltrixDiagnostics.logGemini(
                                event = "live_ws_failure",
                                details = "type=${t.javaClass.simpleName} http=${response?.code ?: -1}",
                                isError = true
                            )
                            onError("Gemini Live connection interrupted. Tap the orb to reconnect.")
                        }
                    }

                    override fun onClosing(ws: WebSocket, code: Int, reason: String) {
                        connectedFlag.set(false)
                        ws.close(1000, null)
                    }

                    override fun onClosed(ws: WebSocket, code: Int, reason: String) {
                        connectedFlag.set(false)
                    }
                }
            )

            sessionMutex.withLock {
                webSocket = socket
            }

            withTimeout(LIVE_CONNECT_TIMEOUT_MS) {
                setupReady.await()
            }

            connectedFlag.set(true)
            startAudioPipeline(socket)

            val connectMs = runCatching { SystemClock.elapsedRealtime() }.getOrDefault(System.currentTimeMillis()) - startMs
            VeltrixDiagnostics.logGemini(
                event = "live_connected",
                details = "connectMs=$connectMs"
            )
            onConnected()
            Result.success(Unit)
        } catch (e: TimeoutCancellationException) {
            VeltrixDiagnostics.logGemini(
                event = "live_connect_timeout",
                details = "timeoutMs=$LIVE_CONNECT_TIMEOUT_MS",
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
                details = "elapsedMs=$elapsedMs type=${e.javaClass.simpleName}",
                isError = true
            )
            stopLiveConversation()
            val message = e.localizedMessage?.takeIf { it.isNotBlank() }
                ?: "Unable to start Gemini Live voice conversation right now. Please try again."
            onError(message)
            Result.failure(e)
        }
    }

    private fun handleServerFrame(
        rawText: String,
        setupReady: CompletableDeferred<Unit>,
        enableInterruptions: Boolean,
        onUserTranscript: (String) -> Unit,
        onAssistantTranscript: (String) -> Unit,
        onGoAway: (String) -> Unit
    ) {
        val json = runCatching { JSONObject(rawText) }.getOrNull() ?: return

        if (json.has("setupComplete")) {
            if (!setupReady.isCompleted) {
                setupReady.complete(Unit)
            }
            return
        }

        val goAway = json.optJSONObject("goAway")
        if (goAway != null) {
            val timeLeft = goAway.optString("timeLeft", "soon")
            VeltrixDiagnostics.logGemini(event = "live_go_away", details = "timeLeft=$timeLeft")
            onGoAway("Gemini Live session is wrapping up ($timeLeft). Tap the orb to start a fresh session.")
            return
        }

        val serverContent = json.optJSONObject("serverContent") ?: return

        if (enableInterruptions && serverContent.optBoolean("interrupted", false)) {
            flushAudioPlayback()
        }

        val inputTranscript = serverContent.optJSONObject("inputTranscription")?.optString("text")
        if (!inputTranscript.isNullOrBlank()) {
            onUserTranscript(inputTranscript)
        }

        val outputTranscript = serverContent.optJSONObject("outputTranscription")?.optString("text")
        if (!outputTranscript.isNullOrBlank()) {
            onAssistantTranscript(outputTranscript)
        }

        val parts = serverContent.optJSONObject("modelTurn")?.optJSONArray("parts") ?: return
        for (i in 0 until parts.length()) {
            val part = parts.optJSONObject(i) ?: continue
            val inlineData = part.optJSONObject("inlineData") ?: continue
            val mimeType = inlineData.optString("mimeType", "")
            val dataBase64 = inlineData.optString("data", "")
            if (mimeType.startsWith("audio/pcm", ignoreCase = true) && dataBase64.isNotEmpty()) {
                val pcmBytes = runCatching { Base64.decode(dataBase64, Base64.DEFAULT) }.getOrNull()
                if (pcmBytes != null && pcmBytes.isNotEmpty()) {
                    writeAudioPlayback(pcmBytes)
                }
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun startAudioPipeline(socket: WebSocket) {
        // Initialize 24kHz PCM16 output playback track
        val outMinBuf = AudioTrack.getMinBufferSize(
            OUTPUT_SAMPLE_RATE,
            AudioFormat.CHANNEL_OUT_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        ).coerceAtLeast(4096)

        val track = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ASSISTANT)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setSampleRate(OUTPUT_SAMPLE_RATE)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .build()
            )
            .setBufferSizeInBytes(outMinBuf * 2)
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()
        track.play()
        audioTrack = track

        // Initialize 16kHz PCM16 voice-communication microphone capture
        val inMinBuf = AudioRecord.getMinBufferSize(
            INPUT_SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        ).coerceAtLeast(3200)

        val recorder = AudioRecord(
            MediaRecorder.AudioSource.VOICE_COMMUNICATION,
            INPUT_SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
            inMinBuf * 2
        )
        if (recorder.state != AudioRecord.STATE_INITIALIZED) {
            recorder.release()
            throw IllegalStateException("Microphone hardware could not be initialized.")
        }
        recorder.startRecording()
        audioRecord = recorder

        captureJob = scope.launch {
            val buffer = ByteArray(PCM_CHUNK_BYTES)
            while (isActive && connectedFlag.get()) {
                val bytesRead = runCatching { recorder.read(buffer, 0, buffer.size) }.getOrDefault(-1)
                if (bytesRead > 0) {
                    val encoded = Base64.encodeToString(buffer, 0, bytesRead, Base64.NO_WRAP)
                    val frame = JSONObject().put(
                        "realtimeInput",
                        JSONObject().put(
                            "audio",
                            JSONObject()
                                .put("mimeType", "audio/pcm;rate=$INPUT_SAMPLE_RATE")
                                .put("data", encoded)
                        )
                    )
                    if (!socket.send(frame.toString())) {
                        break
                    }
                }
            }
        }
    }

    private fun writeAudioPlayback(pcmBytes: ByteArray) {
        val track = audioTrack ?: return
        runCatching {
            if (track.playState != AudioTrack.PLAYSTATE_PLAYING) {
                track.play()
            }
            track.write(pcmBytes, 0, pcmBytes.size)
        }
    }

    private fun flushAudioPlayback() {
        val track = audioTrack ?: return
        runCatching {
            track.pause()
            track.flush()
            track.play()
        }
    }

    override suspend fun sendVideoFrame(jpegBytes: ByteArray): Result<Unit> {
        val ws = webSocket
        if (!isConnected || ws == null) {
            return Result.failure(IllegalStateException("Start a Gemini Live voice session first to share a camera frame."))
        }
        if (jpegBytes.isEmpty()) {
            return Result.failure(IllegalArgumentException("Captured JPEG frame is empty."))
        }
        return try {
            val encoded = Base64.encodeToString(jpegBytes, Base64.NO_WRAP)
            val payload = JSONObject().put(
                "realtimeInput",
                JSONObject().put(
                    "video",
                    JSONObject()
                        .put("mimeType", "image/jpeg")
                        .put("data", encoded)
                )
            )
            ws.send(payload.toString())
            VeltrixDiagnostics.logGemini(
                event = "live_video_frame_sent",
                details = "bytes=${jpegBytes.size}"
            )
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    override suspend fun sendTextPrompt(text: String): Result<Unit> {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return Result.success(Unit)
        val ws = webSocket
        if (!isConnected || ws == null) {
            return Result.failure(IllegalStateException("Gemini Live session is not active."))
        }
        return try {
            val payload = JSONObject().put(
                "clientContent",
                JSONObject()
                    .put(
                        "turns",
                        JSONArray().put(
                            JSONObject()
                                .put("role", "user")
                                .put("parts", JSONArray().put(JSONObject().put("text", trimmed)))
                        )
                    )
                    .put("turnComplete", true)
            )
            ws.send(payload.toString())
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    override suspend fun stopLiveConversation() {
        connectedFlag.set(false)
        captureJob?.cancel()
        captureJob = null

        val socketToClose = sessionMutex.withLock {
            val current = webSocket
            webSocket = null
            current
        }
        runCatching { socketToClose?.close(1000, "Client stopped session") }

        val rec = audioRecord
        audioRecord = null
        runCatching { rec?.stop() }
        runCatching { rec?.release() }

        val track = audioTrack
        audioTrack = null
        runCatching { track?.pause() }
        runCatching { track?.flush() }
        runCatching { track?.stop() }
        runCatching { track?.release() }

        if (socketToClose != null) {
            VeltrixDiagnostics.logVoice(event = "live_session_stopped")
        }
    }

    override fun release() {
        connectedFlag.set(false)
        captureJob?.cancel()
        captureJob = null
        runCatching { webSocket?.close(1000, "Released") }
        webSocket = null
        runCatching { audioRecord?.stop(); audioRecord?.release() }
        audioRecord = null
        runCatching { audioTrack?.stop(); audioTrack?.release() }
        audioTrack = null
        scope.cancel()
    }

    companion object {
        private const val LIVE_TOKEN_FUNCTION = "gemini-live-token"
        private const val DEFAULT_LIVE_WS_URL =
            "wss://generativelanguage.googleapis.com/ws/google.ai.generativelanguage.v1alpha.GenerativeService.BidiGenerateContentConstrained"
        private const val DEFAULT_LIVE_VOICE = "Aoede"
        private const val TOKEN_TIMEOUT_MS = 20_000L
        private const val LIVE_CONNECT_TIMEOUT_MS = 30_000L
        private const val INPUT_SAMPLE_RATE = 16_000
        private const val OUTPUT_SAMPLE_RATE = 24_000
        private const val PCM_CHUNK_BYTES = 3_200 // 100ms at 16kHz 16-bit mono

        internal fun buildSetupPayload(modelName: String, systemInstruction: String): JSONObject {
            val setup = JSONObject()
                .put("model", modelName)
                .put(
                    "generationConfig",
                    JSONObject()
                        .put("responseModalities", JSONArray().put("AUDIO"))
                        .put(
                            "speechConfig",
                            JSONObject().put(
                                "voiceConfig",
                                JSONObject().put(
                                    "prebuiltVoiceConfig",
                                    JSONObject().put("voiceName", DEFAULT_LIVE_VOICE)
                                )
                            )
                        )
                )
                .put("inputAudioTranscription", JSONObject())
                .put("outputAudioTranscription", JSONObject())
                .put(
                    "systemInstruction",
                    JSONObject().put(
                        "parts",
                        JSONArray().put(JSONObject().put("text", systemInstruction))
                    )
                )
            return JSONObject().put("setup", setup)
        }

        private fun defaultWebSocketClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(0, TimeUnit.MILLISECONDS)
            .pingInterval(20, TimeUnit.SECONDS)
            .build()
    }
}
