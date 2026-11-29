package com.veltrix.sentinel.core.models

/**
 * Reactive state emitted by a Sentinel AI scan session.
 */
sealed class SecurityAssessmentResult {
    data object Idle : SecurityAssessmentResult()

    data class InProgress(
        val scanId: String,
        val status: ScanStatus,
        val progressPercent: Int,
        val currentStageLabel: String,
        val activeCategory: SecurityCategory? = null,
        val completedCategories: List<SecurityCategory> = emptyList(),
        val isDemoAssessment: Boolean = true
    ) : SecurityAssessmentResult() {
        init {
            require(progressPercent in 0..100) {
                "progressPercent must be between 0 and 100, got $progressPercent"
            }
        }
    }

    data class Success(
        val report: DeviceSecurityReport
    ) : SecurityAssessmentResult()

    data class Error(
        val scanId: String,
        val message: String,
        val cause: Throwable? = null
    ) : SecurityAssessmentResult()
}
