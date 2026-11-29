package com.veltrix.sentinel.core.models

/**
 * Per-category scoring summary inside a [DeviceSecurityReport].
 *
 * When [status] != [CategoryAssessmentStatus.ASSESSED], [earnedScore] MUST be null
 * so unassessed categories are never falsely awarded points.
 */
data class CategoryScoreSummary(
    val category: SecurityCategory,
    val maxWeight: Int = category.maxWeight,
    val earnedScore: Int?,
    val status: CategoryAssessmentStatus,
    val findingCount: Int = 0,
    val highestSeverity: ThreatSeverity? = null,
    val statusReason: String? = null,
    val isSimulated: Boolean = false
) {
    init {
        require(maxWeight == category.maxWeight) {
            "CategoryScoreSummary.maxWeight ($maxWeight) must match ${category.name}.maxWeight (${category.maxWeight})."
        }
        require(findingCount >= 0) { "findingCount cannot be negative." }
        if (status == CategoryAssessmentStatus.ASSESSED) {
            require(earnedScore != null && earnedScore in 0..maxWeight) {
                "Assessed category ${category.name} must have earnedScore in 0..$maxWeight, got $earnedScore."
            }
        } else {
            require(earnedScore == null) {
                "Unassessed category ${category.name} ($status) must have null earnedScore, got $earnedScore."
            }
        }
    }

    val isAssessed: Boolean
        get() = status == CategoryAssessmentStatus.ASSESSED && earnedScore != null
}

/**
 * Explains why a specific category could not be evaluated during an assessment.
 */
data class UnavailableCategoryInfo(
    val category: SecurityCategory,
    val status: CategoryAssessmentStatus,
    val reason: String
) {
    init {
        require(status != CategoryAssessmentStatus.ASSESSED) {
            "UnavailableCategoryInfo cannot have status ASSESSED."
        }
        require(reason.isNotBlank()) { "UnavailableCategoryInfo.reason must not be blank." }
    }
}

/**
 * Complete, evidence-based Sentinel AI security assessment report.
 *
 * Transparency guarantees:
 * - [overallScore] is null when zero categories could be assessed.
 * - [overallScore] never exceeds [maxPossibleAssessedScore] (unassessed categories earn 0).
 * - [isDemoAssessment] explicitly distinguishes Stage 1 simulated demonstrations from real scans.
 * - [assessmentDisclaimer] guarantees we never falsely claim a device is 100% malware-free.
 */
data class DeviceSecurityReport(
    val scanId: String,
    val assessedAtEpochMillis: Long,
    val overallScore: Int?,
    val maxPossibleAssessedScore: Int,
    val totalPossibleScore: Int = SecurityCategory.TOTAL_POSSIBLE_WEIGHT,
    val categoryScores: List<CategoryScoreSummary>,
    val findings: List<SecurityFinding>,
    val unavailableCategories: List<UnavailableCategoryInfo>,
    val scanStatus: ScanStatus,
    val isDemoAssessment: Boolean,
    val assessmentDisclaimer: String,
    val prioritizedRecommendations: List<String> = emptyList()
) {
    init {
        require(scanId.isNotBlank()) { "DeviceSecurityReport.scanId must not be blank." }
        require(assessedAtEpochMillis > 0L) { "assessedAtEpochMillis must be positive." }
        require(totalPossibleScore == SecurityCategory.TOTAL_POSSIBLE_WEIGHT) {
            "totalPossibleScore must equal ${SecurityCategory.TOTAL_POSSIBLE_WEIGHT}."
        }
        require(maxPossibleAssessedScore in 0..totalPossibleScore) {
            "maxPossibleAssessedScore ($maxPossibleAssessedScore) must be within 0..$totalPossibleScore."
        }
        if (overallScore != null) {
            require(overallScore in 0..maxPossibleAssessedScore) {
                "overallScore ($overallScore) must be within 0..$maxPossibleAssessedScore."
            }
        } else {
            require(maxPossibleAssessedScore == 0) {
                "overallScore may only be null when no categories were assessed (maxPossibleAssessedScore == 0)."
            }
        }
        require(assessmentDisclaimer.isNotBlank()) {
            "assessmentDisclaimer must not be blank."
        }
    }

    val assessedCategoryCount: Int
        get() = categoryScores.count { it.isAssessed }

    val hasUnavailableCategories: Boolean
        get() = unavailableCategories.isNotEmpty()

    val sortedFindings: List<SecurityFinding>
        get() = findings.sortedWith(
            compareByDescending<SecurityFinding> { it.severity.priorityOrder }
                .thenBy { it.category.ordinal }
                .thenBy { it.title }
        )

    fun findFindingById(findingId: String): SecurityFinding? =
        findings.firstOrNull { it.id == findingId }
}
