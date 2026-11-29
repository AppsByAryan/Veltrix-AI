package com.veltrix.sentinel.core.database

import com.veltrix.sentinel.core.models.DeviceSecurityReport

/**
 * Local storage contract for Sentinel AI assessment reports.
 *
 * Stage 1 keeps reports strictly in memory via
 * [com.veltrix.sentinel.core.repository.InMemorySecurityAssessmentRepository].
 * Future stages can back this contract with a local Room database without changing
 * scanner, scoring, or ViewModel layers.
 */
interface SecurityReportStoreContract {
    suspend fun saveReport(report: DeviceSecurityReport)
    suspend fun readAllReports(): List<DeviceSecurityReport>
    suspend fun getReportById(scanId: String): DeviceSecurityReport?
    suspend fun clearReports()
}
