package com.veltrix.sentinel.core

import com.veltrix.sentinel.core.analysis.SecurityPostureAnalyzer
import com.veltrix.sentinel.core.analysis.SecurityPostureBand
import com.veltrix.sentinel.core.models.CategoryAssessmentStatus
import com.veltrix.sentinel.core.models.CategoryScoreSummary
import com.veltrix.sentinel.core.models.DeviceSecurityReport
import com.veltrix.sentinel.core.models.ScanStatus
import com.veltrix.sentinel.core.models.SecurityCategory
import com.veltrix.sentinel.core.models.SecurityFinding
import com.veltrix.sentinel.core.models.ThreatSeverity
import com.veltrix.sentinel.core.scoring.CategoryAssessmentInput
import com.veltrix.sentinel.core.scoring.WeightedSecurityScoringEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WeightedSecurityScoringEngineTest {

    private val engine = WeightedSecurityScoringEngine()

    @Test
    fun categoryWeightsTotalExactly100WithOfficialStage1Distribution() {
        assertEquals(25, SecurityCategory.APPLICATION_SECURITY.maxWeight)
        assertEquals(20, SecurityCategory.ANDROID_SYSTEM_SECURITY.maxWeight)
        assertEquals(25, SecurityCategory.MALWARE_INDICATORS.maxWeight)
        assertEquals(15, SecurityCategory.PERMISSION_RISKS.maxWeight)
        assertEquals(15, SecurityCategory.WEB_PROTECTION.maxWeight)
        assertEquals(100, SecurityCategory.entries.sumOf { it.maxWeight })
    }

    @Test
    fun allAssessedCategoriesWithoutFindings_returns100WithHonestyDisclaimer() {
        val inputs = SecurityCategory.entries.map { category ->
            CategoryAssessmentInput(
                category = category,
                status = CategoryAssessmentStatus.ASSESSED,
                findings = emptyList()
            )
        }

        val report = engine.calculateReport(
            scanId = "scan-clean-01",
            assessedAtEpochMillis = 1_700_000_000_000L,
            categoryInputs = inputs,
            isDemoAssessment = false
        )

        assertEquals(100, report.overallScore)
        assertEquals(100, report.maxPossibleAssessedScore)
        assertTrue(report.unavailableCategories.isEmpty())
        assertEquals(5, report.assessedCategoryCount)
        assertFalse(report.isDemoAssessment)
        assertTrue(report.assessmentDisclaimer.contains("malware-free", ignoreCase = true))
        assertEquals(SecurityPostureBand.STRONG, SecurityPostureAnalyzer.analyze(report).band)
    }

    @Test
    fun scoreBoundaries_clampsHeavyDeductionsAtZeroNeverNegative() {
        val criticalFindings = List(5) { idx ->
            sampleFinding(
                id = "crit-$idx",
                category = SecurityCategory.PERMISSION_RISKS,
                severity = ThreatSeverity.CRITICAL
            )
        }
        val inputs = listOf(
            CategoryAssessmentInput(
                category = SecurityCategory.PERMISSION_RISKS,
                status = CategoryAssessmentStatus.ASSESSED,
                findings = criticalFindings
            )
        )

        val report = engine.calculateReport(
            scanId = "scan-clamp-01",
            assessedAtEpochMillis = 1_700_000_000_000L,
            categoryInputs = inputs,
            isDemoAssessment = false
        )

        val permSummary = report.categoryScores.first { it.category == SecurityCategory.PERMISSION_RISKS }
        assertEquals(0, permSummary.earnedScore)
        assertEquals(0, report.overallScore)
        assertEquals(15, report.maxPossibleAssessedScore)
        assertEquals(4, report.unavailableCategories.size)
        assertEquals(SecurityPostureBand.CRITICAL_ATTENTION, SecurityPostureAnalyzer.analyze(report).band)
    }

    @Test
    fun missingAndUnavailableCategories_neverReceiveAutomaticPerfectScore() {
        val inputs = listOf(
            CategoryAssessmentInput(
                category = SecurityCategory.APPLICATION_SECURITY,
                status = CategoryAssessmentStatus.ASSESSED,
                findings = emptyList()
            ),
            CategoryAssessmentInput(
                category = SecurityCategory.ANDROID_SYSTEM_SECURITY,
                status = CategoryAssessmentStatus.PERMISSION_REQUIRED,
                statusReason = "Required system signal unavailable without user grant."
            ),
            CategoryAssessmentInput(
                category = SecurityCategory.WEB_PROTECTION,
                status = CategoryAssessmentStatus.NOT_YET_IMPLEMENTED,
                statusReason = "Planned for future stage."
            )
            // MALWARE_INDICATORS and PERMISSION_RISKS intentionally omitted
        )

        val report = engine.calculateReport(
            scanId = "scan-partial-01",
            assessedAtEpochMillis = 1_700_000_000_000L,
            categoryInputs = inputs,
            isDemoAssessment = false
        )

        // Only Application Security (weight 25) was assessed -> score CANNOT exceed 25/100
        assertEquals(25, report.overallScore)
        assertEquals(25, report.maxPossibleAssessedScore)
        assertEquals(1, report.assessedCategoryCount)
        assertEquals(4, report.unavailableCategories.size)

        val unassessedSummaries = report.categoryScores.filter { it.category != SecurityCategory.APPLICATION_SECURITY }
        assertTrue(unassessedSummaries.all { it.earnedScore == null && !it.isAssessed })
    }

    @Test
    fun zeroAssessedCategories_returnsNullOverallScoreNeverInventsScore() {
        val report = engine.calculateReport(
            scanId = "scan-none-01",
            assessedAtEpochMillis = 1_700_000_000_000L,
            categoryInputs = emptyList(),
            isDemoAssessment = false
        )

        assertNull(report.overallScore)
        assertEquals(0, report.maxPossibleAssessedScore)
        assertEquals(5, report.unavailableCategories.size)
        assertEquals(SecurityPostureBand.UNASSESSED, SecurityPostureAnalyzer.analyze(report).band)
    }

    @Test
    fun severityClassificationAndSorting_ordersCriticalThroughInfoAndAppliesDeductions() {
        val findings = listOf(
            sampleFinding("f-info", SecurityCategory.APPLICATION_SECURITY, ThreatSeverity.INFO),
            sampleFinding("f-low", SecurityCategory.APPLICATION_SECURITY, ThreatSeverity.LOW),
            sampleFinding("f-med", SecurityCategory.APPLICATION_SECURITY, ThreatSeverity.MEDIUM),
            sampleFinding("f-high", SecurityCategory.APPLICATION_SECURITY, ThreatSeverity.HIGH),
            sampleFinding("f-crit", SecurityCategory.MALWARE_INDICATORS, ThreatSeverity.CRITICAL)
        )
        val inputs = listOf(
            CategoryAssessmentInput(
                category = SecurityCategory.APPLICATION_SECURITY,
                status = CategoryAssessmentStatus.ASSESSED,
                findings = findings.filter { it.category == SecurityCategory.APPLICATION_SECURITY }
            ),
            CategoryAssessmentInput(
                category = SecurityCategory.MALWARE_INDICATORS,
                status = CategoryAssessmentStatus.ASSESSED,
                findings = findings.filter { it.category == SecurityCategory.MALWARE_INDICATORS }
            )
        )

        val report = engine.calculateReport(
            scanId = "scan-sev-01",
            assessedAtEpochMillis = 1_700_000_000_000L,
            categoryInputs = inputs,
            isDemoAssessment = false
        )

        // Application Security: 25 - (0 + 2 + 4 + 8) = 11
        // Malware Indicators: 25 - 14 = 11
        // Total = 22 out of 50 assessed weight
        assertEquals(22, report.overallScore)
        assertEquals(50, report.maxPossibleAssessedScore)
        assertEquals(
            listOf(
                ThreatSeverity.CRITICAL,
                ThreatSeverity.HIGH,
                ThreatSeverity.MEDIUM,
                ThreatSeverity.LOW,
                ThreatSeverity.INFO
            ),
            report.findings.map { it.severity }
        )
        assertEquals(
            ThreatSeverity.HIGH,
            report.categoryScores.first { it.category == SecurityCategory.APPLICATION_SECURITY }.highestSeverity
        )
    }

    @Test(expected = IllegalArgumentException::class)
    fun findingValidation_rejectsMissingEvidence() {
        SecurityFinding(
            id = "bad-1",
            title = "Invalid Finding",
            category = SecurityCategory.APPLICATION_SECURITY,
            severity = ThreatSeverity.MEDIUM,
            summary = "Missing evidence should fail.",
            detectionEvidence = emptyList(),
            recommendations = listOf("Fix it")
        )
    }

    @Test(expected = IllegalArgumentException::class)
    fun categoryScoreSummaryValidation_rejectsScoreOnUnassessedCategory() {
        CategoryScoreSummary(
            category = SecurityCategory.WEB_PROTECTION,
            earnedScore = 15,
            status = CategoryAssessmentStatus.UNAVAILABLE,
            statusReason = "Not scanned"
        )
    }

    @Test(expected = IllegalArgumentException::class)
    fun reportValidation_rejectsScoreExceedingAssessedMax() {
        DeviceSecurityReport(
            scanId = "invalid-report",
            assessedAtEpochMillis = 1_700_000_000_000L,
            overallScore = 90,
            maxPossibleAssessedScore = 60,
            categoryScores = emptyList(),
            findings = emptyList(),
            unavailableCategories = emptyList(),
            scanStatus = ScanStatus.COMPLETED,
            isDemoAssessment = true,
            assessmentDisclaimer = "Demo"
        )
    }

    @Test
    fun reportLookup_findsFindingById() {
        val f = sampleFinding("lookup-1", SecurityCategory.PERMISSION_RISKS, ThreatSeverity.MEDIUM)
        val report = engine.calculateReport(
            scanId = "scan-lookup",
            assessedAtEpochMillis = 1_700_000_000_000L,
            categoryInputs = listOf(
                CategoryAssessmentInput(
                    category = SecurityCategory.PERMISSION_RISKS,
                    status = CategoryAssessmentStatus.ASSESSED,
                    findings = listOf(f)
                )
            ),
            isDemoAssessment = true
        )
        assertNotNull(report.findFindingById("lookup-1"))
        assertNull(report.findFindingById("non-existent"))
    }

    private fun sampleFinding(
        id: String,
        category: SecurityCategory,
        severity: ThreatSeverity
    ) = SecurityFinding(
        id = id,
        title = "Finding $id",
        category = category,
        severity = severity,
        summary = "Summary for $id",
        detectionEvidence = listOf("Observed indicator for $id"),
        recommendations = listOf("Review setting for $id"),
        isSimulated = false
    )
}
