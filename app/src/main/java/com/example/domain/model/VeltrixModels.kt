package com.example.domain.model

enum class OrbState(
    val displayTitle: String,
    val statusSubtitle: String,
    val badgeCode: String
) {
    IDLE(
        displayTitle = "Idle",
        statusSubtitle = "Neural Engine Standby • Tap to Begin",
        badgeCode = "STATE:IDLE"
    ),
    LISTENING(
        displayTitle = "Listening",
        statusSubtitle = "Low-Latency Audio Capture Active",
        badgeCode = "STATE:LISTEN"
    ),
    THINKING(
        displayTitle = "Thinking",
        statusSubtitle = "Synthesizing Context & Device State",
        badgeCode = "STATE:REASON"
    ),
    SPEAKING(
        displayTitle = "Speaking",
        statusSubtitle = "Natural Speech Output • Interruptible",
        badgeCode = "STATE:SPEAK"
    ),
    ERROR(
        displayTitle = "Diagnostic Alert",
        statusSubtitle = "Permission or Session Attention Required",
        badgeCode = "STATE:ALERT"
    )
}

enum class AssistantLanguage(
    val label: String,
    val nativeSample: String,
    val code: String
) {
    ENGLISH("English", "How can I assist with your device today?", "en-IN"),
    HINDI("Hindi (हिन्दी)", "आज मैं आपके डिवाइस के साथ क्या सहायता कर सकता हूँ?", "hi-IN"),
    HINGLISH("Hinglish", "Aaj main aapke Android device mein kya help kar sakta hoon?", "hi-Latn-IN")
}

enum class ThemePreference(val label: String) {
    DARK("Midnight Navy (Dark)"),
    LIGHT("Ice White (Light)"),
    SYSTEM("Follow Android System")
}

enum class ActionSafetyLevel(
    val title: String,
    val description: String
) {
    LOW_RISK(
        title = "Low Risk (Authorized)",
        description = "Opening supported apps, scrolling, navigating, or reading user-shared screen text."
    ),
    REQUIRES_CONFIRMATION(
        title = "Explicit Confirmation Required",
        description = "Sending messages, posting content, submitting forms, sharing info, or modifying settings."
    ),
    NEVER_AUTONOMOUS(
        title = "Strictly Prohibited (Blocked)",
        description = "Payments, purchases, deleting critical data, accessing passwords/tokens, or bypassing security."
    )
}

enum class OemVendorProfile(
    val displayName: String,
    val customOsName: String,
    val backgroundGuidance: String,
    val accessibilityGuidance: String
) {
    SAMSUNG(
        displayName = "Samsung",
        customOsName = "One UI",
        backgroundGuidance = "Set VELTRIX battery usage to 'Unrestricted' in App Info > Battery for continuous voice sessions.",
        accessibilityGuidance = "Enable under Settings > Accessibility > Installed Apps > VELTRIX."
    ),
    XIAOMI_REDMI_POCO(
        displayName = "Xiaomi / Redmi / POCO",
        customOsName = "HyperOS / MIUI",
        backgroundGuidance = "Enable 'Autostart' and set Battery Saver to 'No restrictions' to prevent voice session interruption.",
        accessibilityGuidance = "Enable under Additional Settings > Accessibility > Downloaded Apps (requires 10s security prompt on MIUI/HyperOS)."
    ),
    ONEPLUS_OPPO_REALME(
        displayName = "OnePlus / OPPO / Realme",
        customOsName = "OxygenOS / ColorOS / Realme UI",
        backgroundGuidance = "Allow Background Activity in App Management > Battery Usage.",
        accessibilityGuidance = "Enable under Additional Settings > Accessibility > Downloaded Services."
    ),
    VIVO(
        displayName = "Vivo / iQOO",
        customOsName = "Funtouch OS / OriginOS",
        backgroundGuidance = "Enable 'High Background Power Consumption' in Battery settings for uninterrupted floating overlay.",
        accessibilityGuidance = "Enable under Shortcuts & Accessibility > Accessibility."
    ),
    MOTOROLA(
        displayName = "Motorola",
        customOsName = "MyUX / Hello UI (Near-Stock)",
        backgroundGuidance = "Standard Android Background Usage limits apply; disable Adaptive Battery restriction if needed.",
        accessibilityGuidance = "Standard Android Accessibility Services menu."
    ),
    GOOGLE_PIXEL(
        displayName = "Google Pixel",
        customOsName = "Pixel UI (Stock Android)",
        backgroundGuidance = "Full native Android foreground service & low-latency audio pipeline support.",
        accessibilityGuidance = "Enable directly in Settings > Accessibility > VELTRIX Action Engine."
    ),
    GENERIC_ANDROID(
        displayName = "Standard Android OEM",
        customOsName = "AOSP / OEM Android",
        backgroundGuidance = "Ensure battery optimization is relaxed during active live voice or screen-sharing sessions.",
        accessibilityGuidance = "Enable via System Settings > Accessibility."
    )
}

data class DeviceCapabilitySnapshot(
    val manufacturer: String,
    val brand: String,
    val model: String,
    val deviceCodename: String,
    val androidRelease: String,
    val sdkInt: Int,
    val screenWidthPx: Int,
    val screenHeightPx: Int,
    val densityDpi: Int,
    val densityScale: Float,
    val smallestScreenWidthDp: Int,
    val totalRamMb: Long,
    val availableRamMb: Long,
    val lowMemoryState: Boolean,
    val hasMicrophoneHardware: Boolean,
    val microphonePermissionGranted: Boolean,
    val overlayPermissionGranted: Boolean,
    val mediaProjectionSupported: Boolean,
    val accessibilitySupported: Boolean,
    val lowLatencyAudioSupported: Boolean,
    val oemProfile: OemVendorProfile,
    val appVersionName: String
)

data class ArchitectureModuleStatus(
    val phaseNumber: Int,
    val phaseTitle: String,
    val moduleName: String,
    val packageBoundary: String,
    val statusLabel: String,
    val isActiveInPhase1: Boolean,
    val technicalSummary: String
)

data class ConversationEntry(
    val id: String,
    val title: String,
    val userPrompt: String,
    val assistantResponse: String,
    val timestampLabel: String,
    val language: AssistantLanguage,
    val safetyClassification: ActionSafetyLevel,
    val modeTag: String
)

data class VeltrixUserSettings(
    val onboardingCompleted: Boolean = false,
    val themePreference: ThemePreference = ThemePreference.DARK,
    val language: AssistantLanguage = AssistantLanguage.ENGLISH,
    val continuousListeningEnabled: Boolean = true,
    val voiceInterruptionEnabled: Boolean = true,
    val speechRateMultiplier: Float = 1.0f,
    val requireConfirmationForActions: Boolean = true,
    val educationModeEnabled: Boolean = false,
    val schoolModeRestricted: Boolean = false,
    val minimalDiagnosticsOnly: Boolean = true
)
