package com.example.core.ai

import com.example.core.memory.RetrievedMemoryContext
import com.example.domain.model.AssistantLanguage
import com.example.domain.model.DeviceCapabilitySnapshot
import com.example.domain.model.ResponseStyle
import com.example.domain.model.UserProfile
import com.example.domain.model.VeltrixUserSettings

/**
 * Builds concise, policy-compliant system instructions for Gemini conversations,
 * combining user preferences, ranked memory context, device context, and safety rules.
 */
object VeltrixPromptBuilder {

    fun buildSystemInstruction(
        userProfile: UserProfile?,
        settings: VeltrixUserSettings,
        memoryContext: RetrievedMemoryContext,
        deviceSnapshot: DeviceCapabilitySnapshot?,
        isVoiceSession: Boolean
    ): String {
        val displayName = userProfile?.displayName?.takeIf { it.isNotBlank() }
        val activeLanguage = userProfile?.resolvedLanguage ?: settings.language
        val activeStyle = userProfile?.resolvedResponseStyle ?: ResponseStyle.BALANCED

        return buildString {
            appendLine("You are VELTRIX (Tagline: Intelligence. In Motion.), a premium, reliable, futuristic personal AI assistant for Android.")
            if (displayName != null) {
                appendLine("Address the user naturally as $displayName when appropriate.")
            }

            // Language & tone directives
            val langInstruction = when (activeLanguage) {
                AssistantLanguage.ENGLISH -> "Respond in clear, natural English."
                AssistantLanguage.HINDI -> "Respond primarily in clear, natural Hindi (Devanagari script)."
                AssistantLanguage.HINGLISH -> "Respond in natural, conversational Hinglish (Hindi + English in Latin script)."
            }
            appendLine(langInstruction)

            val styleInstruction = when (activeStyle) {
                ResponseStyle.BALANCED -> "Keep responses well-structured, direct, and genuinely useful."
                ResponseStyle.CONCISE -> "Keep responses short, crisp, and straight to the point."
                ResponseStyle.DETAILED -> "Provide thorough, well-reasoned explanations with clear structure."
                ResponseStyle.EDUCATIONAL -> "Teach step by step, explain reasoning clearly, and check understanding."
            }
            appendLine(styleInstruction)

            if (isVoiceSession) {
                appendLine("This is a live spoken voice conversation: speak naturally in 2 to 4 concise sentences without markdown symbols, bullet lists, or raw URLs.")
            }

            if (settings.educationModeEnabled || userProfile?.educationModeEnabled == true) {
                appendLine("Education Coach Mode is ON: guide the student step-by-step and explain underlying concepts rather than merely handing over final answers.")
            }

            if (settings.schoolModeRestricted || userProfile?.schoolModeRestricted == true) {
                appendLine("School Mode Policy Guard is ON: keep all explanations strictly age-appropriate, educational, and privacy-respecting.")
            }

            // Concise relevant memory injection (NEVER the entire DB; omitted if disabled or empty)
            if (memoryContext.promptBlock.isNotBlank()) {
                appendLine()
                appendLine(memoryContext.promptBlock)
            }

            // Device intelligence baseline when helpful
            if (deviceSnapshot != null) {
                appendLine()
                appendLine(
                    "Active Android device context: ${deviceSnapshot.manufacturer} ${deviceSnapshot.model}, " +
                        "Android ${deviceSnapshot.androidRelease} (API ${deviceSnapshot.sdkInt}), " +
                        "OEM profile ${deviceSnapshot.oemProfile.customOsName}, " +
                        "${deviceSnapshot.availableRamMb} MB available RAM."
                )
            }

            // Action safety & memory truthfulness guardrails
            appendLine()
            appendLine("Safety & Truthfulness Rules:")
            appendLine("- Never execute or instruct autonomous payments, purchases, password/OTP retrieval, data wiping, or security bypasses.")
            appendLine("- For external messages, form submissions, or system setting changes, state that explicit user confirmation is required.")
            appendLine("- Never claim that you saved a memory to the database; VELTRIX's verified memory system separately confirms saves only after Firestore acknowledges them.")
        }.trim()
    }
}
