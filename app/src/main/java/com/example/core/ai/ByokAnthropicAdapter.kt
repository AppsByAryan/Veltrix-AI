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
 * Direct BYOK Anthropic Claude Messages API adapter (`https://api.anthropic.com/v1`).
 * Sends requests directly over HTTPS with the user's Android Keystore-encrypted `x-api-key`.
 */
class ByokAnthropicAdapter(
    private val okHttpClient: OkHttpClient = ProviderHttpSupport.defaultOkHttpClient(),
    private val baseUrl: String = DEFAULT_BASE_URL
) : AiProviderAdapter {

    override val provider: AiProvider = AiProvider.ANTHROPIC

    override fun streamChat(
        model: AiModelSpec,
        apiKey: String?,
        userPrompt: String,
        systemInstruction: String,
        recentTurns: List<AiChatTurn>
    ): Flow<String> = flow {
        val key = requireApiKey(apiKey)
        val messages = JSONArray()
        recentTurns.takeLast(MAX_HISTORY_TURNS).forEach { turn ->
            messages.put(JSONObject().put("role", "user").put("content", turn.userMessage))
            messages.put(JSONObject().put("role", "assistant").put("content", turn.assistantReply))
        }
        messages.put(JSONObject().put("role", "user").put("content", userPrompt))

        val payload = JSONObject()
            .put("model", model.id)
            .put("max_tokens", 1024)
            .put("stream", true)
            .put("messages", messages)
        if (systemInstruction.isNotBlank()) {
            payload.put("system", systemInstruction)
        }

        val req = Request.Builder()
            .url("$baseUrl/messages")
            .post(payload.toString().toRequestBody(JSON_MEDIA_TYPE))
            .header("x-api-key", key)
            .header("anthropic-version", ANTHROPIC_API_VERSION)
            .header("Accept", "text/event-stream")
            .build()

        val call = okHttpClient.newCall(req)
        try {
            call.execute().use { resp ->
                if (!resp.isSuccessful) {
                    val raw = resp.body?.string().orEmpty()
                    throw ProviderHttpSupport.mapByokHttpFailure(provider, resp.code, raw)
                }
                val source = resp.body?.source() ?: throw IOException("Empty Anthropic stream response.")
                var emittedAny = false
                while (!source.exhausted()) {
                    currentCoroutineContext().ensureActive()
                    val line = source.readUtf8Line() ?: break
                    if (line.startsWith("data:")) {
                        val data = line.removePrefix("data:").trim()
                        if (data.isNotEmpty()) {
                            val piece = extractAnthropicDeltaText(data)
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
                        message = "Anthropic Claude returned an empty response."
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
                .put("max_tokens", 1024)
                .put("temperature", 0.15)
                .put(
                    "messages",
                    JSONArray().put(JSONObject().put("role", "user").put("content", prompt))
                )

            val req = Request.Builder()
                .url("$baseUrl/messages")
                .post(payload.toString().toRequestBody(JSON_MEDIA_TYPE))
                .header("x-api-key", key)
                .header("anthropic-version", ANTHROPIC_API_VERSION)
                .header("Accept", "application/json")
                .build()

            okHttpClient.newCall(req).execute().use { resp ->
                val raw = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    throw ProviderHttpSupport.mapByokHttpFailure(provider, resp.code, raw)
                }
                extractAnthropicMessageText(raw)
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
            val contentBlocks = JSONArray()
                .put(
                    JSONObject()
                        .put("type", "image")
                        .put(
                            "source",
                            JSONObject()
                                .put("type", "base64")
                                .put("media_type", mimeType)
                                .put("data", imageBase64)
                        )
                )
                .put(JSONObject().put("type", "text").put("text", prompt))

            val payload = JSONObject()
                .put("model", model.id)
                .put("max_tokens", 1024)
                .put(
                    "messages",
                    JSONArray().put(JSONObject().put("role", "user").put("content", contentBlocks))
                )
            if (systemInstruction.isNotBlank()) {
                payload.put("system", systemInstruction)
            }

            val req = Request.Builder()
                .url("$baseUrl/messages")
                .post(payload.toString().toRequestBody(JSON_MEDIA_TYPE))
                .header("x-api-key", key)
                .header("anthropic-version", ANTHROPIC_API_VERSION)
                .header("Accept", "application/json")
                .build()

            okHttpClient.newCall(req).execute().use { resp ->
                val raw = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    throw ProviderHttpSupport.mapByokHttpFailure(provider, resp.code, raw)
                }
                extractAnthropicMessageText(raw)
            }
        }
    }

    override suspend fun validateApiKey(rawApiKey: String): KeyValidationResult =
        withContext(Dispatchers.IO) {
            val cleaned = rawApiKey.trim()
            if (!cleaned.startsWith("sk-ant-") || cleaned.length < 24 || cleaned.any { it.isWhitespace() }) {
                return@withContext KeyValidationResult.Invalid(
                    provider = provider,
                    reason = "Anthropic API keys must start with 'sk-ant-' and contain no spaces."
                )
            }
            try {
                val req = Request.Builder()
                    .url("$baseUrl/models?limit=1")
                    .get()
                    .header("x-api-key", cleaned)
                    .header("anthropic-version", ANTHROPIC_API_VERSION)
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
                message = "No Anthropic Claude API key is saved. Add your key in AI Provider Settings or switch providers."
            )
        }
        return cleaned
    }

    companion object {
        const val DEFAULT_BASE_URL = "https://api.anthropic.com/v1"
        const val ANTHROPIC_API_VERSION = "2023-06-01"
        private const val MAX_HISTORY_TURNS = 6

        fun extractAnthropicDeltaText(rawEventJson: String): String {
            val root = runCatching { JSONObject(rawEventJson) }.getOrNull() ?: return ""
            if (root.optString("type") != "content_block_delta") return ""
            val delta = root.optJSONObject("delta") ?: return ""
            if (delta.optString("type") != "text_delta") return ""
            return delta.optString("text").orEmpty()
        }

        fun extractAnthropicMessageText(rawJson: String): String {
            val root = runCatching { JSONObject(rawJson) }.getOrNull() ?: return ""
            val content = root.optJSONArray("content") ?: return ""
            val sb = StringBuilder()
            for (i in 0 until content.length()) {
                val block = content.optJSONObject(i) ?: continue
                if (block.optString("type") == "text") {
                    sb.append(block.optString("text"))
                }
            }
            return sb.toString().trim()
        }
    }
}
