package com.example.core.ai

import com.example.domain.model.AiModelSpec
import com.example.domain.model.AiProvider
import com.example.domain.model.AiProviderException
import com.example.domain.model.AssistantLanguage
import com.example.domain.model.KeyValidationResult
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.flow.Flow
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import org.json.JSONObject

/**
 * Provider-independent AI execution contract.
 * Each provider (VELTRIX Free Tier Gemini, BYOK Gemini, BYOK OpenAI, BYOK Anthropic, BYOK OpenRouter)
 * implements this interface in its own isolated module so adding new providers requires zero changes
 * to ViewModels or UI screens.
 */
interface AiProviderAdapter {
    val provider: AiProvider

    fun streamChat(
        model: AiModelSpec,
        apiKey: String?,
        userPrompt: String,
        systemInstruction: String,
        recentTurns: List<AiChatTurn>
    ): Flow<String>

    suspend fun completeJson(
        model: AiModelSpec,
        apiKey: String?,
        prompt: String
    ): Result<String>

    suspend fun analyzeVision(
        model: AiModelSpec,
        apiKey: String?,
        imageBase64: String,
        mimeType: String,
        prompt: String,
        systemInstruction: String
    ): Result<String>

    suspend fun transcribeAudio(
        model: AiModelSpec,
        apiKey: String?,
        audioBase64: String,
        mimeType: String,
        language: AssistantLanguage
    ): Result<String> = Result.failure(
        AiProviderException.UnsupportedFeatureException(
            provider = provider,
            modelId = model.id,
            featureName = "Audio transcription",
            message = "${model.displayName} (${provider.displayName}) does not support direct audio transcription. Switch to a Gemini model for voice note transcription."
        )
    )

    suspend fun validateApiKey(rawApiKey: String): KeyValidationResult
}

internal object ProviderHttpSupport {
    val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()

    fun defaultOkHttpClient(): OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .build()

    fun extractErrorMessage(rawBody: String, fallback: String): String {
        val json = runCatching { JSONObject(rawBody) }.getOrNull() ?: return fallback
        val nestedError = json.optJSONObject("error")
        return nestedError?.optString("message")?.takeIf { it.isNotBlank() }
            ?: json.optString("message").takeIf { it.isNotBlank() }
            ?: json.optString("error").takeIf { it.isNotBlank() && !it.startsWith("{") }
            ?: fallback
    }

    fun mapByokHttpFailure(
        provider: AiProvider,
        statusCode: Int,
        rawBody: String
    ): AiProviderException {
        val detail = extractErrorMessage(rawBody, "${provider.displayName} returned HTTP $statusCode.")
        val lower = detail.lowercase()
        return when (statusCode) {
            401, 403 -> {
                val revoked = lower.contains("revok") || lower.contains("expir") ||
                    lower.contains("deactivat") || lower.contains("disabled")
                val msg = if (revoked) {
                    "Your ${provider.displayName} API key appears expired or revoked. Update or replace it in AI Provider Settings. VELTRIX will not fall back to another provider."
                } else {
                    "Your ${provider.displayName} API key was rejected (HTTP $statusCode). Please verify your key and permissions in AI Provider Settings."
                }
                AiProviderException.InvalidApiKeyException(
                    provider = provider,
                    isRevokedOrExpired = revoked,
                    message = msg
                )
            }

            402 -> AiProviderException.InvalidApiKeyException(
                provider = provider,
                isRevokedOrExpired = false,
                message = "Your ${provider.displayName} account has insufficient credits or billing is not enabled. Check billing on your ${provider.displayName} dashboard."
            )

            429 -> AiProviderException.RateLimitedException(
                retryAfterSeconds = 30,
                message = "Your ${provider.displayName} API key hit its provider rate limit or quota ($detail). Please wait and retry or check your ${provider.displayName} usage limits."
            )

            in 500..599 -> AiProviderException.ProviderOutageException(
                provider = provider,
                httpStatus = statusCode,
                message = "${provider.displayName} is currently experiencing a service outage (HTTP $statusCode). Please try again shortly."
            )

            else -> AiProviderException.ProviderOutageException(
                provider = provider,
                httpStatus = statusCode,
                message = "${provider.displayName} request failed (HTTP $statusCode): $detail"
            )
        }
    }

    fun mapKeyValidationHttpStatus(
        provider: AiProvider,
        statusCode: Int,
        rawBody: String
    ): KeyValidationResult {
        if (statusCode in 200..299) {
            return KeyValidationResult.Valid(
                provider = provider,
                detailMessage = "${provider.displayName} API key verified successfully."
            )
        }
        val detail = extractErrorMessage(rawBody, "HTTP $statusCode")
        val lower = detail.lowercase()
        return when (statusCode) {
            400, 401, 403 -> {
                val revoked = lower.contains("revok") || lower.contains("expir") || lower.contains("disabled")
                KeyValidationResult.Invalid(
                    provider = provider,
                    reason = if (revoked) {
                        "${provider.displayName} reported this API key is expired or revoked."
                    } else {
                        "${provider.displayName} rejected this API key: $detail"
                    },
                    isRevokedOrExpired = revoked
                )
            }

            429 -> KeyValidationResult.Valid(
                provider = provider,
                detailMessage = "${provider.displayName} recognized your key (currently rate-limited by provider)."
            )

            else -> KeyValidationResult.NetworkOrOutage(
                provider = provider,
                reason = "${provider.displayName} validation failed (HTTP $statusCode). Try again shortly."
            )
        }
    }

    fun mapValidationException(provider: AiProvider, err: Throwable): KeyValidationResult =
        when (err) {
            is IOException -> KeyValidationResult.NetworkOrOutage(
                provider = provider,
                reason = "Network unavailable while verifying your ${provider.displayName} API key."
            )

            else -> KeyValidationResult.NetworkOrOutage(
                provider = provider,
                reason = err.message?.takeIf { it.isNotBlank() }
                    ?: "Could not reach ${provider.displayName} to verify the key."
            )
        }
}
