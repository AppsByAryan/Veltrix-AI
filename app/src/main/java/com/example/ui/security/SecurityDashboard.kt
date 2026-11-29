package com.example.ui.security

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.Assessment
import androidx.compose.material.icons.filled.Cancel
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.GppGood
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Radar
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.ui.theme.DarkOutline
import com.example.ui.theme.DarkSurface
import com.example.ui.theme.DarkSurfaceElevated
import com.example.ui.theme.ElectricCyan
import com.example.ui.theme.IceWhite
import com.example.ui.theme.MidnightNavy
import com.example.ui.theme.StatusErrorCoral
import com.example.ui.theme.StatusReadyEmerald
import com.example.ui.theme.StatusWarningAmber
import com.example.ui.theme.VeltrixViolet
import com.veltrix.sentinel.core.models.CategoryAssessmentStatus
import com.veltrix.sentinel.core.models.CategoryScoreSummary
import com.veltrix.sentinel.core.models.ScanStatus
import com.veltrix.sentinel.core.models.SecurityCategory
import com.veltrix.sentinel.core.models.SecurityFinding
import com.veltrix.sentinel.core.models.ThreatSeverity
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun SecurityDashboardScreen(
    uiState: SentinelUiState,
    onStartAssessment: () -> Unit,
    onCancelAssessment: () -> Unit,
    onOpenFullReport: () -> Unit,
    onSelectReportHistory: (String) -> Unit,
    onOpenFindingDetail: (String) -> Unit,
    onDismissError: () -> Unit,
    modifier: Modifier = Modifier
) {
    val activeReport = uiState.activeReport

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .testTag("sentinel_security_dashboard"),
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        // 1. Sentinel AI Brand Header + Protection Badge
        item {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 640.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(44.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .background(
                                Brush.linearGradient(
                                    colors = listOf(
                                        ElectricCyan.copy(alpha = 0.24f),
                                        VeltrixViolet.copy(alpha = 0.28f)
                                    )
                                )
                            )
                            .border(
                                width = 1.dp,
                                brush = Brush.linearGradient(listOf(ElectricCyan, VeltrixViolet)),
                                shape = RoundedCornerShape(14.dp)
                            ),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.Shield,
                            contentDescription = "Sentinel AI Security",
                            tint = ElectricCyan,
                            modifier = Modifier.size(24.dp)
                        )
                    }
                    Column {
                        Text(
                            text = stringResource(R.string.sentinel_title),
                            style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
                            color = MaterialTheme.colorScheme.onBackground
                        )
                        Text(
                            text = stringResource(R.string.sentinel_subtitle),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                Surface(
                    shape = RoundedCornerShape(50),
                    color = VeltrixViolet.copy(alpha = 0.18f),
                    border = BorderStroke(1.dp, VeltrixViolet.copy(alpha = 0.55f))
                ) {
                    Text(
                        text = if (uiState.isDemoEngine) "STAGE 1 DEMO" else "LIVE ENGINE",
                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                        color = VeltrixViolet,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                    )
                }
            }
        }

        // Transparent Stage 1 Demo Disclosure Banner
        item {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = VeltrixViolet.copy(alpha = 0.12f),
                border = BorderStroke(1.dp, VeltrixViolet.copy(alpha = 0.42f)),
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 640.dp)
                    .testTag("sentinel_demo_disclosure_banner")
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Info,
                        contentDescription = "Stage 1 demo notice",
                        tint = VeltrixViolet,
                        modifier = Modifier.size(18.dp)
                    )
                    Text(
                        text = stringResource(R.string.sentinel_demo_banner_text),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
            }
        }

        // Error Banner (if any)
        if (uiState.errorMessage != null) {
            item {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = StatusErrorCoral.copy(alpha = 0.14f),
                    border = BorderStroke(1.dp, StatusErrorCoral.copy(alpha = 0.5f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .widthIn(max = 640.dp)
                        .testTag("sentinel_error_banner")
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = uiState.errorMessage,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.weight(1f)
                        )
                        IconButton(
                            onClick = onDismissError,
                            modifier = Modifier.size(32.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Close,
                                contentDescription = "Dismiss security error",
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }
                }
            }
        }

        // 2. Hero Security Score Card + "Rate My Device's Security" Primary CTA + Live Scan Status
        item {
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 640.dp)
                    .border(
                        width = 1.dp,
                        brush = Brush.linearGradient(
                            colors = listOf(
                                ElectricCyan.copy(alpha = 0.55f),
                                VeltrixViolet.copy(alpha = 0.55f)
                            )
                        ),
                        shape = RoundedCornerShape(26.dp)
                    ),
                shape = RoundedCornerShape(26.dp),
                colors = CardDefaults.cardColors(containerColor = DarkSurface)
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(
                            Brush.radialGradient(
                                colors = listOf(
                                    ElectricCyan.copy(alpha = 0.14f),
                                    MidnightNavy.copy(alpha = 0.92f)
                                ),
                                center = Offset(260f, 120f),
                                radius = 780f
                            )
                        )
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(20.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        // Top Row: Scan Status & Last Assessment Timestamp
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(8.dp)
                                        .clip(CircleShape)
                                        .background(
                                            when (uiState.scanStatus) {
                                                ScanStatus.SCANNING, ScanStatus.PREPARING -> ElectricCyan
                                                ScanStatus.COMPLETED -> StatusReadyEmerald
                                                ScanStatus.FAILED -> StatusErrorCoral
                                                ScanStatus.CANCELLED -> StatusWarningAmber
                                                ScanStatus.IDLE -> VeltrixViolet
                                            }
                                        )
                                )
                                Text(
                                    text = "STATUS • ${uiState.scanStatus.displayLabel.uppercase(Locale.ROOT)}",
                                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                                    color = ElectricCyan,
                                    modifier = Modifier.testTag("sentinel_scan_status_label")
                                )
                            }

                            Text(
                                text = activeReport?.let {
                                    "Last: ${formatSentinelTimestamp(it.assessedAtEpochMillis)}"
                                } ?: "Not assessed yet",
                                style = MaterialTheme.typography.labelSmall,
                                color = IceWhite.copy(alpha = 0.72f),
                                modifier = Modifier.testTag("sentinel_last_assessed_label")
                            )
                        }

                        // Radial Security Score Gauge
                        SentinelScoreGauge(
                            score = activeReport?.overallScore,
                            assessedMax = activeReport?.maxPossibleAssessedScore ?: 0,
                            isScanning = uiState.isScanning,
                            scanProgressPercent = uiState.scanProgressPercent,
                            isDemo = activeReport?.isDemoAssessment ?: true,
                            postureLabel = uiState.postureSummary.band.label
                        )

                        // Posture Headline
                        Text(
                            text = uiState.postureSummary.headline,
                            style = MaterialTheme.typography.bodySmall,
                            color = IceWhite.copy(alpha = 0.85f),
                            textAlign = TextAlign.Center
                        )

                        // Animated Live Scan Progress Panel
                        AnimatedVisibility(visible = uiState.isScanning) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(16.dp))
                                    .background(DarkSurfaceElevated.copy(alpha = 0.85f))
                                    .border(1.dp, ElectricCyan.copy(alpha = 0.35f), RoundedCornerShape(16.dp))
                                    .padding(14.dp)
                                    .testTag("sentinel_scan_progress_panel"),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = uiState.currentStageLabel.ifBlank { "Running assessment…" },
                                        style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium),
                                        color = IceWhite,
                                        modifier = Modifier.weight(1f)
                                    )
                                    Text(
                                        text = "${uiState.scanProgressPercent}%",
                                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                                        color = ElectricCyan
                                    )
                                }
                                LinearProgressIndicator(
                                    progress = { uiState.scanProgressPercent / 100f },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(6.dp)
                                        .clip(RoundedCornerShape(50)),
                                    color = ElectricCyan,
                                    trackColor = DarkOutline
                                )
                            }
                        }

                        // Primary Action Row: "Rate My Device's Security" + View Report / Cancel
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Button(
                                onClick = if (uiState.isScanning) onCancelAssessment else onStartAssessment,
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = if (uiState.isScanning) StatusErrorCoral else ElectricCyan,
                                    contentColor = MidnightNavy
                                ),
                                shape = RoundedCornerShape(16.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .height(52.dp)
                                    .testTag("sentinel_rate_device_button")
                            ) {
                                Icon(
                                    imageVector = if (uiState.isScanning) Icons.Default.Cancel else Icons.Default.Radar,
                                    contentDescription = null
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = if (uiState.isScanning) {
                                        stringResource(R.string.sentinel_cancel_scan_action)
                                    } else {
                                        stringResource(R.string.sentinel_rate_device_action)
                                    },
                                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }

                            if (activeReport != null && !uiState.isScanning) {
                                OutlinedButton(
                                    onClick = onOpenFullReport,
                                    border = BorderStroke(1.dp, ElectricCyan.copy(alpha = 0.6f)),
                                    shape = RoundedCornerShape(16.dp),
                                    modifier = Modifier
                                        .height(52.dp)
                                        .testTag("sentinel_open_report_button")
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Assessment,
                                        contentDescription = "Open full security report",
                                        tint = ElectricCyan
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(
                                        text = "Report",
                                        color = IceWhite,
                                        style = MaterialTheme.typography.labelLarge
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        // 3. Security Category Overview (All 5 Weighted Pillars)
        item {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 640.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "SECURITY CATEGORIES (WEIGHTED 100 PTS)",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (activeReport != null) {
                        Text(
                            text = "${activeReport.assessedCategoryCount}/${SecurityCategory.entries.size} assessed",
                            style = MaterialTheme.typography.labelSmall,
                            color = ElectricCyan
                        )
                    }
                }

                val summariesByCategory = activeReport?.categoryScores?.associateBy { it.category }.orEmpty()
                SecurityCategory.entries.forEach { category ->
                    val summary = summariesByCategory[category]
                    CategoryOverviewCard(
                        category = category,
                        summary = summary,
                        isCurrentlyScanning = uiState.activeScanningCategory == category
                    )
                }
            }
        }

        // 4. Recent Findings Section
        item {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 640.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "RECENT FINDINGS (${activeReport?.findings?.size ?: 0})",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (activeReport != null) {
                    TextButton(
                        onClick = onOpenFullReport,
                        modifier = Modifier.testTag("sentinel_view_all_findings_button")
                    ) {
                        Text(
                            text = "Full Report",
                            style = MaterialTheme.typography.labelSmall,
                            color = ElectricCyan
                        )
                    }
                }
            }
        }

        if (activeReport == null) {
            item {
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .widthIn(max = 640.dp),
                    shape = RoundedCornerShape(20.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(22.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.GppGood,
                            contentDescription = null,
                            tint = ElectricCyan,
                            modifier = Modifier.size(34.dp)
                        )
                        Text(
                            text = "No Security Findings Yet",
                            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = "Tap \"Rate My Device's Security\" above to run the Stage 1 demo assessment and inspect evidence-based findings, unavailable categories, and recommendations.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center
                        )
                    }
                }
            }
        } else {
            items(
                items = activeReport.sortedFindings,
                key = { it.id }
            ) { finding ->
                SentinelFindingRowCard(
                    finding = finding,
                    onClick = { onOpenFindingDetail(finding.id) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .widthIn(max = 640.dp)
                )
            }
        }

        // 5. Protection Status Card (Transparent Stage Roadmap)
        item {
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 640.dp)
                    .border(1.dp, DarkOutline.copy(alpha = 0.6f), RoundedCornerShape(22.dp)),
                shape = RoundedCornerShape(22.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.VerifiedUser,
                            contentDescription = null,
                            tint = ElectricCyan,
                            modifier = Modifier.size(20.dp)
                        )
                        Text(
                            text = "PROTECTION ENGINE STATUS",
                            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                            color = ElectricCyan
                        )
                    }

                    uiState.protectionModules.forEach { module ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.Top
                        ) {
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(2.dp)
                            ) {
                                Text(
                                    text = module.title,
                                    style = MaterialTheme.typography.titleSmall,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Text(
                                    text = module.subtitle,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Spacer(modifier = Modifier.width(10.dp))
                            Surface(
                                shape = RoundedCornerShape(50),
                                color = if (module.isActiveNow) {
                                    StatusReadyEmerald.copy(alpha = 0.16f)
                                } else {
                                    MaterialTheme.colorScheme.surfaceVariant
                                },
                                border = BorderStroke(
                                    1.dp,
                                    if (module.isActiveNow) StatusReadyEmerald.copy(alpha = 0.5f)
                                    else MaterialTheme.colorScheme.outline.copy(alpha = 0.5f)
                                )
                            ) {
                                Text(
                                    text = module.stageBadge,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (module.isActiveNow) StatusReadyEmerald else MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                )
                            }
                        }
                    }
                }
            }
        }

        // 6. Security Reports History Access
        if (uiState.reportHistory.isNotEmpty()) {
            item {
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .widthIn(max = 640.dp),
                    shape = RoundedCornerShape(22.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(18.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text(
                            text = "ASSESSMENT REPORTS (${uiState.reportHistory.size})",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        uiState.reportHistory.take(4).forEach { report ->
                            val isSelected = report.scanId == activeReport?.scanId
                            Surface(
                                shape = RoundedCornerShape(14.dp),
                                color = if (isSelected) ElectricCyan.copy(alpha = 0.12f) else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                                border = BorderStroke(
                                    1.dp,
                                    if (isSelected) ElectricCyan.copy(alpha = 0.55f) else Color.Transparent
                                ),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(14.dp))
                                    .clickable {
                                        onSelectReportHistory(report.scanId)
                                        onOpenFullReport()
                                    }
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 14.dp, vertical = 12.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = "${if (report.isDemoAssessment) "[Demo] " else ""}${report.scanId}",
                                            style = MaterialTheme.typography.titleSmall,
                                            color = MaterialTheme.colorScheme.onSurface
                                        )
                                        Text(
                                            text = "${formatSentinelTimestamp(report.assessedAtEpochMillis)} • Score ${report.overallScore ?: "--"}/${report.totalPossibleScore} (${report.maxPossibleAssessedScore} assessed)",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    Icon(
                                        imageVector = Icons.AutoMirrored.Filled.ArrowForward,
                                        contentDescription = "View report",
                                        tint = ElectricCyan,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        item { Spacer(modifier = Modifier.height(20.dp)) }
    }
}

@Composable
private fun SentinelScoreGauge(
    score: Int?,
    assessedMax: Int,
    isScanning: Boolean,
    scanProgressPercent: Int,
    isDemo: Boolean,
    postureLabel: String
) {
    val targetFraction = when {
        isScanning -> (scanProgressPercent / 100f).coerceIn(0f, 1f)
        score != null -> (score / 100f).coerceIn(0f, 1f)
        else -> 0f
    }
    val animatedFraction by animateFloatAsState(
        targetValue = targetFraction,
        animationSpec = tween(durationMillis = 650, easing = FastOutSlowInEasing),
        label = "sentinel_score_arc"
    )

    val ringColor = when {
        isScanning -> ElectricCyan
        score == null -> VeltrixViolet
        score >= 80 -> StatusReadyEmerald
        score >= 60 -> StatusWarningAmber
        else -> StatusErrorCoral
    }

    Box(
        modifier = Modifier
            .size(184.dp)
            .testTag("sentinel_score_gauge"),
        contentAlignment = Alignment.Center
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val strokePx = 14.dp.toPx()
            val inset = strokePx / 2f
            val arcSize = Size(size.width - strokePx, size.height - strokePx)
            val topLeft = Offset(inset, inset)

            // Base track arc (270 degrees)
            drawArc(
                color = DarkOutline.copy(alpha = 0.65f),
                startAngle = 135f,
                sweepAngle = 270f,
                useCenter = false,
                topLeft = topLeft,
                size = arcSize,
                style = Stroke(width = strokePx, cap = StrokeCap.Round)
            )

            // Assessed coverage subtle marker arc when partial
            if (!isScanning && assessedMax in 1..99) {
                drawArc(
                    color = VeltrixViolet.copy(alpha = 0.35f),
                    startAngle = 135f,
                    sweepAngle = 270f * (assessedMax / 100f),
                    useCenter = false,
                    topLeft = topLeft,
                    size = arcSize,
                    style = Stroke(width = strokePx, cap = StrokeCap.Round)
                )
            }

            // Earned score / scan progress glowing arc
            if (animatedFraction > 0f) {
                drawArc(
                    brush = Brush.sweepGradient(
                        colors = listOf(ElectricCyan, ringColor, VeltrixViolet, ElectricCyan)
                    ),
                    startAngle = 135f,
                    sweepAngle = 270f * animatedFraction,
                    useCenter = false,
                    topLeft = topLeft,
                    size = arcSize,
                    style = Stroke(width = strokePx, cap = StrokeCap.Round)
                )
            }
        }

        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                text = when {
                    isScanning -> "$scanProgressPercent%"
                    score != null -> "$score"
                    else -> "--"
                },
                style = MaterialTheme.typography.displaySmall.copy(fontWeight = FontWeight.Bold),
                color = IceWhite
            )
            Text(
                text = if (isScanning) "SCANNING" else "OUT OF 100",
                style = MaterialTheme.typography.labelSmall,
                color = ElectricCyan
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = if (score != null && isDemo) "DEMO • $postureLabel" else postureLabel,
                style = MaterialTheme.typography.labelSmall,
                color = IceWhite.copy(alpha = 0.78f),
                textAlign = TextAlign.Center,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = 16.dp)
            )
        }
    }
}

@Composable
private fun CategoryOverviewCard(
    category: SecurityCategory,
    summary: CategoryScoreSummary?,
    isCurrentlyScanning: Boolean
) {
    val accent = when {
        isCurrentlyScanning -> ElectricCyan
        summary == null -> MaterialTheme.colorScheme.onSurfaceVariant
        !summary.isAssessed -> StatusWarningAmber
        summary.highestSeverity == ThreatSeverity.CRITICAL || summary.highestSeverity == ThreatSeverity.HIGH -> StatusErrorCoral
        summary.highestSeverity == ThreatSeverity.MEDIUM -> StatusWarningAmber
        else -> StatusReadyEmerald
    }

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .border(
                width = 1.dp,
                color = if (isCurrentlyScanning) ElectricCyan.copy(alpha = 0.6f)
                else MaterialTheme.colorScheme.outline.copy(alpha = 0.35f),
                shape = RoundedCornerShape(18.dp)
            ),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(38.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(accent.copy(alpha = 0.14f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = categoryIcon(category),
                    contentDescription = category.displayName,
                    tint = accent,
                    modifier = Modifier.size(20.dp)
                )
            }

            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = category.displayName,
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = when {
                        isCurrentlyScanning -> "Evaluating category…"
                        summary == null -> "Weight: ${category.maxWeight} pts • Pending assessment"
                        summary.status != CategoryAssessmentStatus.ASSESSED ->
                            "${summary.status.displayLabel} • 0 automatic points"
                        else -> "${summary.findingCount} finding(s) • ${if (summary.isSimulated) "Simulated Demo" else "Assessed"}"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Surface(
                shape = RoundedCornerShape(10.dp),
                color = accent.copy(alpha = 0.14f),
                border = BorderStroke(1.dp, accent.copy(alpha = 0.45f))
            ) {
                Text(
                    text = when {
                        summary?.earnedScore != null -> "${summary.earnedScore}/${category.maxWeight}"
                        summary != null -> "N/A"
                        else -> "--/${category.maxWeight}"
                    },
                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                    color = accent,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                )
            }
        }
    }
}

@Composable
internal fun SentinelFindingRowCard(
    finding: SecurityFinding,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val severityColor = severityAccentColor(finding.severity)
    Card(
        modifier = modifier
            .clip(RoundedCornerShape(18.dp))
            .border(1.dp, severityColor.copy(alpha = 0.35f), RoundedCornerShape(18.dp))
            .testTag("sentinel_finding_card_${finding.id}")
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(38.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(severityColor.copy(alpha = 0.15f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = if (finding.severity == ThreatSeverity.INFO) {
                        Icons.Default.CheckCircle
                    } else {
                        Icons.Default.Warning
                    },
                    contentDescription = "${finding.severity.displayLabel} severity",
                    tint = severityColor,
                    modifier = Modifier.size(20.dp)
                )
            }

            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Surface(
                        shape = RoundedCornerShape(50),
                        color = severityColor.copy(alpha = 0.16f)
                    ) {
                        Text(
                            text = finding.severity.displayLabel.uppercase(Locale.ROOT),
                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                            color = severityColor,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                        )
                    }
                    Text(
                        text = finding.category.shortName,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (finding.isSimulated) {
                        Text(
                            text = "• SIMULATED",
                            style = MaterialTheme.typography.labelSmall,
                            color = VeltrixViolet
                        )
                    }
                }
                Text(
                    text = finding.title,
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = finding.summary,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Icon(
                imageVector = Icons.AutoMirrored.Filled.ArrowForward,
                contentDescription = "Inspect threat details",
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(18.dp)
            )
        }
    }
}

internal fun categoryIcon(category: SecurityCategory): ImageVector = when (category) {
    SecurityCategory.APPLICATION_SECURITY -> Icons.Default.Security
    SecurityCategory.ANDROID_SYSTEM_SECURITY -> Icons.Default.Lock
    SecurityCategory.MALWARE_INDICATORS -> Icons.Default.Radar
    SecurityCategory.PERMISSION_RISKS -> Icons.Default.VerifiedUser
    SecurityCategory.WEB_PROTECTION -> Icons.Default.Public
}

internal fun severityAccentColor(severity: ThreatSeverity): Color = when (severity) {
    ThreatSeverity.CRITICAL -> StatusErrorCoral
    ThreatSeverity.HIGH -> StatusErrorCoral
    ThreatSeverity.MEDIUM -> StatusWarningAmber
    ThreatSeverity.LOW -> ElectricCyan
    ThreatSeverity.INFO -> StatusReadyEmerald
}

internal fun formatSentinelTimestamp(epochMillis: Long): String =
    SimpleDateFormat("MMM d, HH:mm", Locale.getDefault()).format(Date(epochMillis))
