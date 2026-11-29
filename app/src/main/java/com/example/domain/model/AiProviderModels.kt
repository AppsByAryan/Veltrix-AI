package com.example.domain.model

import java.util.Locale

/**
 * Determines whether VELTRIX routes AI requests through VELTRIX's zero-budget Gemini Free Tier
 * backend or directly to a user-selected provider using the user's own encrypted API key.
 */
enum class AiAccessMode(val storageValue: String, val displayLabel: String) {
    FREE_TIER("FREE_TIER", "Free Tier"),
    BYOK("BYOK", "Bring Your Own Key (BYOK)");

    companion object {
        fun fromStorageValue(raw: String?): AiAccessMode =
            entries.firstOrNull { it.storageValue.equals(raw?.trim(), ignoreCase = true) }
                ?: FREE_TIER
    }
}

/**
 * Supported AI providers for VELTRIX's modular multi-provider architecture.
 */
enum class AiProvider(
    val id: String,
    val displayName: String,
    val keyPrefixHint: String,
    val billingNotice: String,
    val supportsVeltrixFreeTier: Boolean,
    val supportsStreaming: Boolean,
    val supportsVision: Boolean,
    val supportsAudioTranscription: Boolean,
    val supportsLiveVoice: Boolean
) {
    GEMINI(
        id = "gemini",
        displayName = "Google Gemini",
        keyPrefixHint = "AIza…",
        billingNotice = "Google Gemini offers a free API tier on selected models; paid usage or higher rate limits are billed to your Google AI Studio account.",
        supportsVeltrixFreeTier = true,
        supportsStreaming = true,
        supportsVision = true,
        supportsAudioTranscription = true,
        supportsLiveVoice = true
    ),
    OPENAI(
        id = "openai",
        displayName = "OpenAI",
        keyPrefixHint = "sk-…",
        billingNotice = "All OpenAI API calls are billed directly to your OpenAI platform account according to OpenAI pricing and limits.",
        supportsVeltrixFreeTier = false,
        supportsStreaming = true,
        supportsVision = true,
        supportsAudioTranscription = false,
        supportsLiveVoice = false
    ),
    ANTHROPIC(
        id = "anthropic",
        displayName = "Anthropic Claude",
        keyPrefixHint = "sk-ant-…",
        billingNotice = "All Anthropic Claude API calls are billed directly to your Anthropic Console account according to Anthropic pricing and limits.",
        supportsVeltrixFreeTier = false,
        supportsStreaming = true,
        supportsVision = true,
        supportsAudioTranscription = false,
        supportsLiveVoice = false
    ),
    OPENROUTER(
        id = "openrouter",
        displayName = "OpenRouter",
        keyPrefixHint = "sk-or-…",
        billingNotice = "OpenRouter routes requests under your own OpenRouter account. Selected ':free' models may carry provider free limits; paid models use your OpenRouter credits.",
        supportsVeltrixFreeTier = false,
        supportsStreaming = true,
        supportsVision = true,
        supportsAudioTranscription = false,
        supportsLiveVoice = false
    );

    companion object {
        fun fromId(raw: String?): AiProvider =
            entries.firstOrNull { it.id.equals(raw?.trim(), ignoreCase = true) } ?: GEMINI
    }
}

/**
 * Verified pricing/availability classification shown clearly in the model selector.
 */
enum class ModelPricingTier(val badgeLabel: String) {
    FREE_TIER_INCLUDED("Free Tier"),
    BYOK_FREE_OR_PAID("BYOK • Free/Paid"),
    PAID_BYOK_ONLY("Paid • BYOK Only")
}

/**
 * Capability-aware model descriptor so VELTRIX never assumes all models support the same features.
 */
data class AiModelSpec(
    val id: String,
    val displayName: String,
    val provider: AiProvider,
    val pricingTier: ModelPricingTier,
    val isAllowedInVeltrixFreeTier: Boolean,
    val supportsStreaming: Boolean,
    val supportsVision: Boolean,
    val supportsAudioTranscription: Boolean,
    val supportsStructuredJson: Boolean,
    val contextWindowLabel: String,
    val summary: String
) {
    val isPaidOnly: Boolean
        get() = pricingTier == ModelPricingTier.PAID_BYOK_ONLY
}

/**
 * Verified catalog of supported models organized by provider.
 *
 * ZERO-BUDGET INVARIANT:
 * - Only `gemini-2.5-flash` and `gemini-2.5-flash-lite` are allowlisted for VELTRIX Free Tier.
 * - Paid models are strictly blocked in Free Tier both on-device and on Supabase Edge Functions.
 */
object AiModelCatalog {

    const val DEFAULT_FREE_MODEL_ID = "gemini-2.5-flash"
    const val DEFAULT_FREE_MEMORY_MODEL_ID = "gemini-2.5-flash-lite"

    val allModels: List<AiModelSpec> = listOf(
        // Google Gemini
        AiModelSpec(
            id = "gemini-2.5-flash",
            displayName = "Gemini 2.5 Flash",
            provider = AiProvider.GEMINI,
            pricingTier = ModelPricingTier.FREE_TIER_INCLUDED,
            isAllowedInVeltrixFreeTier = true,
            supportsStreaming = true,
            supportsVision = true,
            supportsAudioTranscription = true,
            supportsStructuredJson = true,
            contextWindowLabel = "1M tokens",
            summary = "Fast multimodal model included in VELTRIX Free Tier & Google Gemini free API tier."
        ),
        AiModelSpec(
            id = "gemini-2.5-flash-lite",
            displayName = "Gemini 2.5 Flash-Lite",
            provider = AiProvider.GEMINI,
            pricingTier = ModelPricingTier.FREE_TIER_INCLUDED,
            isAllowedInVeltrixFreeTier = true,
            supportsStreaming = true,
            supportsVision = true,
            supportsAudioTranscription = true,
            supportsStructuredJson = true,
            contextWindowLabel = "1M tokens",
            summary = "Ultra-low-latency model included in VELTRIX Free Tier for quick replies & memory."
        ),
        AiModelSpec(
            id = "gemini-2.5-pro",
            displayName = "Gemini 2.5 Pro",
            provider = AiProvider.GEMINI,
            pricingTier = ModelPricingTier.PAID_BYOK_ONLY,
            isAllowedInVeltrixFreeTier = false,
            supportsStreaming = true,
            supportsVision = true,
            supportsAudioTranscription = true,
            supportsStructuredJson = true,
            contextWindowLabel = "1M tokens",
            summary = "Advanced reasoning & coding model. Requires your own Gemini API key (BYOK)."
        ),

        // OpenAI (BYOK Only)
        AiModelSpec(
            id = "gpt-4o-mini",
            displayName = "GPT-4o mini",
            provider = AiProvider.OPENAI,
            pricingTier = ModelPricingTier.PAID_BYOK_ONLY,
            isAllowedInVeltrixFreeTier = false,
            supportsStreaming = true,
            supportsVision = true,
            supportsAudioTranscription = false,
            supportsStructuredJson = true,
            contextWindowLabel = "128K tokens",
            summary = "Fast, cost-efficient multimodal OpenAI model (BYOK)."
        ),
        AiModelSpec(
            id = "gpt-4.1-mini",
            displayName = "GPT-4.1 mini",
            provider = AiProvider.OPENAI,
            pricingTier = ModelPricingTier.PAID_BYOK_ONLY,
            isAllowedInVeltrixFreeTier = false,
            supportsStreaming = true,
            supportsVision = true,
            supportsAudioTranscription = false,
            supportsStructuredJson = true,
            contextWindowLabel = "1M tokens",
            summary = "Strong instruction-following and coding OpenAI model (BYOK)."
        ),
        AiModelSpec(
            id = "gpt-4o",
            displayName = "GPT-4o",
            provider = AiProvider.OPENAI,
            pricingTier = ModelPricingTier.PAID_BYOK_ONLY,
            isAllowedInVeltrixFreeTier = false,
            supportsStreaming = true,
            supportsVision = true,
            supportsAudioTranscription = false,
            supportsStructuredJson = true,
            contextWindowLabel = "128K tokens",
            summary = "Flagship multimodal OpenAI model billed to your OpenAI key (BYOK)."
        ),

        // Anthropic Claude (BYOK Only)
        AiModelSpec(
            id = "claude-3-5-haiku-latest",
            displayName = "Claude 3.5 Haiku",
            provider = AiProvider.ANTHROPIC,
            pricingTier = ModelPricingTier.PAID_BYOK_ONLY,
            isAllowedInVeltrixFreeTier = false,
            supportsStreaming = true,
            supportsVision = true,
            supportsAudioTranscription = false,
            supportsStructuredJson = true,
            contextWindowLabel = "200K tokens",
            summary = "Fast, concise Anthropic Claude model billed to your Anthropic key (BYOK)."
        ),
        AiModelSpec(
            id = "claude-sonnet-4-20250514",
            displayName = "Claude Sonnet 4",
            provider = AiProvider.ANTHROPIC,
            pricingTier = ModelPricingTier.PAID_BYOK_ONLY,
            isAllowedInVeltrixFreeTier = false,
            supportsStreaming = true,
            supportsVision = true,
            supportsAudioTranscription = false,
            supportsStructuredJson = true,
            contextWindowLabel = "200K tokens",
            summary = "High-intelligence reasoning & writing Claude model (BYOK)."
        ),

        // OpenRouter (BYOK Only)
        AiModelSpec(
            id = "meta-llama/llama-3.3-70b-instruct:free",
            displayName = "Llama 3.3 70B Instruct (:free)",
            provider = AiProvider.OPENROUTER,
            pricingTier = ModelPricingTier.BYOK_FREE_OR_PAID,
            isAllowedInVeltrixFreeTier = false,
            supportsStreaming = true,
            supportsVision = false,
            supportsAudioTranscription = false,
            supportsStructuredJson = true,
            contextWindowLabel = "128K tokens",
            summary = "OpenRouter free-routed text model (requires your own OpenRouter API key; subject to OpenRouter free limits)."
        ),
        AiModelSpec(
            id = "google/gemini-2.5-flash",
            displayName = "Gemini 2.5 Flash (OpenRouter)",
            provider = AiProvider.OPENROUTER,
            pricingTier = ModelPricingTier.PAID_BYOK_ONLY,
            isAllowedInVeltrixFreeTier = false,
            supportsStreaming = true,
            supportsVision = true,
            supportsAudioTranscription = false,
            supportsStructuredJson = true,
            contextWindowLabel = "1M tokens",
            summary = "Gemini 2.5 Flash routed via your OpenRouter account (BYOK)."
        ),
        AiModelSpec(
            id = "openai/gpt-4o-mini",
            displayName = "GPT-4o mini (OpenRouter)",
            provider = AiProvider.OPENROUTER,
            pricingTier = ModelPricingTier.PAID_BYOK_ONLY,
            isAllowedInVeltrixFreeTier = false,
            supportsStreaming = true,
            supportsVision = true,
            supportsAudioTranscription = false,
            supportsStructuredJson = true,
            contextWindowLabel = "128K tokens",
            summary = "OpenAI GPT-4o mini routed via your OpenRouter account (BYOK)."
        ),
        AiModelSpec(
            id = "anthropic/claude-3.5-sonnet",
            displayName = "Claude 3.5 Sonnet (OpenRouter)",
            provider = AiProvider.OPENROUTER,
            pricingTier = ModelPricingTier.PAID_BYOK_ONLY,
            isAllowedInVeltrixFreeTier = false,
            supportsStreaming = true,
            supportsVision = true,
            supportsAudioTranscription = false,
            supportsStructuredJson = true,
            contextWindowLabel = "200K tokens",
            summary = "Anthropic Claude 3.5 Sonnet routed via your OpenRouter account (BYOK)."
        )
    )

    val freeTierModels: List<AiModelSpec> =
        allModels.filter { it.isAllowedInVeltrixFreeTier }

    fun modelsForProvider(provider: AiProvider): List<AiModelSpec> =
        allModels.filter { it.provider == provider }

    fun availableModelsFor(mode: AiAccessMode, provider: AiProvider): List<AiModelSpec> =
        when (mode) {
            AiAccessMode.FREE_TIER -> freeTierModels
            AiAccessMode.BYOK -> modelsForProvider(provider)
        }

    fun findById(modelId: String?): AiModelSpec? =
        allModels.firstOrNull { it.id.equals(modelId?.trim(), ignoreCase = true) }

    fun defaultModelFor(mode: AiAccessMode, provider: AiProvider): AiModelSpec =
        when (mode) {
            AiAccessMode.FREE_TIER ->
                freeTierModels.first()
            AiAccessMode.BYOK ->
                modelsForProvider(provider).firstOrNull() ?: allModels.first()
        }

    fun isFreeTierModelAllowed(modelId: String): Boolean =
        freeTierModels.any { it.id.equals(modelId.trim(), ignoreCase = true) }
}

/**
 * Non-secret user AI configuration persisted in Supabase `public.user_app_data` and cached locally
 * per user UID so preferences survive sign-out and sign-in across sessions.
 *
 * NEVER contains API keys — BYOK keys live strictly in Android Keystore-encrypted local storage.
 */
data class UserAiPreferences(
    val accessMode: AiAccessMode = AiAccessMode.FREE_TIER,
    val selectedProvider: AiProvider = AiProvider.GEMINI,
    val selectedModelId: String = AiModelCatalog.DEFAULT_FREE_MODEL_ID,
    val hasCompletedAiAccessChoice: Boolean = false,
    val freeTierNoticeAcknowledged: Boolean = false,
    val byokNoticeAcknowledged: Boolean = false
) {
    val resolvedProvider: AiProvider
        get() = if (accessMode == AiAccessMode.FREE_TIER) AiProvider.GEMINI else selectedProvider

    val resolvedModel: AiModelSpec
        get() {
            val found = AiModelCatalog.findById(selectedModelId)
            return when (accessMode) {
                AiAccessMode.FREE_TIER ->
                    if (found != null && found.isAllowedInVeltrixFreeTier) {
                        found
                    } else {
                        AiModelCatalog.defaultModelFor(AiAccessMode.FREE_TIER, AiProvider.GEMINI)
                    }

                AiAccessMode.BYOK ->
                    if (found != null && found.provider == selectedProvider) {
                        found
                    } else {
                        AiModelCatalog.defaultModelFor(AiAccessMode.BYOK, selectedProvider)
                    }
            }
        }
}

/**
 * Server-authoritative Free Tier quota, rate-limit, and emergency kill-switch snapshot.
 */
data class FreeTierQuotaSnapshot(
    val freeTierEnabled: Boolean = true,
    val killSwitchMessage: String? = null,
    val dailyUsed: Int = 0,
    val dailyLimit: Int = 30,
    val monthlyUsed: Int = 0,
    val monthlyLimit: Int = 300,
    val rateLimitWindowSeconds: Int = 60,
    val rateLimitMaxRequests: Int = 8,
    val availableFreeModels: List<String> = listOf(
        AiModelCatalog.DEFAULT_FREE_MODEL_ID,
        AiModelCatalog.DEFAULT_FREE_MEMORY_MODEL_ID
    ),
    val providerConfigured: Boolean = true,
    val fetchedAtMillis: Long = 0L
) {
    val dailyRemaining: Int
        get() = (dailyLimit - dailyUsed).coerceAtLeast(0)

    val monthlyRemaining: Int
        get() = (monthlyLimit - monthlyUsed).coerceAtLeast(0)

    val isDailyExhausted: Boolean
        get() = dailyLimit > 0 && dailyUsed >= dailyLimit

    val isMonthlyExhausted: Boolean
        get() = monthlyLimit > 0 && monthlyUsed >= monthlyLimit

    val isQuotaExhausted: Boolean
        get() = isDailyExhausted || isMonthlyExhausted

    val dailyProgressFraction: Float
        get() = if (dailyLimit <= 0) 0f else (dailyUsed.toFloat() / dailyLimit.toFloat()).coerceIn(0f, 1f)

    val monthlyProgressFraction: Float
        get() = if (monthlyLimit <= 0) 0f else (monthlyUsed.toFloat() / monthlyLimit.toFloat()).coerceIn(0f, 1f)
}

sealed interface KeyValidationResult {
    data class Valid(
        val provider: AiProvider,
        val detailMessage: String
    ) : KeyValidationResult

    data class Invalid(
        val provider: AiProvider,
        val reason: String,
        val isRevokedOrExpired: Boolean = false
    ) : KeyValidationResult

    data class NetworkOrOutage(
        val provider: AiProvider,
        val reason: String
    ) : KeyValidationResult
}

/**
 * Typed domain exception hierarchy so the UI can render exact zero-budget quota screens,
 * kill-switch notices, paid-model blocks, and BYOK key prompts cleanly.
 */
sealed class AiProviderException(
    message: String,
    cause: Throwable? = null
) : IllegalStateException(message, cause) {

    class QuotaExhaustedException(
        val scope: String,
        val dailyUsed: Int,
        val dailyLimit: Int,
        val monthlyUsed: Int,
        val monthlyLimit: Int,
        message: String
    ) : AiProviderException(message)

    class RateLimitedException(
        val retryAfterSeconds: Int,
        message: String
    ) : AiProviderException(message)

    class FreeTierDisabledException(
        message: String
    ) : AiProviderException(message)

    class PaidModelBlockedException(
        val modelId: String,
        message: String
    ) : AiProviderException(message)

    class MissingApiKeyException(
        val provider: AiProvider,
        message: String
    ) : AiProviderException(message)

    class InvalidApiKeyException(
        val provider: AiProvider,
        val isRevokedOrExpired: Boolean = false,
        message: String
    ) : AiProviderException(message)

    class UnsupportedFeatureException(
        val provider: AiProvider,
        val modelId: String,
        val featureName: String,
        message: String
    ) : AiProviderException(message)

    class ProviderOutageException(
        val provider: AiProvider,
        val httpStatus: Int,
        message: String,
        cause: Throwable? = null
    ) : AiProviderException(message, cause)

    companion object {
        fun formatRemainingHint(dailyUsed: Int, dailyLimit: Int, monthlyUsed: Int, monthlyLimit: Int): String =
            String.format(
                Locale.US,
                "Daily: %d/%d • Monthly: %d/%d",
                dailyUsed,
                dailyLimit,
                monthlyUsed,
                monthlyLimit
            )
    }
}
