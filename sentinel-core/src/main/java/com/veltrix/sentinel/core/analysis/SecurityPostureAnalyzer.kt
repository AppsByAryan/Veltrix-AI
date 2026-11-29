package com.veltrix.sentinel.core.analysis

import com.veltrix.sentinel.core.models.DeviceSecurityReport
import com.veltrix.sentinel.core.models.ThreatSeverity

/**
 * Qualitative security posture band derived strictly from assessed evidence.
 */
enum class SecurityPostureBand(
    val label: String,
    val summary: String
) {
    UNASSESSED(
        label = "Not Yet Assessed",
        summary = "Run an assessment to evaluate available device security pillars."
    ),
    STRONG(
        label = "Strong Posture",
        summary = "Assessed categories show low observable risk. Continue periodic checks."
    ),
    MODERATE(
        label = "Needs Review",
        summary = "Some security findings or unassessed categories require attention."
    ),
    ELEVATED_RISK(
        label = "Elevated Risk",
        summary = "High-priority findings or limited scan coverage were detected."
    ),
    CRITICAL_ATTENTION(
        label = "Immediate Action Needed",
        summary = "Critical security indicators require prompt user review."
    )
}

data class SecurityPostureSummary(
    val band: SecurityPostureBand,
    val assessedCoveragePercent: Int,
    val actionableFindingCount: Int,
    val criticalOrHighCount: Int,
    val headline: String
)

/**
 * Pure domain analyzer that interprets a [DeviceSecurityReport] into UI-ready
 * posture metadata without fabricating guarantees.
 */
object SecurityPostureAnalyzer {

    const val RECOMMENDED_RUNTIME_MIN_API: Int = 29

    fun analyze(report: DeviceSecurityReport?): SecurityPostureSummary {
        if (report == null || report.overallScore == null || report.maxPossibleAssessedScore == 0) {
            return SecurityPostureSummary(
                band = SecurityPostureBand.UNASSESSED,
                assessedCoveragePercent = 0,
                actionableFindingCount = 0,
                criticalOrHighCount = 0,
                headline = "No security assessment completed yet."
            )
        }

        val score = report.overallScore
        val coverage = ((report.maxPossibleAssessedScore * 100) / report.totalPossibleScore)
            .coerceIn(0, 100)
        val actionable = report.findings.count { it.severity != ThreatSeverity.INFO }
        val criticalCount = report.findings.count { it.severity == ThreatSeverity.CRITICAL }
        val highCount = report.findings.count { it.severity == ThreatSeverity.HIGH }

        val band = when {
            criticalCount > 0 || score < 40 -> SecurityPostureBand.CRITICAL_ATTENTION
            highCount > 0 || score < 65 -> SecurityPostureBand.ELEVATED_RISK
            score < 85 || report.hasUnavailableCategories -> SecurityPostureBand.MODERATE
            else -> SecurityPostureBand.STRONG
        }

        val demoPrefix = if (report.isDemoAssessment) "[Demo] " else ""
        val headline = when {
            report.hasUnavailableCategories ->
                "${demoPrefix}Scored $score/${report.totalPossibleScore} (${report.maxPossibleAssessedScore} pts assessed, ${report.unavailableCategories.size} category unavailable)."
            else ->
                "${demoPrefix}Scored $score/${report.totalPossibleScore} across all assessed categories."
        }

        return SecurityPostureSummary(
            band = band,
            assessedCoveragePercent = coverage,
            actionableFindingCount = actionable,
            criticalOrHighCount = criticalCount + highCount,
            headline = headline
        )
    }
}
