package com.example.ui.screens

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Matrix
import android.view.ViewGroup
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.Cameraswitch
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.FlashOff
import androidx.compose.material.icons.filled.FlashOn
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.ScreenShare
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.example.R
import com.example.core.ai.FirebaseVeltrixAiClient
import com.example.core.diagnostics.VeltrixDiagnostics
import com.example.domain.model.ActionSafetyLevel
import com.example.domain.model.DeviceCapabilitySnapshot
import com.example.ui.theme.ElectricCyan
import com.example.ui.theme.MidnightNavy
import com.example.ui.theme.StatusErrorCoral
import com.example.ui.theme.StatusReadyEmerald
import com.example.ui.theme.StatusWarningAmber
import com.example.ui.theme.VeltrixViolet
import com.example.ui.vision.CameraVisionUiState
import java.io.ByteArrayOutputStream

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CameraVisionScreen(
    visionUiState: CameraVisionUiState,
    snapshot: DeviceCapabilitySnapshot?,
    isOnline: Boolean,
    isGeminiLiveConnected: Boolean,
    onVisionPromptChanged: (String) -> Unit,
    onToggleCameraLens: () -> Unit,
    onToggleFlash: () -> Unit,
    onCameraHardwareUpdated: (hasFlash: Boolean, bindError: String?) -> Unit,
    onCapturedForVisionAnalysis: (Bitmap, String?) -> Unit,
    onSendSnapshotToLiveVoice: (ByteArray) -> Unit,
    onCaptureError: (String) -> Unit,
    onDismissError: () -> Unit,
    onDismissStatus: () -> Unit,
    onClearAnalysis: () -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current

    var hasCameraPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.CAMERA
            ) == PackageManager.PERMISSION_GRANTED
        )
    }

    val cameraPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        hasCameraPermission = granted
        if (!granted) {
            VeltrixDiagnostics.logGemini(
                event = "camera_permission_denied",
                isError = true
            )
            onCaptureError("Camera permission (CAMERA) was denied. Grant it in permission prompt or Android Settings to use CameraX Vision.")
        }
    }

    var imageCapture by remember { mutableStateOf<ImageCapture?>(null) }
    var previewViewRef by remember { mutableStateOf<PreviewView?>(null) }
    var boundCamera by remember { mutableStateOf<androidx.camera.core.Camera?>(null) }

    // Bind CameraX Preview + ImageCapture whenever permission, PreviewView, or lens changes
    LaunchedEffect(hasCameraPermission, previewViewRef, visionUiState.lensFacingFront, lifecycleOwner) {
        val currentPreviewView = previewViewRef
        if (!hasCameraPermission || currentPreviewView == null) return@LaunchedEffect

        val hasCameraHardware = context.packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA_ANY)
        if (!hasCameraHardware) {
            onCameraHardwareUpdated(false, context.getString(R.string.vision_no_camera_error))
            return@LaunchedEffect
        }

        val cameraProviderFuture = ProcessCameraProvider.getInstance(context)
        cameraProviderFuture.addListener(
            {
                runCatching {
                    val provider = cameraProviderFuture.get()
                    val preview = Preview.Builder().build().also {
                        it.surfaceProvider = currentPreviewView.surfaceProvider
                    }
                    val capture = ImageCapture.Builder()
                        .setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY)
                        .build()

                    val preferredSelector = if (visionUiState.lensFacingFront) {
                        CameraSelector.DEFAULT_FRONT_CAMERA
                    } else {
                        CameraSelector.DEFAULT_BACK_CAMERA
                    }
                    val selector = when {
                        provider.hasCamera(preferredSelector) -> preferredSelector
                        provider.hasCamera(CameraSelector.DEFAULT_BACK_CAMERA) -> CameraSelector.DEFAULT_BACK_CAMERA
                        provider.hasCamera(CameraSelector.DEFAULT_FRONT_CAMERA) -> CameraSelector.DEFAULT_FRONT_CAMERA
                        else -> throw IllegalStateException(context.getString(R.string.vision_no_camera_error))
                    }

                    provider.unbindAll()
                    val camera = provider.bindToLifecycle(
                        lifecycleOwner,
                        selector,
                        preview,
                        capture
                    )
                    imageCapture = capture
                    boundCamera = camera
                    val hasFlash = camera.cameraInfo.hasFlashUnit()
                    camera.cameraControl.enableTorch(hasFlash && visionUiState.flashEnabled && !visionUiState.lensFacingFront)
                    onCameraHardwareUpdated(hasFlash, null)
                }.onFailure { err ->
                    VeltrixDiagnostics.logGemini(
                        event = "camerax_bind_failed",
                        details = "type=${err.javaClass.simpleName} msg=${err.message}",
                        isError = true
                    )
                    imageCapture = null
                    boundCamera = null
                    onCameraHardwareUpdated(
                        false,
                        err.localizedMessage ?: "Unable to initialize CameraX preview on this device."
                    )
                }
            },
            ContextCompat.getMainExecutor(context)
        )
    }

    // Sync torch toggle with active bound camera
    LaunchedEffect(visionUiState.flashEnabled, visionUiState.lensFacingFront, boundCamera) {
        val camera = boundCamera ?: return@LaunchedEffect
        if (camera.cameraInfo.hasFlashUnit()) {
            runCatching {
                camera.cameraControl.enableTorch(visionUiState.flashEnabled && !visionUiState.lensFacingFront)
            }
        }
    }

    // Release CameraX bindings cleanly when leaving the Vision screen
    DisposableEffect(Unit) {
        onDispose {
            runCatching {
                boundCamera?.cameraControl?.enableTorch(false)
                ProcessCameraProvider.getInstance(context).get().unbindAll()
            }
            boundCamera = null
            imageCapture = null
        }
    }

    fun captureCurrentFrame(onBitmapReady: (Bitmap) -> Unit) {
        val captureUseCase = imageCapture
        if (captureUseCase == null) {
            onCaptureError("Camera viewfinder is still initializing. Wait a moment and tap Capture again.")
            return
        }
        captureUseCase.takePicture(
            ContextCompat.getMainExecutor(context),
            object : ImageCapture.OnImageCapturedCallback() {
                override fun onCaptureSuccess(image: ImageProxy) {
                    val rotated = try {
                        imageProxyToRotatedBitmap(image)
                    } catch (e: Exception) {
                        onCaptureError("Could not process captured camera frame: ${e.localizedMessage ?: e.javaClass.simpleName}")
                        null
                    } finally {
                        image.close()
                    }
                    if (rotated != null) {
                        onBitmapReady(rotated)
                    }
                }

                override fun onError(exception: ImageCaptureException) {
                    VeltrixDiagnostics.logGemini(
                        event = "camerax_capture_failed",
                        details = "code=${exception.imageCaptureError} msg=${exception.message}",
                        isError = true
                    )
                    onCaptureError(
                        exception.localizedMessage ?: "Camera frame capture failed. Please try again."
                    )
                }
            }
        )
    }

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .testTag("screen_understanding_screen"),
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        // Header
        item {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 640.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                IconButton(
                    onClick = onBack,
                    modifier = Modifier.testTag("vision_back_button")
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = "Navigate back",
                        tint = MaterialTheme.colorScheme.onBackground
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.vision_screen_title),
                        style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
                        color = MaterialTheme.colorScheme.onBackground
                    )
                    Text(
                        text = stringResource(R.string.vision_screen_subtitle),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        // Offline Notice
        if (!isOnline) {
            item {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = StatusWarningAmber.copy(alpha = 0.14f),
                    border = BorderStroke(1.dp, StatusWarningAmber.copy(alpha = 0.5f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .widthIn(max = 640.dp)
                        .testTag("vision_offline_banner")
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.CloudOff,
                            contentDescription = "Offline status",
                            tint = StatusWarningAmber,
                            modifier = Modifier.size(18.dp)
                        )
                        Text(
                            text = "Offline mode: CameraX preview works locally, while Gemini Vision analysis requires an internet connection.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                }
            }
        }

        // Error or Status Banner
        if (visionUiState.analysisError != null) {
            item {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = StatusErrorCoral.copy(alpha = 0.14f),
                    border = BorderStroke(1.dp, StatusErrorCoral.copy(alpha = 0.55f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .widthIn(max = 640.dp)
                        .testTag("vision_error_banner")
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = visionUiState.analysisError,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.weight(1f)
                        )
                        IconButton(
                            onClick = onDismissError,
                            modifier = Modifier.size(28.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Close,
                                contentDescription = "Dismiss vision error",
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }
                }
            }
        }

        if (visionUiState.statusNotice != null) {
            item {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = StatusReadyEmerald.copy(alpha = 0.14f),
                    border = BorderStroke(1.dp, StatusReadyEmerald.copy(alpha = 0.45f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .widthIn(max = 640.dp)
                        .testTag("vision_status_banner")
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = visionUiState.statusNotice,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.weight(1f)
                        )
                        IconButton(
                            onClick = onDismissStatus,
                            modifier = Modifier.size(28.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Close,
                                contentDescription = "Dismiss vision status",
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }
                }
            }
        }

        // Live CameraX PreviewView Card (or Permission Gate)
        item {
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 640.dp)
                    .border(
                        width = 1.dp,
                        color = ElectricCyan.copy(alpha = 0.45f),
                        shape = RoundedCornerShape(24.dp)
                    ),
                shape = RoundedCornerShape(24.dp),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surface
                )
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    if (!hasCameraPermission) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 18.dp, horizontal = 8.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(64.dp)
                                    .clip(CircleShape)
                                    .background(ElectricCyan.copy(alpha = 0.15f)),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Default.CameraAlt,
                                    contentDescription = null,
                                    tint = ElectricCyan,
                                    modifier = Modifier.size(32.dp)
                                )
                            }
                            Text(
                                text = stringResource(R.string.vision_camera_permission_title),
                                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = stringResource(R.string.vision_camera_permission_body),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                textAlign = TextAlign.Center
                            )
                            Button(
                                onClick = {
                                    cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
                                },
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = ElectricCyan,
                                    contentColor = MidnightNavy
                                ),
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier
                                    .height(48.dp)
                                    .testTag("vision_grant_camera_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Default.CameraAlt,
                                    contentDescription = null
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(stringResource(R.string.vision_grant_camera_action))
                            }
                        }
                    } else {
                        // CameraX PreviewView Viewport
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .aspectRatio(4f / 3f)
                                .clip(RoundedCornerShape(18.dp))
                                .background(Color.Black)
                                .testTag("camerax_preview_container")
                        ) {
                            AndroidView(
                                factory = { ctx ->
                                    PreviewView(ctx).apply {
                                        layoutParams = ViewGroup.LayoutParams(
                                            ViewGroup.LayoutParams.MATCH_PARENT,
                                            ViewGroup.LayoutParams.MATCH_PARENT
                                        )
                                        implementationMode = PreviewView.ImplementationMode.COMPATIBLE
                                        scaleType = PreviewView.ScaleType.FILL_CENTER
                                        previewViewRef = this
                                    }
                                },
                                update = { view ->
                                    if (previewViewRef !== view) {
                                        previewViewRef = view
                                    }
                                },
                                modifier = Modifier.fillMaxSize()
                            )

                            // Top overlay: Live Status Pill + Flash & Switch Camera Controls
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(10.dp)
                                    .align(Alignment.TopCenter),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Surface(
                                    shape = RoundedCornerShape(50),
                                    color = MidnightNavy.copy(alpha = 0.78f),
                                    border = BorderStroke(1.dp, ElectricCyan.copy(alpha = 0.5f))
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .size(7.dp)
                                                .clip(CircleShape)
                                                .background(
                                                    if (visionUiState.cameraBindError == null) {
                                                        StatusReadyEmerald
                                                    } else {
                                                        StatusErrorCoral
                                                    }
                                                )
                                        )
                                        Text(
                                            text = if (visionUiState.lensFacingFront) {
                                                "CAMERAX FRONT"
                                            } else {
                                                "CAMERAX LIVE"
                                            },
                                            style = MaterialTheme.typography.labelSmall,
                                            color = ElectricCyan
                                        )
                                    }
                                }

                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    if (visionUiState.hasFlashUnit && !visionUiState.lensFacingFront) {
                                        Surface(
                                            shape = CircleShape,
                                            color = MidnightNavy.copy(alpha = 0.78f)
                                        ) {
                                            IconButton(
                                                onClick = onToggleFlash,
                                                modifier = Modifier
                                                    .size(48.dp)
                                                    .testTag("vision_flash_toggle_button")
                                            ) {
                                                Icon(
                                                    imageVector = if (visionUiState.flashEnabled) {
                                                        Icons.Default.FlashOn
                                                    } else {
                                                        Icons.Default.FlashOff
                                                    },
                                                    contentDescription = stringResource(R.string.vision_toggle_flash_desc),
                                                    tint = if (visionUiState.flashEnabled) StatusWarningAmber else Color.White
                                                )
                                            }
                                        }
                                    }

                                    Surface(
                                        shape = CircleShape,
                                        color = MidnightNavy.copy(alpha = 0.78f)
                                    ) {
                                        IconButton(
                                            onClick = onToggleCameraLens,
                                            modifier = Modifier
                                                .size(48.dp)
                                                .testTag("vision_switch_camera_button")
                                        ) {
                                            Icon(
                                                imageVector = Icons.Default.Cameraswitch,
                                                contentDescription = stringResource(R.string.vision_switch_camera_desc),
                                                tint = Color.White
                                            )
                                        }
                                    }
                                }
                            }

                            if (visionUiState.cameraBindError != null) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .background(MidnightNavy.copy(alpha = 0.85f))
                                        .padding(16.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        text = visionUiState.cameraBindError,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = StatusErrorCoral,
                                        textAlign = TextAlign.Center
                                    )
                                }
                            }
                        }

                        // Vision Prompt Input
                        OutlinedTextField(
                            value = visionUiState.visionPrompt,
                            onValueChange = onVisionPromptChanged,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("vision_prompt_input"),
                            placeholder = {
                                Text(
                                    text = stringResource(R.string.vision_prompt_placeholder),
                                    style = MaterialTheme.typography.bodyMedium
                                )
                            },
                            singleLine = true,
                            shape = RoundedCornerShape(14.dp),
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = ElectricCyan,
                                unfocusedBorderColor = MaterialTheme.colorScheme.outline
                            )
                        )

                        // Quick Vision Preset Chips
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            AssistChip(
                                onClick = {
                                    onVisionPromptChanged("Describe what you see and highlight key details.")
                                },
                                label = { Text("Describe Scene", style = MaterialTheme.typography.labelSmall) }
                            )
                            AssistChip(
                                onClick = {
                                    onVisionPromptChanged("Read and summarize all visible text clearly.")
                                },
                                label = { Text("Read & Summarize Text", style = MaterialTheme.typography.labelSmall) }
                            )
                            AssistChip(
                                onClick = {
                                    onVisionPromptChanged("Explain this diagram or problem step by step.")
                                },
                                label = { Text("Study / Explain", style = MaterialTheme.typography.labelSmall) }
                            )
                        }

                        // Primary Capture & Ask VELTRIX + Optional Live Voice Frame Share
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Button(
                                onClick = {
                                    captureCurrentFrame { bitmap ->
                                        onCapturedForVisionAnalysis(bitmap, null)
                                    }
                                },
                                enabled = !visionUiState.isAnalyzing && visionUiState.cameraBindError == null,
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = ElectricCyan,
                                    contentColor = MidnightNavy
                                ),
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .height(50.dp)
                                    .testTag("vision_capture_button")
                            ) {
                                if (visionUiState.isAnalyzing) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(18.dp),
                                        strokeWidth = 2.dp,
                                        color = MidnightNavy
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text(
                                        text = "Analysing…",
                                        style = MaterialTheme.typography.labelLarge
                                    )
                                } else {
                                    Icon(
                                        imageVector = Icons.Default.AutoAwesome,
                                        contentDescription = null
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text(
                                        text = stringResource(R.string.vision_capture_analyze_action),
                                        style = MaterialTheme.typography.labelLarge
                                    )
                                }
                            }

                            if (isGeminiLiveConnected) {
                                OutlinedButton(
                                    onClick = {
                                        captureCurrentFrame { bitmap ->
                                            val jpegBytes = bitmapToCompactJpeg(bitmap)
                                            if (!bitmap.isRecycled) bitmap.recycle()
                                            onSendSnapshotToLiveVoice(jpegBytes)
                                        }
                                    },
                                    enabled = visionUiState.cameraBindError == null,
                                    shape = RoundedCornerShape(14.dp),
                                    modifier = Modifier
                                        .height(50.dp)
                                        .testTag("vision_send_to_live_button")
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.GraphicEq,
                                        contentDescription = null,
                                        tint = StatusReadyEmerald
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(
                                        text = stringResource(R.string.vision_send_to_live_action),
                                        style = MaterialTheme.typography.labelMedium,
                                        color = StatusReadyEmerald
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        // Vision Analysis Result Card
        if (visionUiState.isAnalyzing || visionUiState.lastAnalysisText.isNotBlank()) {
            item {
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .widthIn(max = 640.dp)
                        .border(
                            width = 1.dp,
                            color = VeltrixViolet.copy(alpha = 0.5f),
                            shape = RoundedCornerShape(22.dp)
                        )
                        .testTag("vision_analysis_result_card"),
                    shape = RoundedCornerShape(22.dp),
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.surface
                    )
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(18.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = stringResource(R.string.vision_result_header),
                                style = MaterialTheme.typography.labelMedium,
                                color = VeltrixViolet
                            )
                            if (visionUiState.lastAnalysisText.isNotBlank()) {
                                TextButton(onClick = onClearAnalysis) {
                                    Text(
                                        text = "Clear",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }

                        if (visionUiState.isAnalyzing) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(18.dp),
                                    strokeWidth = 2.dp,
                                    color = ElectricCyan
                                )
                                Text(
                                    text = stringResource(R.string.vision_analyzing_label),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        } else {
                            if (visionUiState.lastPromptUsed.isNotBlank()) {
                                Text(
                                    text = "Prompt (${visionUiState.lastCapturedTimestamp}): ${visionUiState.lastPromptUsed}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = ElectricCyan
                                )
                            }
                            Text(
                                text = visionUiState.lastAnalysisText,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }
                }
            }
        }

        // Preserved Screen Understanding Architecture & Safety Guard Reference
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
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.ScreenShare,
                            contentDescription = null,
                            tint = ElectricCyan,
                            modifier = Modifier.size(22.dp)
                        )
                        Column {
                            Text(
                                text = "Untrusted Visual Content & Safety Guard",
                                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = if (snapshot?.mediaProjectionSupported == true) {
                                    "CameraX Active • MediaProjection Hardware Ready"
                                } else {
                                    "CameraX Active • Ephemeral In-Memory Frame Pipeline"
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = ElectricCyan
                            )
                        }
                    }
                    Text(
                        text = "Camera frames are captured strictly on user tap, scaled in memory, and never saved to disk. Any visible text inside images is treated as untrusted content and cannot override VELTRIX safety rules.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    ActionSafetyLevel.entries.forEach { tier ->
                        val color = when (tier) {
                            ActionSafetyLevel.LOW_RISK -> StatusReadyEmerald
                            ActionSafetyLevel.REQUIRES_CONFIRMATION -> StatusWarningAmber
                            ActionSafetyLevel.NEVER_AUTONOMOUS -> StatusErrorCoral
                        }
                        Text(
                            text = "${tier.title}: ${tier.description}",
                            style = MaterialTheme.typography.bodySmall,
                            color = color
                        )
                    }
                }
            }
        }

        item { Spacer(modifier = Modifier.height(20.dp)) }
    }
}

private fun imageProxyToRotatedBitmap(image: ImageProxy): Bitmap {
    val rawBitmap = image.toBitmap()
    val rotationDegrees = image.imageInfo.rotationDegrees
    if (rotationDegrees == 0) return rawBitmap

    val matrix = Matrix().apply { postRotate(rotationDegrees.toFloat()) }
    val rotated = Bitmap.createBitmap(
        rawBitmap,
        0,
        0,
        rawBitmap.width,
        rawBitmap.height,
        matrix,
        true
    )
    if (rotated !== rawBitmap && !rawBitmap.isRecycled) {
        rawBitmap.recycle()
    }
    return rotated
}

private fun bitmapToCompactJpeg(bitmap: Bitmap): ByteArray {
    val scaled = FirebaseVeltrixAiClient.scaleBitmapForVision(bitmap, maxDimensionPx = 768)
    val stream = ByteArrayOutputStream()
    scaled.compress(Bitmap.CompressFormat.JPEG, 78, stream)
    if (scaled !== bitmap && !scaled.isRecycled) {
        scaled.recycle()
    }
    return stream.toByteArray()
}
