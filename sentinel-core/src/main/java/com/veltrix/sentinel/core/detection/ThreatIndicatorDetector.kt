package com.veltrix.sentinel.core.detection

import com.veltrix.sentinel.core.models.ThreatSeverity

/**
 * Evidence item produced by a Stage 2+ local indicator detector (e.g., hash match,
 * suspicious manifest combination, or phishing domain heuristic).
 */
data class IndicatorMatch(
    val indicatorId: String,
    val ruleName: String,
    val severity: ThreatSeverity,
    val evidenceSummary: String,
    val targetReference: String
)

/**
 * Foundation detector interface for Sentinel AI.
 *
 * Stage 1 defines only the clean contract; real local signature, APK, and phishing
 * detectors will implement this boundary in subsequent stages.
 */
interface ThreatIndicatorDetector<in Target> {
    val detectorId: String
    val displayName: String

    suspend fun inspect(target: Target): List<IndicatorMatch>
}
