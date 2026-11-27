package com.example.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.AccountTree
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.ScreenShare
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.domain.model.ActionSafetyLevel
import com.example.domain.model.ArchitectureModuleStatus
import com.example.domain.model.DeviceCapabilitySnapshot
import com.example.domain.model.OemVendorProfile
import com.example.ui.theme.ElectricCyan
import com.example.ui.theme.StatusErrorCoral
import com.example.ui.theme.StatusReadyEmerald
import com.example.ui.theme.StatusWarningAmber
import com.example.ui.theme.VeltrixViolet

@Composable
fun DeviceInfoScreen(
    snapshot: DeviceCapabilitySnapshot?,
    onRefresh: () -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .testTag("device_info_screen"),
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        item {
            ScreenTopHeader(
                title = "Universal Device Intelligence",
                subtitle = "Zero-PII Hardware, OEM & Capability Inspector",
                onBack = onBack,
                trailingAction = {
                    IconButton(
                        onClick = onRefresh,
                        modifier = Modifier.testTag("refresh_device_info_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.Refresh,
                            contentDescription = "Refresh device telemetry",
                            tint = ElectricCyan
                        )
                    }
                }
            )
        }

        if (snapshot != null) {
            // 1. Live OEM & Hardware Identity Card
            item {
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .widthIn(max = 640.dp)
                        .border(
                            1.dp,
                            Brush.linearGradient(
                                listOf(ElectricCyan.copy(alpha = 0.45f), VeltrixViolet.copy(alpha = 0.45f))
                            ),
                            RoundedCornerShape(24.dp)
                        ),
                    shape = RoundedCornerShape(24.dp),
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.surface
                    )
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(20.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Memory,
                                contentDescription = null,
                                tint = ElectricCyan,
                                modifier = Modifier.size(28.dp)
                            )
                            Column {
                                Text(
                                    text = "${snapshot.manufacturer} ${snapshot.model}",
                                    style = MaterialTheme.typography.headlineSmall,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Text(
                                    text = "OEM Profile: ${snapshot.oemProfile.displayName} (${snapshot.oemProfile.customOsName})",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = ElectricCyan
                                )
                            }
                        }

                        TelemetryRow("Android Release", "Android ${snapshot.androidRelease}")
                        TelemetryRow("Android SDK Level", "API ${snapshot.sdkInt}")
                        TelemetryRow("Device Codename", snapshot.deviceCodename)
                        TelemetryRow(
                            "Display Dimensions",
                            "${snapshot.screenWidthPx} × ${snapshot.screenHeightPx} px (${snapshot.densityDpi} dpi / ${snapshot.densityScale}x)"
                        )
                        TelemetryRow("Smallest Width Class", "${snapshot.smallestScreenWidthDp} dp")
                        TelemetryRow("VELTRIX Build Version", snapshot.appVersionName)
                    }
                }
            }

            // 2. Live Memory / RAM Telemetry
            item {
                val usedRamMb = (snapshot.totalRamMb - snapshot.availableRamMb).coerceAtLeast(0L)
                val ramRatio = if (snapshot.totalRamMb > 0) {
                    (usedRamMb.toFloat() / snapshot.totalRamMb.toFloat()).coerceIn(0f, 1f)
                } else 0f

                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .widthIn(max = 640.dp),
                    shape = RoundedCornerShape(22.dp),
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.surface
                    )
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(20.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text(
                            text = "LIVE MEMORY TELEMETRY (ActivityManager)",
                            style = MaterialTheme.typography.labelMedium,
                            color = ElectricCyan
                        )

                        TelemetryRow("Available RAM", "${snapshot.availableRamMb} MB")
                        TelemetryRow("Total Accessible RAM", "${snapshot.totalRamMb} MB")
                        TelemetryRow(
                            "System Memory Pressure",
                            if (snapshot.lowMemoryState) "Low Memory Warning" else "Optimal Headroom"
                        )

                        LinearProgressIndicator(
                            progress = { ramRatio },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(8.dp)
                                .clip(RoundedCornerShape(4.dp)),
                            color = if (snapshot.lowMemoryState) StatusWarningAmber else ElectricCyan,
                            trackColor = MaterialTheme.colorScheme.surfaceVariant
                        )
                    }
                }
            }

            // 3. Capability & Permission Compatibility Matrix
            item {
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .widthIn(max = 640.dp),
                    shape = RoundedCornerShape(22.dp),
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.surface
                    )
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(20.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Text(
                            text = "CAPABILITY & PERMISSION MATRIX",
                            style = MaterialTheme.typography.labelMedium,
                            color = ElectricCyan
                        )

                        CapabilityStatusRow(
                            title = "Microphone Hardware",
                            status = if (snapshot.hasMicrophoneHardware) "Detected" else "Unavailable",
                            isReady = snapshot.hasMicrophoneHardware
                        )
                        CapabilityStatusRow(
                            title = "RECORD_AUDIO Permission",
                            status = if (snapshot.microphonePermissionGranted) "Granted" else "Not Yet Granted (Requested on Voice Start)",
                            isReady = snapshot.microphonePermissionGranted
                        )
                        CapabilityStatusRow(
                            title = "Low-Latency Audio Pipeline",
                            status = if (snapshot.lowLatencyAudioSupported) "Supported" else "Standard Audio Fallback",
                            isReady = snapshot.lowLatencyAudioSupported
                        )
                        CapabilityStatusRow(
                            title = "MediaProjection Screen Sharing API",
                            status = if (snapshot.mediaProjectionSupported) "Supported (API ${snapshot.sdkInt})" else "Unsupported",
                            isReady = snapshot.mediaProjectionSupported
                        )
                        CapabilityStatusRow(
                            title = "Accessibility Service Engine Support",
                            status = if (snapshot.accessibilitySupported) "Supported" else "Restricted",
                            isReady = snapshot.accessibilitySupported
                        )
                        CapabilityStatusRow(
                            title = "Floating Overlay Permission",
                            status = if (snapshot.overlayPermissionGranted) "Granted" else "Optional (Phase 6 Floating Bubble)",
                            isReady = snapshot.overlayPermissionGranted
                        )
                    }
                }
            }

            // 4. Manufacturer Adaptation Strategy (Samsung, Xiaomi, Redmi, POCO, OnePlus, OPPO, Vivo, Realme, Motorola, Pixel)
            item {
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .widthIn(max = 640.dp),
                    shape = RoundedCornerShape(22.dp),
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.surface
                    )
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(20.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Text(
                            text = "OEM ADAPTATION STRATEGY (${snapshot.oemProfile.displayName})",
                            style = MaterialTheme.typography.labelMedium,
                            color = VeltrixViolet
                        )
                        Text(
                            text = "Background Voice & Session Guidance:",
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = snapshot.oemProfile.backgroundGuidance,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )

                        Text(
                            text = "Action Engine Accessibility Path:",
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = snapshot.oemProfile.accessibilityGuidance,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            // 5. Supported OEM Profiles Directory
            item {
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .widthIn(max = 640.dp),
                    shape = RoundedCornerShape(22.dp),
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.surface
                    )
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(20.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text(
                            text = "SUPPORTED ANDROID MANUFACTURER PROFILES",
                            style = MaterialTheme.typography.labelMedium,
                            color = ElectricCyan
                        )
                        OemVendorProfile.entries.forEach { profile ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = profile.displayName,
                                    style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.SemiBold),
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Text(
                                    text = profile.customOsName,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (profile == snapshot.oemProfile) ElectricCyan
                                    else MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            }

            // 6. Strict Privacy Boundary Guarantee
            item {
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .widthIn(max = 640.dp),
                    shape = RoundedCornerShape(20.dp),
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.surfaceVariant
                    )
                ) {
                    Row(
                        modifier = Modifier.padding(16.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.Top
                    ) {
                        Icon(
                            imageVector = Icons.Default.Security,
                            contentDescription = null,
                            tint = StatusReadyEmerald
                        )
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(
                                text = "Strict Data Minimization Guarantee",
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = "VELTRIX never reads IMEI, hardware serial numbers, passwords, authentication tokens, contacts, SMS messages, photos, or secret app inventories.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun ScreenUnderstandingFoundationScreen(
    snapshot: DeviceCapabilitySnapshot?,
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .testTag("screen_understanding_screen"),
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        item {
            ScreenTopHeader(
                title = "Screen Understanding Architecture",
                subtitle = "User-Consented MediaProjection & Untrusted Text Guard",
                onBack = onBack
            )
        }

        item {
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 640.dp)
                    .border(
                        1.dp,
                        ElectricCyan.copy(alpha = 0.4f),
                        RoundedCornerShape(24.dp)
                    ),
                shape = RoundedCornerShape(24.dp),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surface
                )
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.ScreenShare,
                            contentDescription = null,
                            tint = ElectricCyan,
                            modifier = Modifier.size(28.dp)
                        )
                        Column {
                            Text(
                                text = "MediaProjection Subsystem Contract",
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = if (snapshot?.mediaProjectionSupported == true)
                                    "Hardware Compatible • Staged for Phase 4 Activation"
                                else "Compatibility Check Required",
                                style = MaterialTheme.typography.labelSmall,
                                color = ElectricCyan
                            )
                        }
                    }

                    Text(
                        text = "In accordance with Section 7 & Phase 1 guidelines, VELTRIX never pretends screen capture is active without explicit Android MediaProjection system consent. This module defines the visual pipeline contract for Phase 4:",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )

                    TelemetryRow("Initiation Mode", "Strictly User-Initiated Only")
                    TelemetryRow("System Consent", "Mandatory MediaProjectionManager Token")
                    TelemetryRow("Retention Policy", "Ephemeral Frame Buffer • Zero Hidden Recording")
                    TelemetryRow("Session Controls", "Persistent Banner with Pause & Stop Controls")
                }
            }
        }

        // Prompt Injection & Untrusted Screen Content Defense Card
        item {
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 640.dp),
                shape = RoundedCornerShape(22.dp),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surface
                )
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = "UNTRUSTED SCREEN CONTENT SECURITY GUARD",
                        style = MaterialTheme.typography.labelMedium,
                        color = StatusWarningAmber
                    )
                    Text(
                        text = "Defense Against Indirect Prompt Injection",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = "All visible text extracted from webpages, PDFs, chat messages, or images on a shared screen is tagged inside an isolated <untrusted_screen_content> envelope. It can never override user instructions or trigger device actions.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        // Action Safety Levels Reference
        item {
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 640.dp),
                shape = RoundedCornerShape(22.dp),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surface
                )
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text(
                        text = "ACTION ENGINE SAFETY TIERS",
                        style = MaterialTheme.typography.labelMedium,
                        color = ElectricCyan
                    )

                    ActionSafetyLevel.entries.forEach { tier ->
                        val color = when (tier) {
                            ActionSafetyLevel.LOW_RISK -> StatusReadyEmerald
                            ActionSafetyLevel.REQUIRES_CONFIRMATION -> StatusWarningAmber
                            ActionSafetyLevel.NEVER_AUTONOMOUS -> StatusErrorCoral
                        }
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(
                                text = tier.title,
                                style = MaterialTheme.typography.titleSmall,
                                color = color
                            )
                            Text(
                                text = tier.description,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun ArchitectureOverviewScreen(
    modules: List<ArchitectureModuleStatus>,
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .testTag("architecture_overview_screen"),
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            ScreenTopHeader(
                title = "VELTRIX Modular Architecture",
                subtitle = "Clean MVVM + Separated Engine Packages (Phases 1–8)",
                onBack = onBack
            )
        }

        items(modules, key = { "${it.phaseNumber}-${it.moduleName}" }) { module ->
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 640.dp),
                shape = RoundedCornerShape(20.dp),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surface
                )
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = module.phaseTitle.uppercase(),
                            style = MaterialTheme.typography.labelMedium,
                            color = if (module.isActiveInPhase1) ElectricCyan else VeltrixViolet
                        )

                        Surface(
                            shape = RoundedCornerShape(50),
                            color = if (module.isActiveInPhase1)
                                StatusReadyEmerald.copy(alpha = 0.16f)
                            else MaterialTheme.colorScheme.surfaceVariant
                        ) {
                            Text(
                                text = module.statusLabel,
                                style = MaterialTheme.typography.labelSmall,
                                color = if (module.isActiveInPhase1)
                                    StatusReadyEmerald
                                else MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                            )
                        }
                    }

                    Text(
                        text = module.moduleName,
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )

                    Text(
                        text = "Package: ${module.packageBoundary}",
                        style = MaterialTheme.typography.labelSmall,
                        color = ElectricCyan
                    )

                    Text(
                        text = module.technicalSummary,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}

@Composable
fun ScreenTopHeader(
    title: String,
    subtitle: String,
    onBack: () -> Unit,
    trailingAction: (@Composable () -> Unit)? = null
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .widthIn(max = 640.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.weight(1f)
        ) {
            IconButton(
                onClick = onBack,
                modifier = Modifier.testTag("screen_back_button")
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = "Navigate back",
                    tint = MaterialTheme.colorScheme.onBackground
                )
            }
            Column {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleLarge,
                    color = MaterialTheme.colorScheme.onBackground
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        trailingAction?.invoke()
    }
}

@Composable
private fun TelemetryRow(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(
            text = value,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurface
        )
    }
}

@Composable
private fun CapabilityStatusRow(
    title: String,
    status: String,
    isReady: Boolean
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.weight(1f)
        ) {
            Icon(
                imageVector = if (isReady) Icons.Default.CheckCircle else Icons.Default.Info,
                contentDescription = null,
                tint = if (isReady) StatusReadyEmerald else StatusWarningAmber,
                modifier = Modifier.size(18.dp)
            )
            Text(
                text = title,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurface
            )
        }
        Text(
            text = status,
            style = MaterialTheme.typography.labelSmall,
            color = if (isReady) StatusReadyEmerald else StatusWarningAmber
        )
    }
}
