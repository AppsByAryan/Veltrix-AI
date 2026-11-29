package com.example.core.ai

import com.example.core.ai.ProviderHttpSupport.JSON_MEDIA_TYPE
import com.example.domain.model.AiModelSpec
import com.example.domain.model.AiProvider
import com.example.domain.model.AiProviderException
import com.example.domain.model.AssistantLanguage
import com.example.domain.model.KeyValidationResult
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject

/**
 * Direct BYOK Google Gemini adapter.
 * Sends requests directly over HTTPS from the Android device to Google's Generative Language API
 * using the user's Android Keystore-encrypted API key — never proxying or storing the user's key
 * on VELTRIX's Supabase backend.
 */
class ByokGeminiAdapter(
    private val okHttpClient: OkHttpClient = ProviderHttpSupport.defaultOkHttpClient(),
    private val baseUrl: String = DEFAULT_BASE_URL
) : AiProviderAdapter {

    override val provider: AiProvider = AiProvider.GEMINI

    override fun streamChat(
        model: AiModelSpec,
        apiKey: String?,
        userPrompt: String,
        systemInstruction: String,
        recentTurns: List<AiChatTurn>
    ): Flow<String> = flow {
        val key = requireApiKey(apiKey)
        val contents = JSONArray()
        recentTurns.takeLast(MAX_HISTORY_TURNS).forEach { turn ->
            contents.put(
                JSONObject()
                    .put("role", "user")
                    .put("parts", JSONArray().put(JSONObject().put("text", turn.userMessage)))
            )
            contents.put(
                JSONObject()
                    .put("role", "model")
                    .put("parts", JSONArray().put(JSONObject().put("text", turn.assistantReply)))
            )
        }
        contents.put(
            JSONObject()
                .put("role", "user")
                .put("parts", JSONArray().put(JSONObject().put("text", userPrompt)))
        )

        val body = JSONObject()
            .put("contents", contents)
            .put(
                "generationConfig",
                JSONObject()
                    .put("temperature", 0.7)
                    .put("topP", 0.92)
                    .put("maxOutputTokens", 1024)
            )
        if (systemInstruction.isNotBlank()) {
            body.put(
                "systemInstruction",
                JSONObject().put("parts", JSONArray().put(JSONObject().put("text", systemInstruction)))
            )
        }

        val req = Request.Builder()
            .url("$baseUrl/models/${model.id}:streamGenerateContent?alt=sse")
            .post(body.toString().toRequestBody(JSON_MEDIA_TYPE))
            .header("x-goog-api-key", key)
            .header("Accept", "text/event-stream")
            .build()

        val call = okHttpClient.newCall(req)
        try {
            call.execute().use { resp ->
                if (!resp.isSuccessful) {
                    val raw = resp.body?.string().orEmpty()
                    throw ProviderHttpSupport.mapByokHttpFailure(provider, resp.code, raw)
                }
                val source = resp.body?.source() ?: throw IOException("Empty Gemini stream response.")
                var emittedAny = false
                while (!source.exhausted()) {
                    currentCoroutineContext().ensureActive()
                    val line = source.readUtf8Line() ?: break
                    if (line.startsWith("data:")) {
                        val data = line.removePrefix("data:").trim()
                        if (data.isNotEmpty() && data != "[DONE]") {
                            val piece = DirectGeminiAiClient.extractTextFromGeminiSseChunk(data)
                            if (piece.isNotEmpty()) {
                                emittedAny = true
                                emit(piece)
                            }
                        }
                    }
                }
                if (!emittedAny) {
                    throw AiProviderException.ProviderOutageException(
                        provider = provider,
                        httpStatus = 502,
                        message = "Google Gemini returned an empty response."
                    )
                }
            }
        } finally {
            call.cancel()
        }
    }.flowOn(Dispatchers.IO)

    override suspend fun completeJson(
        model: AiModelSpec,
        apiKey: String?,
        prompt: String
    ): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val key = requireApiKey(apiKey)
            val body = JSONObject()
                .put(
                    "contents",
                    JSONArray().put(
                        JSONObject()
                            .put("role", "user")
                            .put("parts", JSONArray().put(JSONObject().put("text", prompt)))
                    )
                )
                .put(
                    "generationConfig",
                    JSONObject()
                        .put("temperature", 0.15)
                        .put("responseMimeType", "application/json")
                        .put("maxOutputTokens", 1024)
                )

            val req = Request.Builder()
                .url("$baseUrl/models/${model.id}:generateContent")
                .post(body.toString().toRequestBody(JSON_MEDIA_TYPE))
                .header("x-goog-api-key", key)
                .header("Accept", "application/json")
                .build()

            okHttpClient.newCall(req).execute().use { resp ->
                val raw = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    throw ProviderHttpSupport.mapByokHttpFailure(provider, resp.code, raw)
                }
                DirectGeminiAiClient.extractTextFromGeminiSseChunk(raw).trim()
            }
        }
    }

    override suspend fun analyzeVision(
        model: AiModelSpec,
        apiKey: String?,
        imageBase64: String,
        mimeType: String,
        prompt: String,
        systemInstruction: String
    ): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val key = requireApiKey(apiKey)
            val parts = JSONArray()
                .put(JSONObject().put("text", prompt))
                .put(
                    JSONObject().put(
                        "inlineData",
                        JSONObject()
                            .put("mimeType", mimeType)
                            .put("data", imageBase64)
                    )
                )

            val body = JSONObject()
                .put("contents", JSONArray().put(JSONObject().put("role", "user").put("parts", parts)))
                .put(
                    "generationConfig",
                    JSONObject()
                        .put("temperature", 0.5)
                        .put("maxOutputTokens", 1024)
                )
            if (systemInstruction.isNotBlank()) {
                body.put(
                    "systemInstruction",
                    JSONObject().put("parts", JSONArray().put(JSONObject().put("text", systemInstruction)))
                )
            }

            val req = Request.Builder()
                .url("$baseUrl/models/${model.id}:generateContent")
                .post(body.toString().toRequestBody(JSON_MEDIA_TYPE))
                .header("x-goog-api-key", key)
                .header("Accept", "application/json")
                .build()

            okHttpClient.newCall(req).execute().use { resp ->
                val raw = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    throw ProviderHttpSupport.mapByokHttpFailure(provider, resp.code, raw)
                }
                DirectGeminiAiClient.extractTextFromGeminiSseChunk(raw).trim()
            }
        }
    }

    override suspend fun transcribeAudio(
        model: AiModelSpec,
        apiKey: String?,
        audioBase64: String,
        mimeType: String,
        language: AssistantLanguage
    ): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val key = requireApiKey(apiKey)
            val parts = JSONArray()
                .put(
                    JSONObject().put(
                        "text",
                        "Transcribe the user's speech accurately into clean plain text. Return ONLY the spoken transcript with no commentary, timestamps, or quotes."
                    )
                )
                .put(
                    JSONObject().put(
                        "inlineData",
                        JSONObject()
                            .put("mimeType", mimeType)
                            .put("data", audioBase64)
                    )
                )

            val body = JSONObject()
                .put("contents", JSONArray().put(JSONObject().put("role", "user").put("parts", parts)))
                .put(
                    "generationConfig",
                    JSONObject()
                        .put("temperature", 0.1)
                        .put("maxOutputTokens", 512)
                )

            val req = Request.Builder()
                .url("$baseUrl/models/${model.id}:generateContent")
                .post(body.toString().toRequestBody(JSON_MEDIA_TYPE))
                .header("x-goog-api-key", key)
                .header("Accept", "application/json")
                .build()

            okHttpClient.newCall(req).execute().use { resp ->
                val raw = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    throw ProviderHttpSupport.mapByokHttpFailure(provider, resp.code, raw)
                }
                DirectGeminiAiClient.extractTextFromGeminiSseChunk(raw).trim()
            }
        }
    }

    override suspend fun validateApiKey(rawApiKey: String): KeyValidationResult =
        withContext(Dispatchers.IO) {
            val cleaned = rawApiKey.trim()
            if (cleaned.length < 20 || cleaned.any { it.isWhitespace() }) {
                return@withContext KeyValidationResult.Invalid(
                    provider = provider,
                    reason = "Google Gemini API keys typically start with 'AIza' and contain no spaces."
                )
            }
            try {
                val req = Request.Builder()
                    .url("$baseUrl/models?pageSize=1")
                    .get()
                    .header("x-goog-api-key", cleaned)
                    .header("Accept", "application/json")
                    .build()

                okHttpClient.newCall(req).execute().use { resp ->
                    val raw = resp.body?.string().orEmpty()
                    ProviderHttpSupport.mapKeyValidationHttpStatus(provider, resp.code, raw)
                }
            } catch (e: Exception) {
                ProviderHttpSupport.mapValidationException(provider, e)
            }
        }

    private fun requireApiKey(apiKey: String?): String {
        val cleaned = apiKey?.trim().orEmpty()
        if (cleaned.isBlank()) {
            throw AiProviderException.MissingApiKeyException(
                provider = provider,
                message = "No Google Gemini BYOK API key is configured. Add your key in AI Provider Settings or switch back to Free Tier."
            )
        }
        return cleaned
    }

    companion object {
        const val DEFAULT_BASE_URL = "https://generativelanguage.googleapis.com/v1beta"
        private const val MAX_HISTORY_TURNS = 6
    }
}
