package com.veltrix.sentinel.core.scanner

import com.veltrix.sentinel.core.models.SecurityCategory
import com.veltrix.sentinel.core.scoring.CategoryAssessmentInput

/**
 * Pluggable per-category scanner interface.
 *
 * Stage 2+ implementations (installed-app auditing, OS security checks, accessible APK
 * inspection, permission risk analysis, and web protection) will implement this interface
 * and plug directly into [DeviceSecurityScanner] without changing UI or scoring code.
 */
interface SecurityCategoryScanner {
    val category: SecurityCategory
    val isSimulated: Boolean

    suspend fun assessCategory(scanId: String): CategoryAssessmentInput
}
