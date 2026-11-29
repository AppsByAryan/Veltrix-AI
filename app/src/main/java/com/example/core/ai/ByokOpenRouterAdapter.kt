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
 * Direct BYOK OpenRouter API adapter (`https://openrouter.ai/api/v1`).
 * Uses OpenAI-compatible Chat Completions with OpenRouter attribution headers and `/auth/key` validation.
 */
class ByokOpenRouterAdapter(
    private val okHttpClient: OkHttpClient = ProviderHttpSupport.defaultOkHttpClient(),
    private val baseUrl: String = DEFAULT_BASE_URL
) : AiProviderAdapter {

    override val provider: AiProvider = AiProvider.OPENROUTER

    override fun streamChat(
        model: AiModelSpec,
        apiKey: String?,
        userPrompt: String,
        systemInstruction: String,
        recentTurns: List<AiChatTurn>
    ): Flow<String> = flow {
        val key = requireApiKey(apiKey)
        val messages = ByokOpenAiAdapter.buildMessagesArray(systemInstruction, recentTurns, userPrompt)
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
            .header("HTTP-Referer", VELTRIX_REFERER)
            .header("X-Title", VELTRIX_APP_TITLE)
            .header("Accept", "text/event-stream")
            .build()

        val call = okHttpClient.newCall(req)
        try {
            call.execute().use { resp ->
                if (!resp.isSuccessful) {
                    val raw = resp.body?.string().orEmpty()
                    throw ProviderHttpSupport.mapByokHttpFailure(provider, resp.code, raw)
                }
                val source = resp.body?.source() ?: throw IOException("Empty OpenRouter stream response.")
                var emittedAny = false
                while (!source.exhausted()) {
                    currentCoroutineContext().ensureActive()
                    val line = source.readUtf8Line() ?: break
                    if (line.startsWith("data:")) {
                        val data = line.removePrefix("data:").trim()
                        if (data == "[DONE]") break
                        if (data.isNotEmpty()) {
                            val piece = ByokOpenAiAdapter.extractOpenAiDeltaText(data)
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
                        message = "OpenRouter returned an empty response."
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
                .put("max_tokens", 1024)

            val req = Request.Builder()
                .url("$baseUrl/chat/completions")
                .post(payload.toString().toRequestBody(JSON_MEDIA_TYPE))
                .header("Authorization", "Bearer $key")
                .header("HTTP-Referer", VELTRIX_REFERER)
                .header("X-Title", VELTRIX_APP_TITLE)
                .header("Accept", "application/json")
                .build()

            okHttpClient.newCall(req).execute().use { resp ->
                val raw = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    throw ProviderHttpSupport.mapByokHttpFailure(provider, resp.code, raw)
                }
                ByokOpenAiAdapter.extractOpenAiCompletionText(raw)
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
                .header("HTTP-Referer", VELTRIX_REFERER)
                .header("X-Title", VELTRIX_APP_TITLE)
                .header("Accept", "application/json")
                .build()

            okHttpClient.newCall(req).execute().use { resp ->
                val raw = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    throw ProviderHttpSupport.mapByokHttpFailure(provider, resp.code, raw)
                }
                ByokOpenAiAdapter.extractOpenAiCompletionText(raw)
            }
        }
    }

    override suspend fun validateApiKey(rawApiKey: String): KeyValidationResult =
        withContext(Dispatchers.IO) {
            val cleaned = rawApiKey.trim()
            if (!cleaned.startsWith("sk-or-") || cleaned.length < 20 || cleaned.any { it.isWhitespace() }) {
                return@withContext KeyValidationResult.Invalid(
                    provider = provider,
                    reason = "OpenRouter API keys must start with 'sk-or-' and contain no spaces."
                )
            }
            try {
                val req = Request.Builder()
                    .url("$baseUrl/auth/key")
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
                message = "No OpenRouter API key is saved. Add your OpenRouter key in AI Provider Settings or switch providers."
            )
        }
        return cleaned
    }

    companion object {
        const val DEFAULT_BASE_URL = "https://openrouter.ai/api/v1"
        private const val VELTRIX_REFERER = "https://github.com/AppsByAryan/Veltrix-AI"
        private const val VELTRIX_APP_TITLE = "VELTRIX AI"
    }
}
