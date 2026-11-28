package com.example.core.voice

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.MediaRecorder
import android.os.Build
import android.os.SystemClock
import androidx.core.content.ContextCompat
import com.example.core.diagnostics.VeltrixDiagnostics
import java.io.File
import java.util.UUID

data class RecordedAudio(
    val bytes: ByteArray,
    val mimeType: String,
    val durationMs: Long
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is RecordedAudio) return false
        return bytes.contentEquals(other.bytes) &&
            mimeType == other.mimeType &&
            durationMs == other.durationMs
    }

    override fun hashCode(): Int {
        var result = bytes.contentHashCode()
        result = 31 * result + mimeType.hashCode()
        result = 31 * result + durationMs.hashCode()
        return result
    }
}

/**
 * Ephemeral microphone recorder for on-demand audio transcription (`gemini-3.5-transcribe`).
 * Temporary cache files are deleted immediately after reading bytes into memory.
 */
interface AudioRecorder {
    val isRecording: Boolean
    fun startRecording(): Result<Unit>
    fun stopAndReadAudio(): Result<RecordedAudio>
    fun cancelRecording()
}

class AndroidAudioRecorder(
    context: Context
) : AudioRecorder {

    private val appContext = context.applicationContext

    @Volatile
    private var recorder: MediaRecorder? = null
    private var outputFile: File? = null
    private var startedAtMs: Long = 0L

    override val isRecording: Boolean
        get() = recorder != null

    @Synchronized
    override fun startRecording(): Result<Unit> {
        val hasPermission = ContextCompat.checkSelfPermission(
            appContext,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
        if (!hasPermission) {
            VeltrixDiagnostics.logVoice(
                event = "audio_record_permission_missing",
                isError = true
            )
            return Result.failure(
                SecurityException("Microphone permission (RECORD_AUDIO) is required to record audio for transcription.")
            )
        }

        cancelRecording()

        val tempFile = File(
            appContext.cacheDir,
            "veltrix_transcribe_${UUID.randomUUID()}.m4a"
        )

        return try {
            val mediaRecorder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                MediaRecorder(appContext)
            } else {
                @Suppress("DEPRECATION")
                MediaRecorder()
            }

            mediaRecorder.apply {
                setAudioSource(MediaRecorder.AudioSource.MIC)
                setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
                setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
                setAudioSamplingRate(16_000)
                setAudioEncodingBitRate(64_000)
                setAudioChannels(1)
                setMaxDuration(MAX_DURATION_MS)
                setMaxFileSize(MAX_FILE_BYTES)
                setOutputFile(tempFile.absolutePath)
                prepare()
                start()
            }

            recorder = mediaRecorder
            outputFile = tempFile
            startedAtMs = runCatching { SystemClock.elapsedRealtime() }.getOrDefault(System.currentTimeMillis())

            VeltrixDiagnostics.logVoice(
                event = "audio_record_started",
                details = "mime=$AUDIO_MIME_TYPE maxDurationMs=$MAX_DURATION_MS"
            )
            Result.success(Unit)
        } catch (e: Exception) {
            VeltrixDiagnostics.logVoice(
                event = "audio_record_start_failed",
                details = "type=${e.javaClass.simpleName} msg=${e.message}",
                isError = true
            )
            runCatching { tempFile.delete() }
            cancelRecording()
            Result.failure(
                IllegalStateException("Could not start microphone recording on this device.", e)
            )
        }
    }

    @Synchronized
    override fun stopAndReadAudio(): Result<RecordedAudio> {
        val activeRecorder = recorder
            ?: return Result.failure(IllegalStateException("No active microphone recording to stop."))
        val activeFile = outputFile
        val elapsedMs = (runCatching { SystemClock.elapsedRealtime() }.getOrDefault(System.currentTimeMillis()) - startedAtMs)
            .coerceAtLeast(0L)

        recorder = null
        outputFile = null
        startedAtMs = 0L

        return try {
            activeRecorder.stop()
            activeRecorder.release()

            if (activeFile == null || !activeFile.exists()) {
                Result.failure(IllegalStateException("Recorded audio buffer was not created. Please try again."))
            } else {
                val bytes = activeFile.readBytes()
                if (bytes.isEmpty()) {
                    Result.failure(IllegalStateException("Recorded audio is empty. Hold or speak clearly before stopping."))
                } else {
                    VeltrixDiagnostics.logVoice(
                        event = "audio_record_stopped",
                        details = "bytes=${bytes.size} durationMs=$elapsedMs"
                    )
                    Result.success(
                        RecordedAudio(
                            bytes = bytes,
                            mimeType = AUDIO_MIME_TYPE,
                            durationMs = elapsedMs
                        )
                    )
                }
            }
        } catch (e: RuntimeException) {
            runCatching { activeRecorder.release() }
            VeltrixDiagnostics.logVoice(
                event = "audio_record_stop_failed",
                details = "type=${e.javaClass.simpleName} durationMs=$elapsedMs",
                isError = true
            )
            Result.failure(
                IllegalStateException("Recording was too short or interrupted. Please speak for at least 1 second.", e)
            )
        } finally {
            runCatching { activeFile?.delete() }
        }
    }

    @Synchronized
    override fun cancelRecording() {
        val activeRecorder = recorder
        val activeFile = outputFile
        recorder = null
        outputFile = null
        startedAtMs = 0L

        if (activeRecorder != null) {
            runCatching { activeRecorder.stop() }
            runCatching { activeRecorder.release() }
        }
        runCatching { activeFile?.delete() }
    }

    companion object {
        const val AUDIO_MIME_TYPE = "audio/mp4"
        private const val MAX_DURATION_MS = 120_000
        private const val MAX_FILE_BYTES = 10L * 1024L * 1024L
    }
}
