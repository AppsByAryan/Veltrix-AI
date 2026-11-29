package com.veltrix.sentinel.core.scanner

import com.veltrix.sentinel.core.models.CategoryAssessmentStatus
import com.veltrix.sentinel.core.models.ScanStatus
import com.veltrix.sentinel.core.models.SecurityAssessmentResult
import com.veltrix.sentinel.core.models.SecurityCategory
import com.veltrix.sentinel.core.models.SecurityFinding
import com.veltrix.sentinel.core.models.ThreatSeverity
import com.veltrix.sentinel.core.scoring.CategoryAssessmentInput
import com.veltrix.sentinel.core.scoring.SecurityScoringEngine
import com.veltrix.sentinel.core.scoring.WeightedSecurityScoringEngine
import java.util.UUID
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow

/**
 * Stage 1 clearly-labelled DEMO security assessment scanner.
 *
 * IMPORTANT:
 * - Does NOT inspect private app directories, installed apps, or user files.
 * - Does NOT request Android permissions.
 * - Explicitly tags all demo findings (`isSimulated = true`) and marks the report
 *   with `isDemoAssessment = true`.
 * - Intentionally marks Web Protection as [CategoryAssessmentStatus.NOT_YET_IMPLEMENTED]
 *   to prove that unassessed categories never receive automatic points.
 *
 * Replaceable in Stage 2+ by real [SecurityCategoryScanner] implementations behind
 * the [DeviceSecurityScanner] contract.
 */
class DemoSecurityAssessmentScanner(
    private val scoringEngine: SecurityScoringEngine = WeightedSecurityScoringEngine(),
    private val stepDelayMillis: Long = DEFAULT_STEP_DELAY_MS,
    private val clockMillis: () -> Long = { System.currentTimeMillis() }
) : DeviceSecurityScanner {

    override val isDemoScanner: Boolean = true

    override fun runSecurityAssessment(scanId: String?): Flow<SecurityAssessmentResult> = flow {
        val activeScanId = scanId?.takeIf { it.isNotBlank() } ?: "sentinel-demo-${UUID.randomUUID().toString().take(8)}"

        emit(
            SecurityAssessmentResult.InProgress(
                scanId = activeScanId,
                status = ScanStatus.PREPARING,
                progressPercent = 8,
                currentStageLabel = "Initializing Stage 1 demo assessment pipeline…",
                activeCategory = null,
                completedCategories = emptyList(),
                isDemoAssessment = true
            )
        )
        if (stepDelayMillis > 0L) delay(stepDelayMillis)

        val completed = mutableListOf<SecurityCategory>()
        val inputs = mutableListOf<CategoryAssessmentInput>()

        val stages = listOf(
            SecurityCategory.APPLICATION_SECURITY to "Simulating Application Security posture check…",
            SecurityCategory.ANDROID_SYSTEM_SECURITY to "Simulating Android System Security posture check…",
            SecurityCategory.MALWARE_INDICATORS to "Simulating Malware Indicators check…",
            SecurityCategory.PERMISSION_RISKS to "Simulating Permission Risks audit…",
            SecurityCategory.WEB_PROTECTION to "Checking Web Protection module readiness…"
        )

        stages.forEachIndexed { index, (category, label) ->
            val progress = 20 + ((index + 1) * 14).coerceAtMost(75)
            emit(
                SecurityAssessmentResult.InProgress(
                    scanId = activeScanId,
                    status = ScanStatus.SCANNING,
                    progressPercent = progress,
                    currentStageLabel = label,
                    activeCategory = category,
                    completedCategories = completed.toList(),
                    isDemoAssessment = true
                )
            )
            if (stepDelayMillis > 0L) delay(stepDelayMillis)

            inputs += buildDemoInputFor(category)
            completed += category
        }

        emit(
            SecurityAssessmentResult.InProgress(
                scanId = activeScanId,
                status = ScanStatus.SCANNING,
                progressPercent = 96,
                currentStageLabel = "Computing weighted evidence-based demo score…",
                activeCategory = null,
                completedCategories = completed.toList(),
                isDemoAssessment = true
            )
        )
        if (stepDelayMillis > 0L) delay(stepDelayMillis / 2)

        val report = scoringEngine.calculateReport(
            scanId = activeScanId,
            assessedAtEpochMillis = clockMillis(),
            categoryInputs = inputs,
            isDemoAssessment = true
        )

        emit(SecurityAssessmentResult.Success(report = report))
    }

    private fun buildDemoInputFor(category: SecurityCategory): CategoryAssessmentInput {
        return when (category) {
            SecurityCategory.APPLICATION_SECURITY -> CategoryAssessmentInput(
                category = category,
                status = CategoryAssessmentStatus.ASSESSED,
                findings = listOf(
                    SecurityFinding(
                        id = "demo-app-sideload-01",
                        title = "[Demo] Unknown App Install Source Review",
                        category = SecurityCategory.APPLICATION_SECURITY,
                        severity = ThreatSeverity.MEDIUM,
                        summary = "Simulated example showing how Sentinel AI flags apps permitted to install packages outside verified stores.",
                        detectionEvidence = listOf(
                            "Simulated Stage 1 indicator: example app package flagged with REQUEST_INSTALL_PACKAGES capability.",
                            "Real package inspection is deferred to Stage 2 using official Android PackageManager APIs."
                        ),
                        recommendations = listOf(
                            "Review Settings > Apps > Special app access > Install unknown apps and revoke unused permissions.",
                            "Prefer Google Play Protect verified sources for application updates."
                        ),
                        affectedTarget = "Demo Package (Simulated Example)",
                        isSimulated = true
                    )
                ),
                statusReason = "Stage 1 simulated demonstration check.",
                isSimulated = true
            )

            SecurityCategory.ANDROID_SYSTEM_SECURITY -> CategoryAssessmentInput(
                category = category,
                status = CategoryAssessmentStatus.ASSESSED,
                findings = listOf(
                    SecurityFinding(
                        id = "demo-sys-patch-01",
                        title = "[Demo] Monthly Security Patch Hygiene Check",
                        category = SecurityCategory.ANDROID_SYSTEM_SECURITY,
                        severity = ThreatSeverity.LOW,
                        summary = "Simulated example demonstrating how Sentinel AI surfaces aging Android security patch levels and lockscreen hygiene.",
                        detectionEvidence = listOf(
                            "Simulated Stage 1 indicator: example security patch cadence reminder (> 60 days old in demo scenario).",
                            "Live Build.VERSION.SECURITY_PATCH evaluation will run in Stage 2."
                        ),
                        recommendations = listOf(
                            "Check Settings > Security & privacy > System & updates for the latest Android security patch.",
                            "Keep biometric + strong PIN/passphrase lock active."
                        ),
                        affectedTarget = "Android OS Posture (Simulated Example)",
                        isSimulated = true
                    )
                ),
                statusReason = "Stage 1 simulated demonstration check.",
                isSimulated = true
            )

            SecurityCategory.MALWARE_INDICATORS -> CategoryAssessmentInput(
                category = category,
                status = CategoryAssessmentStatus.ASSESSED,
                findings = listOf(
                    SecurityFinding(
                        id = "demo-malware-info-01",
                        title = "[Demo] No Simulated Threat Signatures Triggered",
                        category = SecurityCategory.MALWARE_INDICATORS,
                        severity = ThreatSeverity.INFO,
                        summary = "Stage 1 demo run did not simulate active malware; this informational notice confirms the pipeline evaluated indicator hooks without claiming your device is malware-free.",
                        detectionEvidence = listOf(
                            "Simulated Stage 1 check: 0 simulated signature matches in demo dataset.",
                            "Important: Real on-device APK and indicator scanning begins in Stage 2+."
                        ),
                        recommendations = listOf(
                            "Keep Google Play Protect enabled for real-time app verification.",
                            "Avoid installing unsigned APK files received via messaging apps."
                        ),
                        affectedTarget = "Indicator Pipeline (Simulated Example)",
                        isSimulated = true
                    )
                ),
                statusReason = "Stage 1 simulated demonstration check.",
                isSimulated = true
            )

            SecurityCategory.PERMISSION_RISKS -> CategoryAssessmentInput(
                category = category,
                status = CategoryAssessmentStatus.ASSESSED,
                findings = listOf(
                    SecurityFinding(
                        id = "demo-perm-overlay-01",
                        title = "[Demo] High-Risk Overlay & Accessibility Combination",
                        category = SecurityCategory.PERMISSION_RISKS,
                        severity = ThreatSeverity.HIGH,
                        summary = "Simulated example illustrating how Sentinel AI highlights elevated risk when an untrusted app combines screen overlay with sensitive permissions.",
                        detectionEvidence = listOf(
                            "Simulated Stage 1 indicator: example combination of SYSTEM_ALERT_WINDOW + broad background access.",
                            "Real permission auditing across installed apps will be added in Stage 2."
                        ),
                        recommendations = listOf(
                            "Audit Settings > Privacy > Permission manager for apps with unused camera, mic, SMS, or overlay rights.",
                            "Revoke 'Display over other apps' for utilities that do not require floating windows."
                        ),
                        affectedTarget = "Permission Risk Matrix (Simulated Example)",
                        isSimulated = true
                    )
                ),
                statusReason = "Stage 1 simulated demonstration check.",
                isSimulated = true
            )

            SecurityCategory.WEB_PROTECTION -> CategoryAssessmentInput(
                category = category,
                status = CategoryAssessmentStatus.NOT_YET_IMPLEMENTED,
                findings = emptyList(),
                statusReason = "Web Protection & phishing link defense is scheduled for a future Sentinel AI stage. Unassessed categories receive 0 automatic points.",
                isSimulated = true
            )
        }
    }

    companion object {
        const val DEFAULT_STEP_DELAY_MS: Long = 280L
    }
}
