package com.veltrix.sentinel.core.models

/**
 * Lifecycle state of a Sentinel AI device security scan session.
 */
enum class ScanStatus(val displayLabel: String) {
    IDLE("Ready"),
    PREPARING("Preparing"),
    SCANNING("Scanning"),
    COMPLETED("Completed"),
    FAILED("Failed"),
    CANCELLED("Cancelled")
}

/**
 * Assessment availability state for an individual [SecurityCategory].
 *
 * Categories that are [UNAVAILABLE], [PERMISSION_REQUIRED], or [NOT_YET_IMPLEMENTED]
 * MUST NOT automatically receive a perfect score.
 */
enum class CategoryAssessmentStatus(val displayLabel: String) {
    ASSESSED("Assessed"),
    UNAVAILABLE("Unavailable"),
    PERMISSION_REQUIRED("Permission Required"),
    NOT_YET_IMPLEMENTED("Planned (Future Stage)")
}
