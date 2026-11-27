package com.example.core.device

import android.Manifest
import android.app.ActivityManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import android.view.accessibility.AccessibilityManager
import androidx.core.content.ContextCompat
import com.example.BuildConfig
import com.example.domain.model.ArchitectureModuleStatus
import com.example.domain.model.DeviceCapabilitySnapshot
import com.example.domain.model.OemVendorProfile
import java.util.Locale

/**
 * Phase 1 Universal Device Intelligence & Compatibility Inspector.
 *
 * Inspects strictly permitted hardware, display, memory, OEM vendor profile, and runtime
 * permission states using official Android APIs.
 * Never accesses IMEI, hardware serials, installed app inventories, contacts, or personal files.
 */
class DeviceCompatibilityInspector(private val context: Context) {

    fun inspectDevice(): DeviceCapabilitySnapshot {
        val resources = context.resources
        val displayMetrics = resources.displayMetrics
        val config = resources.configuration

        val activityManager = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        val memoryInfo = ActivityManager.MemoryInfo()
        activityManager?.getMemoryInfo(memoryInfo)

        val totalRamMb = if (memoryInfo.totalMem > 0) memoryInfo.totalMem / (1024 * 1024) else 0L
        val availRamMb = if (memoryInfo.availMem > 0) memoryInfo.availMem / (1024 * 1024) else 0L

        val pm = context.packageManager
        val hasMicHardware = pm.hasSystemFeature(PackageManager.FEATURE_MICROPHONE)
        val hasLowLatencyAudio = pm.hasSystemFeature(PackageManager.FEATURE_AUDIO_LOW_LATENCY)

        val micGranted = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED

        val overlayGranted = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            Settings.canDrawOverlays(context)
        } else {
            true
        }

        val accessibilityManager =
            context.getSystemService(Context.ACCESSIBILITY_SERVICE) as? AccessibilityManager
        val accessibilitySupported = accessibilityManager != null

        val manufacturerRaw = Build.MANUFACTURER ?: "Unknown"
        val brandRaw = Build.BRAND ?: "Unknown"
        val oemProfile = resolveOemProfile(manufacturerRaw, brandRaw)

        return DeviceCapabilitySnapshot(
            manufacturer = manufacturerRaw.replaceFirstChar {
                if (it.isLowerCase()) it.titlecase(Locale.ROOT) else it.toString()
            },
            brand = brandRaw.replaceFirstChar {
                if (it.isLowerCase()) it.titlecase(Locale.ROOT) else it.toString()
            },
            model = Build.MODEL ?: "Android Device",
            deviceCodename = Build.DEVICE ?: "generic",
            androidRelease = Build.VERSION.RELEASE ?: "Unknown",
            sdkInt = Build.VERSION.SDK_INT,
            screenWidthPx = displayMetrics.widthPixels,
            screenHeightPx = displayMetrics.heightPixels,
            densityDpi = displayMetrics.densityDpi,
            densityScale = displayMetrics.density,
            smallestScreenWidthDp = config.smallestScreenWidthDp,
            totalRamMb = totalRamMb,
            availableRamMb = availRamMb,
            lowMemoryState = memoryInfo.lowMemory,
            hasMicrophoneHardware = hasMicHardware,
            microphonePermissionGranted = micGranted,
            overlayPermissionGranted = overlayGranted,
            mediaProjectionSupported = Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP,
            accessibilitySupported = accessibilitySupported,
            lowLatencyAudioSupported = hasLowLatencyAudio,
            oemProfile = oemProfile,
            appVersionName = BuildConfig.VERSION_NAME
        )
    }

    private fun resolveOemProfile(manufacturer: String, brand: String): OemVendorProfile {
        val combined = "${manufacturer.lowercase(Locale.ROOT)} ${brand.lowercase(Locale.ROOT)}"
        return when {
            "samsung" in combined -> OemVendorProfile.SAMSUNG
            "xiaomi" in combined || "redmi" in combined || "poco" in combined ->
                OemVendorProfile.XIAOMI_REDMI_POCO
            "oneplus" in combined || "oppo" in combined || "realme" in combined ->
                OemVendorProfile.ONEPLUS_OPPO_REALME
            "vivo" in combined || "iqoo" in combined -> OemVendorProfile.VIVO
            "motorola" in combined || "moto" in combined -> OemVendorProfile.MOTOROLA
            "google" in combined || "pixel" in combined -> OemVendorProfile.GOOGLE_PIXEL
            else -> OemVendorProfile.GENERIC_ANDROID
        }
    }

    fun getPhaseArchitectureRegistry(): List<ArchitectureModuleStatus> = listOf(
        ArchitectureModuleStatus(
            phaseNumber = 1,
            phaseTitle = "Stage 1 — Google Authentication & App Check",
            moduleName = "Credential Manager, Firebase Auth & App Check Guard",
            packageBoundary = "com.example.data.auth / com.example.core.firebase / com.example.ui.auth",
            statusLabel = "ACTIVE • VERIFIED",
            isActiveInPhase1 = true,
            technicalSummary = "Google Sign-In via Android Credential Manager (GetSignInWithGoogleOption), silent startup sign-in, Firebase UID identity, account switching, sign-out, re-authenticated deletion, and Firebase App Check."
        ),
        ArchitectureModuleStatus(
            phaseNumber = 1,
            phaseTitle = "Phase 1 — Foundation",
            moduleName = "Core Design System, Navigation & State Engine",
            packageBoundary = "com.example.ui / com.example.data.preferences",
            statusLabel = "ACTIVE • VERIFIED",
            isActiveInPhase1 = true,
            technicalSummary = "Material 3 dark/light adaptive theme, geometric V monogram & 5-state harmonic Voice Orb, DataStore preferences, and auth-gated Compose navigation."
        ),
        ArchitectureModuleStatus(
            phaseNumber = 1,
            phaseTitle = "Phase 1 & 3 — Device Intelligence Baseline",
            moduleName = "Universal OEM & Hardware Compatibility Inspector",
            packageBoundary = "com.example.core.device",
            statusLabel = "ACTIVE • LIVE TELEMETRY",
            isActiveInPhase1 = true,
            technicalSummary = "Zero-PII inspection of OEM vendor profiles (Samsung, Xiaomi/Redmi/POCO, OnePlus/OPPO/Realme, Vivo, Motorola, Pixel), RAM, display density, and runtime permissions."
        ),
        ArchitectureModuleStatus(
            phaseNumber = 2,
            phaseTitle = "Stage 2 — Firestore User Profiles & Security Rules",
            moduleName = "UserRepository, UserProfileViewModel & Hardened Rules",
            packageBoundary = "com.example.data.user / com.example.ui.profile / firestore.rules",
            statusLabel = "ACTIVE • VERIFIED",
            isActiveInPhase1 = true,
            technicalSummary = "Named-database Cloud Firestore profiles at /users/{uid}, default-deny zero-trust rules, real-time preference sync, structured error logging, and pre-deletion cleanup."
        ),
        ArchitectureModuleStatus(
            phaseNumber = 3,
            phaseTitle = "Stage 3 — Automatic AI Memory Initialisation",
            moduleName = "MemoryRepository, MemoryManager & Safety Filter",
            packageBoundary = "com.example.data.memory / com.example.core.memory / com.example.ui.memory",
            statusLabel = "ACTIVE • VERIFIED",
            isActiveInPhase1 = true,
            technicalSummary = "Automatic memory activation on Google Sign-In, returning-user preservation without duplicates, credential/PII safety filter, and cross-device Firestore sync at /users/{uid}/memories."
        ),
        ArchitectureModuleStatus(
            phaseNumber = 4,
            phaseTitle = "Stage 4 — Gemini & Live Memory Context",
            moduleName = "Firebase AI Logic + Memory Context Injection",
            packageBoundary = "com.example.core.ai / com.example.core.voice / com.example.ui.assistant",
            statusLabel = "ACTIVE • VERIFIED",
            isActiveInPhase1 = true,
            technicalSummary = "Concise memory retrieval before conversations, streaming Gemini 3.8 Flash responses, live voice with barge-in interruption, Firestore-confirmed memory writes, and resilient fallback."
        ),
        ArchitectureModuleStatus(
            phaseNumber = 5,
            phaseTitle = "Stage 5 — Conversation History & Cross-Device Sync",
            moduleName = "ConversationRepository & History Retention Engine",
            packageBoundary = "com.example.data.conversations / com.example.ui.conversations",
            statusLabel = "ACTIVE • VERIFIED",
            isActiveInPhase1 = true,
            technicalSummary = "UID-isolated Cloud Firestore conversation history at /users/{uid}/conversations, strictly separated from AI memory, with cross-device sync, search, individual deletion, and retention policies."
        ),
        ArchitectureModuleStatus(
            phaseNumber = 6,
            phaseTitle = "Stage 6 — Full Memory Management UI & Controls",
            moduleName = "Inspect, Edit, Pin, Delete & Clear-All Memory Studio",
            packageBoundary = "com.example.ui.screens / com.example.ui.memory",
            statusLabel = "ACTIVE • VERIFIED",
            isActiveInPhase1 = true,
            technicalSummary = "Dedicated Memory Management screen with Memory On/Off control, search & category filters, add/edit/pin/delete individual memories, clear-all confirmation, and transparent explanation of how memory works."
        ),
        ArchitectureModuleStatus(
            phaseNumber = 7,
            phaseTitle = "Stage 7 — End-to-End Verification & Production Readiness",
            moduleName = "Full Regression Audit, Rules & Release Verification",
            packageBoundary = "app/src/test / firestore.rules / app/build.gradle.kts",
            statusLabel = "STAGED FOR STAGE 7",
            isActiveInPhase1 = false,
            technicalSummary = "Comprehensive cross-stage verification covering authentication, Cloud Firestore rules, automatic memory, Gemini Live voice, history retention, and production readiness checks."
        )
    )
}
