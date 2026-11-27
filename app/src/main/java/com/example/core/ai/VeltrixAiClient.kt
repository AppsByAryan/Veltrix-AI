package com.example.core.ai

import android.util.Log
import com.example.domain.model.MemoryCandidate
import com.example.domain.model.MemoryCategory
import com.example.domain.model.MemoryConstraints
import com.example.domain.model.MemorySource
import com.google.firebase.Firebase
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.Schema
import com.google.firebase.ai.type.content
import com.google.firebase.ai.type.generationConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.withTimeout
import org.json.JSONObject

data class AiChatTurn(
    val userMessage: String,
    val assistantReply: String
)

/**
 * Modular AI provider boundary backed by Firebase AI Logic (`Firebase.ai` + App Check).
 * Zero API keys are embedded or required in the APK.
 */
interface VeltrixAiClient {
    fun streamAssistantResponse(
        userPrompt: String,
        systemInstruction: String,
        recentTurns: List<AiChatTurn>
    ): Flow<String>

    suspend fun extractStructuredMemories(
        userMessage: String,
        assistantReply: String
    ): Result<List<MemoryCandidate>>
}

class FirebaseVeltrixAiClient : VeltrixAiClient {

    // Lazily initialized lightweight JSON extractor (gemini-3.5-flash-lite, no billing required)
    private val memoryExtractorModel by lazy {
        val memoryItemSchema = Schema.obj(
            properties = mapOf(
                "category" to Schema.enumeration(
                    values = MemoryCategory.entries.map { it.name },
                    description = "Semantic memory category"
                ),
                "content" to Schema.string(
                    description = "Concise, durable, non-sensitive user preference, goal, interest, project, or explicit fact (max 200 chars)"
                ),
                "confidence" to Schema.double(
                    description = "Confidence score from 0.5 to 1.0"
                )
            )
        )

        val responseSchema = Schema.obj(
            properties = mapOf(
                "shouldSave" to Schema.boolean(
                    description = "True only if the user shared genuinely useful, durable personalisation information"
                ),
                "memories" to Schema.array(
                    items = memoryItemSchema,
                    description = "0 to 2 concise non-sensitive memory items. Empty when nothing durable should be saved."
                )
            )
        )

        val config = generationConfig {
            responseMimeType = "application/json"
            this.responseSchema = responseSchema
            temperature = 0.1f
        }

        Firebase.ai.generativeModel(
            modelName = MODEL_MEMORY_EXTRACTOR,
            generationConfig = config,
            systemInstruction = content {
                text(
                    """
                    You are VELTRIX's selective memory curator.
                    Inspect ONLY what the user explicitly shared and decide whether to save 0 to 2 durable, useful facts:
                    - Allowed: user preferences, preferred language/style, interests/hobbies, learning style, educational goals, ongoing projects, explicit non-sensitive facts.
                    - Do NOT save ordinary questions, temporary commands, greetings, or assistant replies.
                    - STRICTLY NEVER save passwords, PINs, OTPs, API keys, tokens, card/bank numbers, government IDs, or private credentials.
                    If nothing durable and non-sensitive was shared, return shouldSave=false and memories=[].
                    """.trimIndent()
                )
            }
        )
    }

    /**
     * Streams a personalised conversational reply from Gemini 3.8 Flash via Firebase AI Logic.
     * Transparently propagates real network, quota, timeout, and App Check errors.
     */
    override fun streamAssistantResponse(
        userPrompt: String,
        systemInstruction: String,
        recentTurns: List<AiChatTurn>
    ): Flow<String> = flow {
        val model = Firebase.ai.generativeModel(
            modelName = MODEL_CONVERSATION,
            systemInstruction = content { text(systemInstruction) }
        )

        val history = recentTurns
            .takeLast(MAX_HISTORY_TURNS)
            .flatMap { turn ->
                listOf(
                    content("user") { text(turn.userMessage) },
                    content("model") { text(turn.assistantReply) }
                )
            }

        try {
            withTimeout(CONVERSATION_TIMEOUT_MS) {
                val chat = model.startChat(history = history)
                var emittedAny = false
                chat.sendMessageStream(userPrompt).collect { chunk ->
                    val piece = chunk.text.orEmpty()
                    if (piece.isNotEmpty()) {
                        emittedAny = true
                        emit(piece)
                    }
                }
                if (!emittedAny) {
                    throw IllegalStateException("Gemini returned an empty response. Please try again.")
                }
            }
        } catch (e: TimeoutCancellationException) {
            Log.e(TAG, "Gemini streaming response timed out after 60s", e)
            throw IllegalStateException("VELTRIX timed out waiting for Gemini. Please try again.", e)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Firebase AI Logic streaming error", e)
            throw e
        }
    }

    /**
     * Extracts 0..2 structured candidate memories using strict JSON schema output.
     * Parses raw JSON directly without regex or markdown stripping.
     */
    override suspend fun extractStructuredMemories(
        userMessage: String,
        assistantReply: String
    ): Result<List<MemoryCandidate>> {
        val trimmedUser = userMessage.trim()
        if (trimmedUser.length < 8) {
            return Result.success(emptyList())
        }

        return try {
            val response = withTimeout(EXTRACTION_TIMEOUT_MS) {
                memoryExtractorModel.generateContent(
                    "User message:\n$trimmedUser\n\nAssistant reply (for context only, extract ONLY durable user facts):\n${assistantReply.take(400)}"
                )
            }
            val rawJson = response.text
                ?: return Result.success(emptyList())

            val parsed = parseStructuredMemoryJson(rawJson)
            Result.success(parsed)
        } catch (e: TimeoutCancellationException) {
            Log.w(TAG, "Structured memory extraction timed out; continuing safely")
            Result.failure(e)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Structured memory extraction unavailable: ${e.message}")
            Result.failure(e)
        }
    }

    companion object {
        private const val TAG = "VeltrixAiClient"
        const val MODEL_CONVERSATION = "gemini-3.8-flash"
        const val MODEL_MEMORY_EXTRACTOR = "gemini-3.5-flash-lite"
        private const val CONVERSATION_TIMEOUT_MS = 60_000L
        private const val EXTRACTION_TIMEOUT_MS = 30_000L
        private const val MAX_HISTORY_TURNS = 6

        /**
         * Pure JSON parser for schema-constrained extraction output (unit-testable directly).
         */
        fun parseStructuredMemoryJson(rawJson: String): List<MemoryCandidate> {
            val root = JSONObject(rawJson)
            if (!root.optBoolean("shouldSave", false)) {
                return emptyList()
            }
            val array = root.optJSONArray("memories") ?: return emptyList()
            val results = mutableListOf<MemoryCandidate>()
            for (i in 0 until minOf(array.length(), 3)) {
                val obj = array.optJSONObject(i) ?: continue
                val categoryRaw = obj.optString("category", "")
                val contentRaw = obj.optString("content", "").trim()
                val confidence = obj.optDouble("confidence", 0.85).coerceIn(0.0, 1.0)
                if (contentRaw.length in MemoryConstraints.MIN_CONTENT_LENGTH..MemoryConstraints.MAX_CONTENT_LENGTH) {
                    results += MemoryCandidate(
                        category = MemoryCategory.fromFirestoreValue(categoryRaw),
                        content = contentRaw,
                        source = MemorySource.CONVERSATION,
                        confidence = confidence
                    )
                }
            }
            return results
        }
    }
}
