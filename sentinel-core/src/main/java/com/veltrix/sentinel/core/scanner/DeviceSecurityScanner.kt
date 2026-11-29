package com.veltrix.sentinel.core.scanner

import com.veltrix.sentinel.core.models.SecurityAssessmentResult
import kotlinx.coroutines.flow.Flow

/**
 * Orchestrates a complete device security assessment and emits staged progress
 * updates followed by a final [SecurityAssessmentResult.Success] or [SecurityAssessmentResult.Error].
 */
interface DeviceSecurityScanner {
    val isDemoScanner: Boolean

    fun runSecurityAssessment(scanId: String? = null): Flow<SecurityAssessmentResult>
}
