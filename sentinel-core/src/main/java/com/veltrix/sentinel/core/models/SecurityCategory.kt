package com.veltrix.sentinel.core.models

/**
 * Core Sentinel AI assessment pillars and their official Stage 1 weights.
 *
 * Weights sum strictly to 100:
 * - Application Security: 25
 * - Android System Security: 20
 * - Malware Indicators: 25
 * - Permission Risks: 15
 * - Web Protection: 15
 */
enum class SecurityCategory(
    val displayName: String,
    val shortName: String,
    val maxWeight: Int,
    val description: String
) {
    APPLICATION_SECURITY(
        displayName = "Application Security",
        shortName = "Apps",
        maxWeight = 25,
        description = "Evaluates installed application sources, signing hygiene, debuggable flags, and sideloading exposure."
    ),
    ANDROID_SYSTEM_SECURITY(
        displayName = "Android System Security",
        shortName = "System",
        maxWeight = 20,
        description = "Assesses OS security patch level, screen lock protection, encryption readiness, and developer option posture."
    ),
    MALWARE_INDICATORS(
        displayName = "Malware Indicators",
        shortName = "Malware",
        maxWeight = 25,
        description = "Inspects known threat signatures, suspicious package behaviors, and accessible APK indicators."
    ),
    PERMISSION_RISKS(
        displayName = "Permission Risks",
        shortName = "Permissions",
        maxWeight = 15,
        description = "Audits high-risk permission combinations such as overlay, accessibility, SMS, and background location."
    ),
    WEB_PROTECTION(
        displayName = "Web Protection",
        shortName = "Web",
        maxWeight = 15,
        description = "Checks phishing link awareness, unsafe network exposure, and browser/DNS protection posture."
    );

    companion object {
        const val TOTAL_POSSIBLE_WEIGHT: Int = 100

        init {
            val weightSum = entries.sumOf { it.maxWeight }
            require(weightSum == TOTAL_POSSIBLE_WEIGHT) {
                "SecurityCategory weights must total $TOTAL_POSSIBLE_WEIGHT, but totaled $weightSum"
            }
        }
    }
}
