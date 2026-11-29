package com.example.ui.security

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.core.diagnostics.VeltrixDiagnostics
import com.veltrix.sentinel.core.analysis.SecurityPostureAnalyzer
import com.veltrix.sentinel.core.analysis.SecurityPostureSummary
import com.veltrix.sentinel.core.models.DeviceSecurityReport
import com.veltrix.sentinel.core.models.ScanStatus
import com.veltrix.sentinel.core.models.SecurityAssessmentResult
import com.veltrix.sentinel.core.models.SecurityCategory
import com.veltrix.sentinel.core.models.SecurityFinding
import com.veltrix.sentinel.core.repository.InMemorySecurityAssessmentRepository
import com.veltrix.sentinel.core.repository.SecurityAssessmentRepository
import com.veltrix.sentinel.core.scanner.DemoSecurityAssessmentScanner
import com.veltrix.sentinel.core.scanner.DeviceSecurityScanner
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class SentinelProtectionModuleStatus(
    val title: String,
    val subtitle: String,
    val stageBadge: String,
    val isActiveNow: Boolean
)

data class SentinelUiState(
    val scanStatus: ScanStatus = ScanStatus.IDLE,
    val isDemoEngine: Boolean = true,
    val activeScanId: String? = null,
    val scanProgressPercent: Int = 0,
    val currentStageLabel: String = "",
    val activeScanningCategory: SecurityCategory? = null,
    val completedScanCategories: List<SecurityCategory> = emptyList(),
    val latestReport: DeviceSecurityReport? = null,
    val selectedReportId: String? = null,
    val reportHistory: List<DeviceSecurityReport> = emptyList(),
    val postureSummary: SecurityPostureSummary = SecurityPostureAnalyzer.analyze(null),
    val errorMessage: String? = null,
    val protectionModules: List<SentinelProtectionModuleStatus> = defaultStage1ProtectionModules()
) {
    val activeReport: DeviceSecurityReport?
        get() = selectedReportId?.let { id -> reportHistory.firstOrNull { it.scanId == id } }
            ?: latestReport

    val isScanning: Boolean
        get() = scanStatus == ScanStatus.PREPARING || scanStatus == ScanStatus.SCANNING

    fun findFinding(findingId: String): SecurityFinding? {
        activeReport?.findFindingById(findingId)?.let { return it }
        return reportHistory.firstNotNullOfOrNull { it.findFindingById(findingId) }
    }
}

private fun defaultStage1ProtectionModules(): List<SentinelProtectionModuleStatus> = listOf(
    SentinelProtectionModuleStatus(
        title = "Weighted Security Scoring Engine",
        subtitle = "100-point evidence-based scoring across 5 pillars; unassessed categories earn 0 automatic points.",
        stageBadge = "Stage 1 Active",
        isActiveNow = true
    ),
    SentinelProtectionModuleStatus(
        title = "Installed App & Permission Auditor",
        subtitle = "Live PackageManager risk audit and dangerous permission matrix.",
        stageBadge = "Stage 2 Planned",
        isActiveNow = false
    ),
    SentinelProtectionModuleStatus(
        title = "Accessible APK & Indicator Scanner",
        subtitle = "On-device signature & manifest inspection using supported Android APIs.",
        stageBadge = "Stage 3 Planned",
        isActiveNow = false
    ),
    SentinelProtectionModuleStatus(
        title = "Phishing & Web Shield",
        subtitle = "User-controlled unsafe URL & link reputation protection.",
        stageBadge = "Stage 4 Planned",
        isActiveNow = false
    )
)

/**
 * UID-scoped MVVM ViewModel coordinating Sentinel AI scans, scoring reports,
 * and threat detail inspection inside VELTRIX AI.
 */
class SentinelSecurityViewModel(
    private val scanner: DeviceSecurityScanner,
    private val repository: SecurityAssessmentRepository,
    private val userUid: String? = null
) : ViewModel() {

    private val _uiState = MutableStateFlow(
        SentinelUiState(isDemoEngine = scanner.isDemoScanner)
    )
    val uiState: StateFlow<SentinelUiState> = _uiState.asStateFlow()

    private var activeScanJob: Job? = null

    init {
        viewModelScope.launch {
            repository.reportHistory.collect { history ->
                val latest = history.firstOrNull()
                _uiState.update { state ->
                    val effectiveSelected = state.selectedReportId
                        ?.takeIf { id -> history.any { it.scanId == id } }
                        ?: latest?.scanId
                    val active = effectiveSelected?.let { id -> history.firstOrNull { it.scanId == id } }
                        ?: latest
                    state.copy(
                        latestReport = latest,
                        selectedReportId = effectiveSelected,
                        reportHistory = history,
                        postureSummary = SecurityPostureAnalyzer.analyze(active)
                    )
                }
            }
        }
    }

    /**
     * Starts a new Sentinel AI security assessment session ("Rate My Device's Security").
     */
    fun startSecurityAssessment() {
        if (_uiState.value.isScanning) return

        activeScanJob?.cancel()
        activeScanJob = viewModelScope.launch {
            _uiState.update {
                it.copy(
                    scanStatus = ScanStatus.PREPARING,
                    scanProgressPercent = 4,
                    currentStageLabel = "Creating Sentinel AI assessment session…",
                    activeScanningCategory = null,
                    completedScanCategories = emptyList(),
                    errorMessage = null
                )
            }

            VeltrixDiagnostics.logGemini(
                event = "sentinel_scan_started",
                uid = userUid,
                details = "demo=${scanner.isDemoScanner}"
            )

            scanner.runSecurityAssessment()
                .catch { throwable ->
                    if (throwable is CancellationException) throw throwable
                    VeltrixDiagnostics.logGemini(
                        event = "sentinel_scan_failed",
                        uid = userUid,
                        details = "type=${throwable.javaClass.simpleName}",
                        isError = true
                    )
                    _uiState.update {
                        it.copy(
                            scanStatus = ScanStatus.FAILED,
                            activeScanningCategory = null,
                            errorMessage = throwable.localizedMessage
                                ?: "Sentinel AI assessment could not be completed. Please try again."
                        )
                    }
                }
                .collect { result ->
                    when (result) {
                        SecurityAssessmentResult.Idle -> Unit

                        is SecurityAssessmentResult.InProgress -> {
                            _uiState.update {
                                it.copy(
                                    scanStatus = result.status,
                                    activeScanId = result.scanId,
                                    scanProgressPercent = result.progressPercent,
                                    currentStageLabel = result.currentStageLabel,
                                    activeScanningCategory = result.activeCategory,
                                    completedScanCategories = result.completedCategories,
                                    errorMessage = null
                                )
                            }
                        }

                        is SecurityAssessmentResult.Success -> {
                            repository.saveReport(result.report)
                            VeltrixDiagnostics.logGemini(
                                event = "sentinel_scan_completed",
                                uid = userUid,
                                details = "demo=${result.report.isDemoAssessment} score=${result.report.overallScore} assessedMax=${result.report.maxPossibleAssessedScore} findings=${result.report.findings.size}"
                            )
                            _uiState.update {
                                it.copy(
                                    scanStatus = ScanStatus.COMPLETED,
                                    activeScanId = result.report.scanId,
                                    scanProgressPercent = 100,
                                    currentStageLabel = if (result.report.isDemoAssessment) {
                                        "Stage 1 demo assessment completed."
                                    } else {
                                        "Security assessment completed."
                                    },
                                    activeScanningCategory = null,
                                    completedScanCategories = SecurityCategory.entries,
                                    selectedReportId = result.report.scanId,
                                    errorMessage = null
                                )
                            }
                        }

                        is SecurityAssessmentResult.Error -> {
                            _uiState.update {
                                it.copy(
                                    scanStatus = ScanStatus.FAILED,
                                    activeScanId = result.scanId,
                                    activeScanningCategory = null,
                                    errorMessage = result.message
                                )
                            }
                        }
                    }
                }
        }
    }

    fun cancelSecurityAssessment() {
        if (!_uiState.value.isScanning) return
        activeScanJob?.cancel()
        activeScanJob = null
        _uiState.update {
            it.copy(
                scanStatus = ScanStatus.CANCELLED,
                activeScanningCategory = null,
                currentStageLabel = "Assessment cancelled by user."
            )
        }
    }

    fun selectReport(scanId: String) {
        val match = _uiState.value.reportHistory.firstOrNull { it.scanId == scanId } ?: return
        _uiState.update {
            it.copy(
                selectedReportId = match.scanId,
                postureSummary = SecurityPostureAnalyzer.analyze(match)
            )
        }
    }

    fun clearReports() {
        viewModelScope.launch {
            repository.clearReports()
            _uiState.update {
                it.copy(
                    scanStatus = ScanStatus.IDLE,
                    activeScanId = null,
                    scanProgressPercent = 0,
                    currentStageLabel = "",
                    activeScanningCategory = null,
                    completedScanCategories = emptyList(),
                    selectedReportId = null,
                    errorMessage = null
                )
            }
        }
    }

    fun dismissError() {
        _uiState.update { it.copy(errorMessage = null) }
    }

    override fun onCleared() {
        super.onCleared()
        activeScanJob?.cancel()
    }

    companion object {
        fun provideFactory(userUid: String?): ViewModelProvider.Factory =
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T {
                    return SentinelSecurityViewModel(
                        scanner = DemoSecurityAssessmentScanner(),
                        repository = InMemorySecurityAssessmentRepository(),
                        userUid = userUid
                    ) as T
                }
            }
    }
}
