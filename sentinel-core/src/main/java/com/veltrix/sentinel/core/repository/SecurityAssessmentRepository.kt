package com.veltrix.sentinel.core.repository

import com.veltrix.sentinel.core.database.SecurityReportStoreContract
import com.veltrix.sentinel.core.models.DeviceSecurityReport
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * Repository boundary for storing and observing Sentinel AI security reports.
 *
 * Stage 1 uses an ephemeral in-memory implementation (`InMemorySecurityAssessmentRepository`)
 * with zero extra permissions and zero cloud uploads. Stage 2+ can plug in a local
 * encrypted/Room [SecurityReportStoreContract] seamlessly.
 */
interface SecurityAssessmentRepository {
    val latestReport: StateFlow<DeviceSecurityReport?>
    val reportHistory: StateFlow<List<DeviceSecurityReport>>

    suspend fun saveReport(report: DeviceSecurityReport)
    suspend fun getReportById(scanId: String): DeviceSecurityReport?
    suspend fun clearReports()
}

class InMemorySecurityAssessmentRepository(
    private val maxRetainedReports: Int = DEFAULT_MAX_RETAINED_REPORTS
) : SecurityAssessmentRepository, SecurityReportStoreContract {

    private val _reportHistory = MutableStateFlow<List<DeviceSecurityReport>>(emptyList())
    override val reportHistory: StateFlow<List<DeviceSecurityReport>> = _reportHistory.asStateFlow()

    private val _latestReport = MutableStateFlow<DeviceSecurityReport?>(null)
    override val latestReport: StateFlow<DeviceSecurityReport?> = _latestReport.asStateFlow()

    override suspend fun saveReport(report: DeviceSecurityReport) {
        _latestReport.value = report
        _reportHistory.update { existing ->
            (listOf(report) + existing.filterNot { it.scanId == report.scanId })
                .take(maxRetainedReports)
        }
    }

    override suspend fun getReportById(scanId: String): DeviceSecurityReport? =
        _reportHistory.value.firstOrNull { it.scanId == scanId }

    override suspend fun readAllReports(): List<DeviceSecurityReport> = _reportHistory.value

    override suspend fun clearReports() {
        _latestReport.value = null
        _reportHistory.value = emptyList()
    }

    companion object {
        const val DEFAULT_MAX_RETAINED_REPORTS: Int = 15
    }
}
