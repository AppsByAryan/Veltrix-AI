package com.example.core.ai

import com.example.core.supabase.SupabaseApiException
import com.example.core.supabase.SupabaseHttpClient
import com.example.domain.model.AiModelCatalog
import com.example.domain.model.AiModelSpec
import com.example.domain.model.AiProvider
import com.example.domain.model.AiProviderException
import com.example.domain.model.AssistantLanguage
import com.example.domain.model.FreeTierQuotaSnapshot
import com.example.domain.model.KeyValidationResult
import java.io.IOException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.flow
import org.json.JSONArray
import org.json.JSONObject

/**
 * VELTRIX Free Tier adapter backed by the authenticated `ai-router` Supabase Edge Function.
 *
 * ZERO-BUDGET GUARANTEES:
 * 1. Rejects any model not explicitly allowlisted for VELTRIX Free Tier BEFORE making a network call.
 * 2. Never embeds or requires owner API keys on Android.
 * 3. Translates server-side kill switch (`FREE_TIER_DISABLED`), paid-model blocks
 *    (`PAID_MODEL_BLOCKED`), rate limits (`RATE_LIMITED`), and daily/monthly quota exhaustion
 *    (`DAILY_QUOTA_EXHAUSTED` / `MONTHLY_QUOTA_EXHAUSTED`) into typed exceptions.
 */
class FreeTierGeminiAdapter(
    private val httpClient: SupabaseHttpClient
) : AiProviderAdapter {

    override val provider: AiProvider = AiProvider.GEMINI

    fun enforceFreeModelAllowlist(model: AiModelSpec) {
        if (!model.isAllowedInVeltrixFreeTier || !AiModelCatalog.isFreeTierModelAllowed(model.id)) {
            throw AiProviderException.PaidModelBlockedException(
                modelId = model.id,
                message = "${model.displayName} is not included in VELTRIX Free Tier. Select a Free Tier Gemini model or switch to Bring Your Own API Key (BYOK) in AI Provider Settings."
            )
        }
    }

    suspend fun fetchQuotaSnapshot(): Result<FreeTierQuotaSnapshot> = runCatching {
        val response = httpClient.invokeEdgeFunctionJson(
            functionName = AI_ROUTER_FUNCTION,
            payload = JSONObject().put("action", "quota_status"),
            authenticated = true
        )
        parseQuotaSnapshot(response)
    }

    override fun streamChat(
        model: AiModelSpec,
        apiKey: String?,
        userPrompt: String,
        systemInstruction: String,
        recentTurns: List<AiChatTurn>
    ): Flow<String> = flow {
        enforceFreeModelAllowlist(model)

        val historyJson = JSONArray()
        recentTurns.takeLast(MAX_HISTORY_TURNS).forEach { turn ->
            historyJson.put(JSONObject().put("role", "user").put("text", turn.userMessage))
            historyJson.put(JSONObject().put("role", "model").put("text", turn.assistantReply))
        }

        val payload = JSONObject()
            .put("action", "chat_stream")
            .put("provider", AiProvider.GEMINI.id)
            .put("modelId", model.id)
            .put("systemInstruction", systemInstruction)
            .put("userPrompt", userPrompt)
            .put("history", historyJson)

        var emittedAny = false
        httpClient.invokeEdgeFunctionSse(
            functionName = AI_ROUTER_FUNCTION,
            payload = payload
        ).collect { rawEventJson ->
            val piece = DirectGeminiAiClient.extractTextFromGeminiSseChunk(rawEventJson)
            if (piece.isNotEmpty()) {
                emittedAny = true
                emit(piece)
            }
        }
        if (!emittedAny) {
            throw AiProviderException.ProviderOutageException(
                provider = AiProvider.GEMINI,
                httpStatus = 502,
                message = "Gemini Free Tier returned an empty response. Please try again."
            )
        }
    }.catch { err ->
        throw mapFreeTierError(err)
    }

    override suspend fun completeJson(
        model: AiModelSpec,
        apiKey: String?,
        prompt: String
    ): Result<String> = runCatching {
        val memoryModel = AiModelCatalog.findById(AiModelCatalog.DEFAULT_FREE_MEMORY_MODEL_ID) ?: model
        enforceFreeModelAllowlist(memoryModel)

        val payload = JSONObject()
            .put("action", "extract_memory")
            .put("provider", AiProvider.GEMINI.id)
            .put("modelId", memoryModel.id)
            .put("userPrompt", prompt)

        val response = httpClient.invokeEdgeFunctionJson(
            functionName = AI_ROUTER_FUNCTION,
            payload = payload,
            authenticated = true
        )
        response.optString("text", "").trim()
    }.recoverCatching { err ->
        throw mapFreeTierError(err)
    }

    override suspend fun analyzeVision(
        model: AiModelSpec,
        apiKey: String?,
        imageBase64: String,
        mimeType: String,
        prompt: String,
        systemInstruction: String
    ): Result<String> = runCatching {
        enforceFreeModelAllowlist(model)

        val payload = JSONObject()
            .put("action", "analyze_vision")
            .put("provider", AiProvider.GEMINI.id)
            .put("modelId", model.id)
            .put("systemInstruction", systemInstruction)
            .put("userPrompt", prompt)
            .put("imageBase64", imageBase64)
            .put("mimeType", mimeType)

        val response = httpClient.invokeEdgeFunctionJson(
            functionName = AI_ROUTER_FUNCTION,
            payload = payload,
            authenticated = true
        )
        val reply = response.optString("text", "").trim()
        if (reply.isEmpty()) {
            throw AiProviderException.ProviderOutageException(
                provider = AiProvider.GEMINI,
                httpStatus = 502,
                message = "Gemini Free Tier Vision returned an empty analysis. Please try again."
            )
        }
        reply
    }.recoverCatching { err ->
        throw mapFreeTierError(err)
    }

    override suspend fun transcribeAudio(
        model: AiModelSpec,
        apiKey: String?,
        audioBase64: String,
        mimeType: String,
        language: AssistantLanguage
    ): Result<String> = runCatching {
        enforceFreeModelAllowlist(model)

        val payload = JSONObject()
            .put("action", "transcribe_audio")
            .put("provider", AiProvider.GEMINI.id)
            .put("modelId", model.id)
            .put("audioBase64", audioBase64)
            .put("mimeType", mimeType)

        val response = httpClient.invokeEdgeFunctionJson(
            functionName = AI_ROUTER_FUNCTION,
            payload = payload,
            authenticated = true
        )
        response.optString("text", "").trim()
    }.recoverCatching { err ->
        throw mapFreeTierError(err)
    }

    override suspend fun validateApiKey(rawApiKey: String): KeyValidationResult =
        KeyValidationResult.Invalid(
            provider = AiProvider.GEMINI,
            reason = "Free Tier does not require a personal API key."
        )

    private fun mapFreeTierError(err: Throwable): Throwable {
        if (err is AiProviderException) return err
        if (err is SupabaseApiException) {
            return when (err.reason.uppercase()) {
                "FREE_TIER_DISABLED" -> AiProviderException.FreeTierDisabledException(
                    message = err.message.ifBlank {
                        "VELTRIX Free Tier is temporarily paused by the administrator. You can connect your own API key (BYOK) in AI Provider Settings."
                    }
                )

                "PAID_MODEL_BLOCKED" -> AiProviderException.PaidModelBlockedException(
                    modelId = "",
                    message = err.message.ifBlank {
                        "Paid models are blocked in VELTRIX Free Tier to prevent unexpected charges. Switch to BYOK to use paid models."
                    }
                )

                "DAILY_QUOTA_EXHAUSTED", "MONTHLY_QUOTA_EXHAUSTED", "FREE_QUOTA_EXHAUSTED" ->
                    AiProviderException.QuotaExhaustedException(
                        scope = if (err.reason.uppercase().contains("MONTHLY")) "monthly" else "daily",
                        dailyUsed = 0,
                        dailyLimit = 0,
                        monthlyUsed = 0,
                        monthlyLimit = 0,
                        message = err.message.ifBlank {
                            "You have reached your VELTRIX Free Tier usage limit for now. You can wait for the quota reset or connect your own API key (BYOK) in Settings."
                        }
                    )

                "RATE_LIMITED" -> AiProviderException.RateLimitedException(
                    retryAfterSeconds = err.retryAfterSeconds ?: 60,
                    message = err.message.ifBlank {
                        "Too many requests in a short window. Please wait ${err.retryAfterSeconds ?: 60}s and try again."
                    }
                )

                "GEMINI_QUOTA_EXHAUSTED" -> AiProviderException.QuotaExhaustedException(
                    scope = "provider",
                    dailyUsed = 0,
                    dailyLimit = 0,
                    monthlyUsed = 0,
                    monthlyLimit = 0,
                    message = "Google's Gemini API free tier is currently busy or temporarily exhausted. VELTRIX will not switch to paid billing automatically. Try again later or use your own API key (BYOK)."
                )

                "AI_NOT_CONFIGURED", "BACKEND_NOT_CONFIGURED" ->
                    AiProviderException.ProviderOutageException(
                        provider = AiProvider.GEMINI,
                        httpStatus = 503,
                        message = err.message
                    )

                else -> if (err.statusCode in 500..599) {
                    AiProviderException.ProviderOutageException(
                        provider = AiProvider.GEMINI,
                        httpStatus = err.statusCode,
                        message = err.message.ifBlank {
                            "VELTRIX Free Tier is temporarily unavailable (HTTP ${err.statusCode}). Please try again shortly."
                        },
                        cause = err
                    )
                } else {
                    err
                }
            }
        }
        if (err is IOException) {
            return IOException("Network unavailable. Check your internet connection and try again.", err)
        }
        return err
    }

    companion object {
        const val AI_ROUTER_FUNCTION = "ai-router"
        private const val MAX_HISTORY_TURNS = 6

        fun parseQuotaSnapshot(json: JSONObject): FreeTierQuotaSnapshot {
            val modelsArray = json.optJSONArray("availableFreeModels")
            val models = buildList {
                if (modelsArray != null) {
                    for (i in 0 until modelsArray.length()) {
                        val id = modelsArray.optString(i).trim()
                        if (id.isNotEmpty()) add(id)
                    }
                }
            }.ifEmpty {
                listOf(
                    AiModelCatalog.DEFAULT_FREE_MODEL_ID,
                    AiModelCatalog.DEFAULT_FREE_MEMORY_MODEL_ID
                )
            }

            return FreeTierQuotaSnapshot(
                freeTierEnabled = json.optBoolean("freeTierEnabled", true),
                killSwitchMessage = json.optString("killSwitchMessage").takeIf { it.isNotBlank() },
                dailyUsed = json.optInt("dailyUsed", 0).coerceAtLeast(0),
                dailyLimit = json.optInt("dailyLimit", 30).coerceAtLeast(1),
                monthlyUsed = json.optInt("monthlyUsed", 0).coerceAtLeast(0),
                monthlyLimit = json.optInt("monthlyLimit", 300).coerceAtLeast(1),
                rateLimitWindowSeconds = json.optInt("rateLimitWindowSeconds", 60).coerceAtLeast(1),
                rateLimitMaxRequests = json.optInt("rateLimitMaxRequests", 8).coerceAtLeast(1),
                availableFreeModels = models,
                providerConfigured = json.optBoolean("providerConfigured", true),
                fetchedAtMillis = System.currentTimeMillis()
            )
        }
    }
}
