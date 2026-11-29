package com.example.core.ai

import com.example.core.ai.ProviderHttpSupport.JSON_MEDIA_TYPE
import com.example.domain.model.AiModelSpec
import com.example.domain.model.AiProvider
import com.example.domain.model.AiProviderException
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
 * Direct BYOK OpenAI Chat Completions adapter (`https://api.openai.com/v1`).
 * Never proxies user API keys through VELTRIX servers and never falls back to VELTRIX owner keys.
 */
class ByokOpenAiAdapter(
    private val okHttpClient: OkHttpClient = ProviderHttpSupport.defaultOkHttpClient(),
    private val baseUrl: String = DEFAULT_BASE_URL
) : AiProviderAdapter {

    override val provider: AiProvider = AiProvider.OPENAI

    override fun streamChat(
        model: AiModelSpec,
        apiKey: String?,
        userPrompt: String,
        systemInstruction: String,
        recentTurns: List<AiChatTurn>
    ): Flow<String> = flow {
        val key = requireApiKey(apiKey)
        val messages = buildMessagesArray(systemInstruction, recentTurns, userPrompt)
        val payload = JSONObject()
            .put("model", model.id)
            .put("messages", messages)
            .put("stream", true)
            .put("temperature", 0.7)
            .put("max_tokens", 1024)

        val req = Request.Builder()
            .url("$baseUrl/chat/completions")
            .post(payload.toString().toRequestBody(JSON_MEDIA_TYPE))
            .header("Authorization", "Bearer $key")
            .header("Accept", "text/event-stream")
            .build()

        val call = okHttpClient.newCall(req)
        try {
            call.execute().use { resp ->
                if (!resp.isSuccessful) {
                    val raw = resp.body?.string().orEmpty()
                    throw ProviderHttpSupport.mapByokHttpFailure(provider, resp.code, raw)
                }
                val source = resp.body?.source() ?: throw IOException("Empty OpenAI stream response.")
                var emittedAny = false
                while (!source.exhausted()) {
                    currentCoroutineContext().ensureActive()
                    val line = source.readUtf8Line() ?: break
                    if (line.startsWith("data:")) {
                        val data = line.removePrefix("data:").trim()
                        if (data == "[DONE]") break
                        if (data.isNotEmpty()) {
                            val piece = extractOpenAiDeltaText(data)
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
                        message = "OpenAI returned an empty response."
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
            val payload = JSONObject()
                .put("model", model.id)
                .put(
                    "messages",
                    JSONArray().put(JSONObject().put("role", "user").put("content", prompt))
                )
                .put("temperature", 0.15)
                .put("response_format", JSONObject().put("type", "json_object"))
                .put("max_tokens", 1024)

            val req = Request.Builder()
                .url("$baseUrl/chat/completions")
                .post(payload.toString().toRequestBody(JSON_MEDIA_TYPE))
                .header("Authorization", "Bearer $key")
                .header("Accept", "application/json")
                .build()

            okHttpClient.newCall(req).execute().use { resp ->
                val raw = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    throw ProviderHttpSupport.mapByokHttpFailure(provider, resp.code, raw)
                }
                extractOpenAiCompletionText(raw)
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
            val messages = JSONArray()
            if (systemInstruction.isNotBlank()) {
                messages.put(JSONObject().put("role", "system").put("content", systemInstruction))
            }
            val contentParts = JSONArray()
                .put(JSONObject().put("type", "text").put("text", prompt))
                .put(
                    JSONObject()
                        .put("type", "image_url")
                        .put(
                            "image_url",
                            JSONObject().put("url", "data:$mimeType;base64,$imageBase64")
                        )
                )
            messages.put(JSONObject().put("role", "user").put("content", contentParts))

            val payload = JSONObject()
                .put("model", model.id)
                .put("messages", messages)
                .put("temperature", 0.5)
                .put("max_tokens", 1024)

            val req = Request.Builder()
                .url("$baseUrl/chat/completions")
                .post(payload.toString().toRequestBody(JSON_MEDIA_TYPE))
                .header("Authorization", "Bearer $key")
                .header("Accept", "application/json")
                .build()

            okHttpClient.newCall(req).execute().use { resp ->
                val raw = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    throw ProviderHttpSupport.mapByokHttpFailure(provider, resp.code, raw)
                }
                extractOpenAiCompletionText(raw)
            }
        }
    }

    override suspend fun validateApiKey(rawApiKey: String): KeyValidationResult =
        withContext(Dispatchers.IO) {
            val cleaned = rawApiKey.trim()
            if (!cleaned.startsWith("sk-") || cleaned.length < 20 || cleaned.any { it.isWhitespace() }) {
                return@withContext KeyValidationResult.Invalid(
                    provider = provider,
                    reason = "OpenAI API keys must start with 'sk-' and contain no spaces."
                )
            }
            try {
                val req = Request.Builder()
                    .url("$baseUrl/models")
                    .get()
                    .header("Authorization", "Bearer $cleaned")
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
                message = "No OpenAI API key is saved. Add your OpenAI API key in AI Provider Settings or switch providers."
            )
        }
        return cleaned
    }

    companion object {
        const val DEFAULT_BASE_URL = "https://api.openai.com/v1"
        private const val MAX_HISTORY_TURNS = 6

        internal fun buildMessagesArray(
            systemInstruction: String,
            recentTurns: List<AiChatTurn>,
            userPrompt: String
        ): JSONArray {
            val messages = JSONArray()
            if (systemInstruction.isNotBlank()) {
                messages.put(JSONObject().put("role", "system").put("content", systemInstruction))
            }
            recentTurns.takeLast(MAX_HISTORY_TURNS).forEach { turn ->
                messages.put(JSONObject().put("role", "user").put("content", turn.userMessage))
                messages.put(JSONObject().put("role", "assistant").put("content", turn.assistantReply))
            }
            messages.put(JSONObject().put("role", "user").put("content", userPrompt))
            return messages
        }

        fun extractOpenAiDeltaText(rawEventJson: String): String {
            val root = runCatching { JSONObject(rawEventJson) }.getOrNull() ?: return ""
            val choices = root.optJSONArray("choices") ?: return ""
            if (choices.length() == 0) return ""
            val delta = choices.optJSONObject(0)?.optJSONObject("delta") ?: return ""
            return delta.optString("content").orEmpty()
        }

        fun extractOpenAiCompletionText(rawJson: String): String {
            val root = runCatching { JSONObject(rawJson) }.getOrNull() ?: return ""
            val choices = root.optJSONArray("choices") ?: return ""
            if (choices.length() == 0) return ""
            val message = choices.optJSONObject(0)?.optJSONObject("message") ?: return ""
            return message.optString("content").trim()
        }
    }
}
