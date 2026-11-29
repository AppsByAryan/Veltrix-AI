package com.example

import com.example.ui.security.SentinelSecurityViewModel
import com.veltrix.sentinel.core.models.ScanStatus
import com.veltrix.sentinel.core.models.SecurityAssessmentResult
import com.veltrix.sentinel.core.repository.InMemorySecurityAssessmentRepository
import com.veltrix.sentinel.core.scanner.DemoSecurityAssessmentScanner
import com.veltrix.sentinel.core.scanner.DeviceSecurityScanner
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SentinelSecurityViewModelTest {

    private val testDispatcher = StandardTestDispatcher()

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun startSecurityAssessment_runsDemoScanSavesReportAndResolvesFindings() = runTest {
        val scanner = DemoSecurityAssessmentScanner(stepDelayMillis = 0L)
        val repository = InMemorySecurityAssessmentRepository()
        val vm = SentinelSecurityViewModel(
            scanner = scanner,
            repository = repository,
            userUid = "uid_sentinel_test"
        )

        assertEquals(ScanStatus.IDLE, vm.uiState.value.scanStatus)
        assertNull(vm.uiState.value.activeReport)

        vm.startSecurityAssessment()
        advanceUntilIdle()

        val state = vm.uiState.value
        assertEquals(ScanStatus.COMPLETED, state.scanStatus)
        assertEquals(100, state.scanProgressPercent)
        assertNotNull(state.activeReport)
        assertTrue(state.activeReport!!.isDemoAssessment)
        assertEquals(1, state.reportHistory.size)
        assertTrue(state.activeReport!!.findings.isNotEmpty())

        val firstFindingId = state.activeReport!!.findings.first().id
        assertNotNull(state.findFinding(firstFindingId))
        assertNull(state.errorMessage)
    }

    @Test
    fun startSecurityAssessment_propagatesScannerErrorCleanly() = runTest {
        val failingScanner = object : DeviceSecurityScanner {
            override val isDemoScanner: Boolean = true
            override fun runSecurityAssessment(scanId: String?): Flow<SecurityAssessmentResult> = flow {
                emit(
                    SecurityAssessmentResult.Error(
                        scanId = "scan-fail-1",
                        message = "Simulated scanner pipeline failure."
                    )
                )
            }
        }
        val vm = SentinelSecurityViewModel(
            scanner = failingScanner,
            repository = InMemorySecurityAssessmentRepository()
        )

        vm.startSecurityAssessment()
        advanceUntilIdle()

        assertEquals(ScanStatus.FAILED, vm.uiState.value.scanStatus)
        assertEquals("Simulated scanner pipeline failure.", vm.uiState.value.errorMessage)
        assertFalse(vm.uiState.value.isScanning)
    }
}
