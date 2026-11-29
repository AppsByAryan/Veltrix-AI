package com.veltrix.sentinel.core.scoring

import com.veltrix.sentinel.core.models.CategoryAssessmentStatus
import com.veltrix.sentinel.core.models.CategoryScoreSummary
import com.veltrix.sentinel.core.models.DeviceSecurityReport
import com.veltrix.sentinel.core.models.ScanStatus
import com.veltrix.sentinel.core.models.SecurityCategory
import com.veltrix.sentinel.core.models.SecurityFinding
import com.veltrix.sentinel.core.models.ThreatSeverity
import com.veltrix.sentinel.core.models.UnavailableCategoryInfo

/**
 * Input produced by a single category scanner before aggregation by [SecurityScoringEngine].
 */
data class CategoryAssessmentInput(
    val category: SecurityCategory,
    val status: CategoryAssessmentStatus,
    val findings: List<SecurityFinding> = emptyList(),
    val statusReason: String? = null,
    val isSimulated: Boolean = false
) {
    init {
        findings.forEach { finding ->
            require(finding.category == category) {
                "Finding ${finding.id} belongs to ${finding.category}, expected $category."
            }
        }
        if (status != CategoryAssessmentStatus.ASSESSED) {
            require(!statusReason.isNullOrBlank()) {
                "Unassessed category $category ($status) must explain why it could not be assessed."
            }
        }
    }
}

/**
 * Contract for converting category scanner outputs into an evidence-based [DeviceSecurityReport].
 *
 * Implementations MUST obey three non-negotiable security integrity rules:
 * 1. Never invent scores for unassessed/unavailable categories.
 * 2. Clamp every assessed category score strictly to `0..category.maxWeight`.
 * 3. Never claim a device is guaranteed malware-free simply because no indicator fired.
 */
interface SecurityScoringEngine {
    fun calculateReport(
        scanId: String,
        assessedAtEpochMillis: Long,
        categoryInputs: List<CategoryAssessmentInput>,
        isDemoAssessment: Boolean
    ): DeviceSecurityReport
}

/**
 * Default weighted Sentinel AI scoring engine.
 *
 * Weights (Total = 100):
 * - Application Security: 25
 * - Android System Security: 20
 * - Malware Indicators: 25
 * - Permission Risks: 15
 * - Web Protection: 15
 *
 * Unassessed categories earn 0 points and are tracked in [DeviceSecurityReport.unavailableCategories]
 * so missing coverage can never inflate the score toward 100.
 */
class WeightedSecurityScoringEngine : SecurityScoringEngine {

    override fun calculateReport(
        scanId: String,
        assessedAtEpochMillis: Long,
        categoryInputs: List<CategoryAssessmentInput>,
        isDemoAssessment: Boolean
    ): DeviceSecurityReport {
        val inputByCategory = categoryInputs.associateBy { it.category }

        val categorySummaries = mutableListOf<CategoryScoreSummary>()
        val unavailableCategories = mutableListOf<UnavailableCategoryInfo>()
        val allFindings = mutableListOf<SecurityFinding>()

        var earnedTotal = 0
        var maxAssessedTotal = 0

        for (category in SecurityCategory.entries) {
            val input = inputByCategory[category]
            if (input == null) {
                val defaultReason = "No scanner executed for ${category.displayName} in this session."
                categorySummaries += CategoryScoreSummary(
                    category = category,
                    earnedScore = null,
                    status = CategoryAssessmentStatus.UNAVAILABLE,
                    findingCount = 0,
                    highestSeverity = null,
                    statusReason = defaultReason,
                    isSimulated = isDemoAssessment
                )
                unavailableCategories += UnavailableCategoryInfo(
                    category = category,
                    status = CategoryAssessmentStatus.UNAVAILABLE,
                    reason = defaultReason
                )
                continue
            }

            if (input.status != CategoryAssessmentStatus.ASSESSED) {
                val reason = input.statusReason ?: "${category.displayName} could not be assessed."
                categorySummaries += CategoryScoreSummary(
                    category = category,
                    earnedScore = null,
                    status = input.status,
                    findingCount = 0,
                    highestSeverity = null,
                    statusReason = reason,
                    isSimulated = input.isSimulated || isDemoAssessment
                )
                unavailableCategories += UnavailableCategoryInfo(
                    category = category,
                    status = input.status,
                    reason = reason
                )
                continue
            }

            val totalDeduction = input.findings.sumOf { it.severity.basePointDeduction }
            val earnedCategoryScore = (category.maxWeight - totalDeduction).coerceIn(0, category.maxWeight)

            earnedTotal += earnedCategoryScore
            maxAssessedTotal += category.maxWeight
            allFindings += input.findings

            categorySummaries += CategoryScoreSummary(
                category = category,
                earnedScore = earnedCategoryScore,
                status = CategoryAssessmentStatus.ASSESSED,
                findingCount = input.findings.size,
                highestSeverity = ThreatSeverity.highestOf(input.findings.map { it.severity }),
                statusReason = input.statusReason,
                isSimulated = input.isSimulated || isDemoAssessment
            )
        }

        val overallScore: Int? = if (maxAssessedTotal == 0) {
            null
        } else {
            earnedTotal.coerceIn(0, maxAssessedTotal)
        }

        val sortedFindings = allFindings.sortedWith(
            compareByDescending<SecurityFinding> { it.severity.priorityOrder }
                .thenBy { it.category.ordinal }
                .thenBy { it.title }
        )

        val prioritizedRecommendations = sortedFindings
            .flatMap { it.recommendations }
            .distinct()
            .take(6)

        val disclaimer = buildHonestDisclaimer(
            isDemoAssessment = isDemoAssessment,
            assessedWeight = maxAssessedTotal,
            unavailableCount = unavailableCategories.size
        )

        return DeviceSecurityReport(
            scanId = scanId,
            assessedAtEpochMillis = assessedAtEpochMillis,
            overallScore = overallScore,
            maxPossibleAssessedScore = maxAssessedTotal,
            totalPossibleScore = SecurityCategory.TOTAL_POSSIBLE_WEIGHT,
            categoryScores = categorySummaries,
            findings = sortedFindings,
            unavailableCategories = unavailableCategories,
            scanStatus = ScanStatus.COMPLETED,
            isDemoAssessment = isDemoAssessment,
            assessmentDisclaimer = disclaimer,
            prioritizedRecommendations = prioritizedRecommendations
        )
    }

    private fun buildHonestDisclaimer(
        isDemoAssessment: Boolean,
        assessedWeight: Int,
        unavailableCount: Int
    ): String {
        val baseHonesty = "No automated check can guarantee a device is completely malware-free; " +
            "Sentinel AI reports only observable indicators from assessed categories."
        return when {
            isDemoAssessment ->
                "STAGE 1 DEMO ASSESSMENT (SIMULATED): Scores and findings shown here are simulated " +
                    "demonstration data to validate the Sentinel AI scoring and reporting pipeline — " +
                    "not a live scan of your device. $baseHonesty"
            assessedWeight == 0 ->
                "No security categories could be assessed in this session, so no device score was assigned. $baseHonesty"
            unavailableCount > 0 ->
                "Partial assessment ($assessedWeight/100 weight assessed; $unavailableCount category(ies) unavailable). " +
                    "Unassessed categories do not receive automatic points. $baseHonesty"
            else -> baseHonesty
        }
    }
}
