package com.veltrix.sentinel.core

import com.veltrix.sentinel.core.models.CategoryAssessmentStatus
import com.veltrix.sentinel.core.models.ScanStatus
import com.veltrix.sentinel.core.models.SecurityAssessmentResult
import com.veltrix.sentinel.core.models.SecurityCategory
import com.veltrix.sentinel.core.repository.InMemorySecurityAssessmentRepository
import com.veltrix.sentinel.core.scanner.DemoSecurityAssessmentScanner
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DemoSecurityAssessmentScannerTest {

    @Test
    fun demoAssessment_emitsProgressStagesAndClearlyLabelledSimulatedReport() = runTest {
        val scanner = DemoSecurityAssessmentScanner(
            stepDelayMillis = 0L,
            clockMillis = { 1_732_000_000_000L }
        )

        assertTrue(scanner.isDemoScanner)
        val emissions = scanner.runSecurityAssessment(scanId = "demo-unit-01").toList()

        val progressEmissions = emissions.filterIsInstance<SecurityAssessmentResult.InProgress>()
        assertTrue(progressEmissions.size >= 5)
        assertEquals(ScanStatus.PREPARING, progressEmissions.first().status)
        assertTrue(progressEmissions.any { it.status == ScanStatus.SCANNING })
        assertTrue(progressEmissions.all { it.isDemoAssessment })

        val success = emissions.last() as SecurityAssessmentResult.Success
        val report = success.report

        assertEquals("demo-unit-01", report.scanId)
        assertEquals(1_732_000_000_000L, report.assessedAtEpochMillis)
        assertTrue(report.isDemoAssessment)
        assertTrue(report.assessmentDisclaimer.contains("DEMO", ignoreCase = true))
        assertTrue(report.assessmentDisclaimer.contains("SIMULATED", ignoreCase = true))
        assertTrue(report.findings.isNotEmpty())
        assertTrue(report.findings.all { it.isSimulated })

        // Web Protection (15 pts) is intentionally NOT_YET_IMPLEMENTED in Stage 1 -> max assessed is 85
        assertEquals(85, report.maxPossibleAssessedScore)
        assertNotNull(report.overallScore)
        assertTrue(report.overallScore!! in 0..85)
        assertEquals(1, report.unavailableCategories.size)
        assertEquals(SecurityCategory.WEB_PROTECTION, report.unavailableCategories.first().category)
        assertEquals(
            CategoryAssessmentStatus.NOT_YET_IMPLEMENTED,
            report.unavailableCategories.first().status
        )
    }

    @Test
    fun inMemoryRepository_savesQueriesAndClearsReports() = runTest {
        val scanner = DemoSecurityAssessmentScanner(stepDelayMillis = 0L)
        val repo = InMemorySecurityAssessmentRepository()

        val report = (scanner.runSecurityAssessment("scan-repo-1").toList().last() as SecurityAssessmentResult.Success).report
        repo.saveReport(report)

        assertEquals(report, repo.latestReport.value)
        assertEquals(1, repo.reportHistory.value.size)
        assertEquals(report, repo.getReportById("scan-repo-1"))

        repo.clearReports()
        assertEquals(null, repo.latestReport.value)
        assertTrue(repo.reportHistory.value.isEmpty())
    }
}
