package com.veltrix.sentinel.core.models

/**
 * Evidence-backed security finding produced by a Sentinel AI category scanner.
 *
 * Every finding must explain concrete detection evidence and user-actionable
 * remediation steps. Simulated findings from the Stage 1 demo scanner are
 * explicitly tagged with [isSimulated] = true.
 */
data class SecurityFinding(
    val id: String,
    val title: String,
    val category: SecurityCategory,
    val severity: ThreatSeverity,
    val summary: String,
    val detectionEvidence: List<String>,
    val recommendations: List<String>,
    val affectedTarget: String? = null,
    val isSimulated: Boolean = false
) {
    init {
        require(id.isNotBlank()) { "SecurityFinding.id must not be blank." }
        require(title.isNotBlank()) { "SecurityFinding.title must not be blank." }
        require(summary.isNotBlank()) { "SecurityFinding.summary must not be blank." }
        require(detectionEvidence.isNotEmpty()) {
            "SecurityFinding must include at least one piece of detection evidence."
        }
        require(recommendations.isNotEmpty()) {
            "SecurityFinding must include at least one actionable recommendation."
        }
    }
}
