package com.veltrix.sentinel.core.models

/**
 * Severity classification for Sentinel AI security findings.
 *
 * Each severity defines a deterministic base point deduction used by the
 * [com.veltrix.sentinel.core.scoring.WeightedSecurityScoringEngine] and an explicit
 * priority rank so critical findings always surface first.
 */
enum class ThreatSeverity(
    val displayLabel: String,
    val priorityOrder: Int,
    val basePointDeduction: Int
) {
    CRITICAL(
        displayLabel = "Critical",
        priorityOrder = 4,
        basePointDeduction = 14
    ),
    HIGH(
        displayLabel = "High",
        priorityOrder = 3,
        basePointDeduction = 8
    ),
    MEDIUM(
        displayLabel = "Medium",
        priorityOrder = 2,
        basePointDeduction = 4
    ),
    LOW(
        displayLabel = "Low",
        priorityOrder = 1,
        basePointDeduction = 2
    ),
    INFO(
        displayLabel = "Info",
        priorityOrder = 0,
        basePointDeduction = 0
    );

    companion object {
        fun highestOf(severities: Collection<ThreatSeverity>): ThreatSeverity? =
            severities.maxByOrNull { it.priorityOrder }
    }
}
