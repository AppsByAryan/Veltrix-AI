package com.example.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.AccountCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Email
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Psychology
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.domain.model.EmailAuthMode
import com.example.ui.auth.EmailAuthUiState
import com.example.ui.components.VeltrixGeometricLogo
import com.example.ui.theme.ElectricCyan
import com.example.ui.theme.MidnightNavy
import com.example.ui.theme.StatusErrorCoral
import com.example.ui.theme.StatusReadyEmerald
import com.example.ui.theme.VeltrixViolet

/**
 * Primary Supabase Authentication screen for VELTRIX supporting:
 * - Passwordless Email OTP (default)
 * - Email/Password Login & Registration
 * - Password Reset
 * - Google OAuth (PKCE via Supabase Auth)
 */
@Composable
fun EmailAuthScreen(
    uiState: EmailAuthUiState,
    globalAuthError: String? = null,
    globalAuthInfo: String? = null,
    onEmailChanged: (String) -> Unit,
    onSendOtp: () -> Unit,
    onDismissMessages: () -> Unit,
    onSelectAuthMode: (EmailAuthMode) -> Unit = {},
    onFullNameChanged: (String) -> Unit = {},
    onPasswordChanged: (String) -> Unit = {},
    onConfirmPasswordChanged: (String) -> Unit = {},
    onSignInWithPassword: () -> Unit = {},
    onRegisterWithPassword: () -> Unit = {},
    onSendPasswordReset: () -> Unit = {},
    onContinueWithGoogle: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val effectiveError = uiState.errorMessage ?: globalAuthError
    val effectiveInfo = if (effectiveError == null) uiState.infoMessage ?: globalAuthInfo else null
    var passwordVisible by rememberSaveable { mutableStateOf(false) }

    Surface(
        modifier = modifier
            .fillMaxSize()
            .testTag("email_auth_screen"),
        color = MaterialTheme.colorScheme.background
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .drawBehind {
                    drawCircle(
                        brush = Brush.radialGradient(
                            colors = listOf(
                                ElectricCyan.copy(alpha = 0.14f),
                                Color.Transparent
                            ),
                            center = Offset(size.width * 0.18f, size.height * 0.12f),
                            radius = size.maxDimension * 0.55f
                        )
                    )
                    drawCircle(
                        brush = Brush.radialGradient(
                            colors = listOf(
                                VeltrixViolet.copy(alpha = 0.16f),
                                Color.Transparent
                            ),
                            center = Offset(size.width * 0.88f, size.height * 0.82f),
                            radius = size.maxDimension * 0.52f
                        )
                    )
                }
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .windowInsetsPadding(WindowInsets.safeDrawing)
                    .imePadding()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 24.dp, vertical = 20.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                // Brand Lockup
                VeltrixGeometricLogo(size = 72.dp, showOuterHalo = true)

                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text(
                        text = stringResource(R.string.email_auth_heading),
                        style = MaterialTheme.typography.headlineMedium.copy(
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 0.5.sp
                        ),
                        color = MaterialTheme.colorScheme.onBackground,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.testTag("email_auth_heading")
                    )
                    Text(
                        text = stringResource(R.string.email_auth_subtitle),
                        style = MaterialTheme.typography.bodyLarge,
                        color = ElectricCyan,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.testTag("email_auth_subtitle")
                    )
                }

                // Futuristic Hero Accent Banner
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .widthIn(max = 560.dp)
                        .height(104.dp),
                    shape = RoundedCornerShape(24.dp),
                    elevation = CardDefaults.cardElevation(defaultElevation = 4.dp)
                ) {
                    Box(modifier = Modifier.fillMaxSize()) {
                        Image(
                            painter = painterResource(id = R.drawable.img_veltrix_hero_mesh_1795710116858),
                            contentDescription = "VELTRIX Neural Security Mesh",
                            modifier = Modifier.fillMaxSize(),
                            contentScale = ContentScale.Crop
                        )
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(
                                    Brush.verticalGradient(
                                        colors = listOf(
                                            MidnightNavy.copy(alpha = 0.22f),
                                            MidnightNavy.copy(alpha = 0.90f)
                                        )
                                    )
                                )
                                .padding(18.dp),
                            contentAlignment = Alignment.BottomStart
                        ) {
                            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(
                                    text = stringResource(R.string.email_auth_security_badge),
                                    style = MaterialTheme.typography.labelSmall.copy(
                                        letterSpacing = 1.2.sp,
                                        fontWeight = FontWeight.SemiBold
                                    ),
                                    color = ElectricCyan
                                )
                                Text(
                                    text = stringResource(R.string.brand_tagline),
                                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                                    color = Color(0xFFF4F7FF)
                                )
                            }
                        }
                    }
                }

                // Error / Info Banners
                AnimatedVisibility(visible = effectiveError != null) {
                    effectiveError?.let { errorMsg ->
                        EmailAuthFeedbackBanner(
                            message = errorMsg,
                            isError = true,
                            onDismiss = onDismissMessages,
                            modifier = Modifier
                                .fillMaxWidth()
                                .widthIn(max = 560.dp)
                                .testTag("email_auth_error_banner")
                        )
                    }
                }

                AnimatedVisibility(visible = effectiveInfo != null) {
                    effectiveInfo?.let { infoMsg ->
                        EmailAuthFeedbackBanner(
                            message = infoMsg,
                            isError = false,
                            onDismiss = onDismissMessages,
                            modifier = Modifier
                                .fillMaxWidth()
                                .widthIn(max = 560.dp)
                                .testTag("email_auth_info_banner")
                        )
                    }
                }

                // Main Auth Card
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .widthIn(max = 560.dp)
                        .border(
                            width = 1.dp,
                            brush = Brush.linearGradient(
                                colors = listOf(
                                    ElectricCyan.copy(alpha = 0.55f),
                                    VeltrixViolet.copy(alpha = 0.50f)
                                )
                            ),
                            shape = RoundedCornerShape(26.dp)
                        ),
                    shape = RoundedCornerShape(26.dp),
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.surface
                    )
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(22.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        // Auth Mode Selector (Email OTP | Password | Register)
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            AuthModeChip(
                                label = stringResource(R.string.auth_mode_otp_label),
                                selected = uiState.authMode == EmailAuthMode.EMAIL_OTP,
                                enabled = !uiState.isBusy,
                                onClick = { onSelectAuthMode(EmailAuthMode.EMAIL_OTP) },
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("auth_mode_otp_chip")
                            )
                            AuthModeChip(
                                label = stringResource(R.string.auth_mode_password_label),
                                selected = uiState.authMode == EmailAuthMode.PASSWORD_SIGN_IN ||
                                    uiState.authMode == EmailAuthMode.PASSWORD_RESET,
                                enabled = !uiState.isBusy,
                                onClick = { onSelectAuthMode(EmailAuthMode.PASSWORD_SIGN_IN) },
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("auth_mode_password_chip")
                            )
                            AuthModeChip(
                                label = stringResource(R.string.auth_mode_register_label),
                                selected = uiState.authMode == EmailAuthMode.PASSWORD_REGISTER,
                                enabled = !uiState.isBusy,
                                onClick = { onSelectAuthMode(EmailAuthMode.PASSWORD_REGISTER) },
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("auth_mode_register_chip")
                            )
                        }

                        // Optional Display Name for Registration
                        if (uiState.authMode == EmailAuthMode.PASSWORD_REGISTER) {
                            OutlinedTextField(
                                value = uiState.fullName,
                                onValueChange = onFullNameChanged,
                                label = { Text(stringResource(R.string.auth_full_name_label)) },
                                leadingIcon = {
                                    Icon(
                                        imageVector = Icons.Default.Person,
                                        contentDescription = null,
                                        tint = ElectricCyan
                                    )
                                },
                                singleLine = true,
                                enabled = !uiState.isBusy,
                                keyboardOptions = KeyboardOptions(
                                    keyboardType = KeyboardType.Text,
                                    imeAction = ImeAction.Next
                                ),
                                shape = RoundedCornerShape(16.dp),
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedBorderColor = ElectricCyan,
                                    unfocusedBorderColor = MaterialTheme.colorScheme.outline,
                                    focusedLabelColor = ElectricCyan,
                                    cursorColor = ElectricCyan
                                ),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("full_name_auth_input")
                            )
                        }

                        // Email Input Field
                        OutlinedTextField(
                            value = uiState.email,
                            onValueChange = onEmailChanged,
                            label = { Text(stringResource(R.string.email_auth_field_label)) },
                            placeholder = { Text(stringResource(R.string.email_auth_field_placeholder)) },
                            leadingIcon = {
                                Icon(
                                    imageVector = Icons.Default.Email,
                                    contentDescription = null,
                                    tint = ElectricCyan
                                )
                            },
                            isError = uiState.emailValidationError != null,
                            supportingText = uiState.emailValidationError?.let { err ->
                                {
                                    Text(
                                        text = err,
                                        color = StatusErrorCoral,
                                        modifier = Modifier.testTag("email_validation_error")
                                    )
                                }
                            },
                            singleLine = true,
                            enabled = !uiState.isBusy,
                            keyboardOptions = KeyboardOptions(
                                keyboardType = KeyboardType.Email,
                                imeAction = when (uiState.authMode) {
                                    EmailAuthMode.EMAIL_OTP, EmailAuthMode.PASSWORD_RESET -> ImeAction.Done
                                    EmailAuthMode.PASSWORD_SIGN_IN, EmailAuthMode.PASSWORD_REGISTER -> ImeAction.Next
                                }
                            ),
                            keyboardActions = KeyboardActions(
                                onDone = {
                                    when (uiState.authMode) {
                                        EmailAuthMode.EMAIL_OTP -> onSendOtp()
                                        EmailAuthMode.PASSWORD_RESET -> onSendPasswordReset()
                                        else -> Unit
                                    }
                                }
                            ),
                            shape = RoundedCornerShape(16.dp),
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = ElectricCyan,
                                unfocusedBorderColor = MaterialTheme.colorScheme.outline,
                                errorBorderColor = StatusErrorCoral,
                                focusedLabelColor = ElectricCyan,
                                cursorColor = ElectricCyan
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("email_auth_input")
                        )

                        // Password Field (Sign-In & Register modes)
                        if (uiState.authMode == EmailAuthMode.PASSWORD_SIGN_IN ||
                            uiState.authMode == EmailAuthMode.PASSWORD_REGISTER
                        ) {
                            OutlinedTextField(
                                value = uiState.password,
                                onValueChange = onPasswordChanged,
                                label = { Text(stringResource(R.string.auth_password_label)) },
                                leadingIcon = {
                                    Icon(
                                        imageVector = Icons.Default.Lock,
                                        contentDescription = null,
                                        tint = ElectricCyan
                                    )
                                },
                                trailingIcon = {
                                    IconButton(onClick = { passwordVisible = !passwordVisible }) {
                                        Icon(
                                            imageVector = if (passwordVisible) {
                                                Icons.Default.VisibilityOff
                                            } else {
                                                Icons.Default.Visibility
                                            },
                                            contentDescription = if (passwordVisible) {
                                                "Hide password"
                                            } else {
                                                "Show password"
                                            }
                                        )
                                    }
                                },
                                visualTransformation = if (passwordVisible) {
                                    VisualTransformation.None
                                } else {
                                    PasswordVisualTransformation()
                                },
                                isError = uiState.passwordValidationError != null,
                                supportingText = uiState.passwordValidationError?.let { err ->
                                    {
                                        Text(
                                            text = err,
                                            color = StatusErrorCoral,
                                            modifier = Modifier.testTag("password_validation_error")
                                        )
                                    }
                                },
                                singleLine = true,
                                enabled = !uiState.isBusy,
                                keyboardOptions = KeyboardOptions(
                                    keyboardType = KeyboardType.Password,
                                    imeAction = if (uiState.authMode == EmailAuthMode.PASSWORD_REGISTER) {
                                        ImeAction.Next
                                    } else {
                                        ImeAction.Done
                                    }
                                ),
                                keyboardActions = KeyboardActions(
                                    onDone = {
                                        if (uiState.authMode == EmailAuthMode.PASSWORD_SIGN_IN) {
                                            onSignInWithPassword()
                                        }
                                    }
                                ),
                                shape = RoundedCornerShape(16.dp),
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedBorderColor = ElectricCyan,
                                    unfocusedBorderColor = MaterialTheme.colorScheme.outline,
                                    errorBorderColor = StatusErrorCoral,
                                    focusedLabelColor = ElectricCyan,
                                    cursorColor = ElectricCyan
                                ),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("password_auth_input")
                            )
                        }

                        // Confirm Password Field (Register mode)
                        if (uiState.authMode == EmailAuthMode.PASSWORD_REGISTER) {
                            OutlinedTextField(
                                value = uiState.confirmPassword,
                                onValueChange = onConfirmPasswordChanged,
                                label = { Text(stringResource(R.string.auth_confirm_password_label)) },
                                leadingIcon = {
                                    Icon(
                                        imageVector = Icons.Default.Lock,
                                        contentDescription = null,
                                        tint = VeltrixViolet
                                    )
                                },
                                visualTransformation = if (passwordVisible) {
                                    VisualTransformation.None
                                } else {
                                    PasswordVisualTransformation()
                                },
                                singleLine = true,
                                enabled = !uiState.isBusy,
                                keyboardOptions = KeyboardOptions(
                                    keyboardType = KeyboardType.Password,
                                    imeAction = ImeAction.Done
                                ),
                                keyboardActions = KeyboardActions(
                                    onDone = { onRegisterWithPassword() }
                                ),
                                shape = RoundedCornerShape(16.dp),
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedBorderColor = ElectricCyan,
                                    unfocusedBorderColor = MaterialTheme.colorScheme.outline,
                                    focusedLabelColor = ElectricCyan,
                                    cursorColor = ElectricCyan
                                ),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("confirm_password_auth_input")
                            )
                        }

                        // Primary Action Button per Mode
                        when (uiState.authMode) {
                            EmailAuthMode.EMAIL_OTP -> {
                                Button(
                                    onClick = onSendOtp,
                                    enabled = uiState.canSendOtp,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(56.dp)
                                        .testTag("send_otp_button"),
                                    shape = RoundedCornerShape(16.dp),
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = ElectricCyan,
                                        contentColor = MidnightNavy,
                                        disabledContainerColor = ElectricCyan.copy(alpha = 0.35f),
                                        disabledContentColor = MidnightNavy.copy(alpha = 0.7f)
                                    )
                                ) {
                                    if (uiState.isSendingOtp) {
                                        CircularProgressIndicator(
                                            modifier = Modifier
                                                .size(22.dp)
                                                .testTag("send_otp_loading"),
                                            color = MidnightNavy,
                                            strokeWidth = 2.5.dp
                                        )
                                        Spacer(modifier = Modifier.width(12.dp))
                                        Text(
                                            text = stringResource(R.string.email_auth_sending_otp),
                                            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold)
                                        )
                                    } else {
                                        Text(
                                            text = stringResource(R.string.email_auth_send_otp),
                                            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold)
                                        )
                                        Spacer(modifier = Modifier.width(8.dp))
                                        Icon(
                                            imageVector = Icons.AutoMirrored.Filled.ArrowForward,
                                            contentDescription = null,
                                            modifier = Modifier.size(20.dp)
                                        )
                                    }
                                }
                            }

                            EmailAuthMode.PASSWORD_SIGN_IN -> {
                                Button(
                                    onClick = onSignInWithPassword,
                                    enabled = uiState.canSubmitPasswordSignIn,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(56.dp)
                                        .testTag("password_sign_in_button"),
                                    shape = RoundedCornerShape(16.dp),
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = ElectricCyan,
                                        contentColor = MidnightNavy,
                                        disabledContainerColor = ElectricCyan.copy(alpha = 0.35f),
                                        disabledContentColor = MidnightNavy.copy(alpha = 0.7f)
                                    )
                                ) {
                                    if (uiState.isAuthenticatingPassword) {
                                        CircularProgressIndicator(
                                            modifier = Modifier.size(22.dp),
                                            color = MidnightNavy,
                                            strokeWidth = 2.5.dp
                                        )
                                        Spacer(modifier = Modifier.width(12.dp))
                                        Text(
                                            text = stringResource(R.string.auth_signing_in),
                                            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold)
                                        )
                                    } else {
                                        Text(
                                            text = stringResource(R.string.auth_password_sign_in_button),
                                            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold)
                                        )
                                    }
                                }

                                Box(
                                    modifier = Modifier.fillMaxWidth(),
                                    contentAlignment = Alignment.CenterEnd
                                ) {
                                    TextButton(
                                        onClick = { onSelectAuthMode(EmailAuthMode.PASSWORD_RESET) },
                                        enabled = !uiState.isBusy,
                                        modifier = Modifier.testTag("forgot_password_button")
                                    ) {
                                        Text(
                                            text = stringResource(R.string.auth_forgot_password),
                                            color = ElectricCyan
                                        )
                                    }
                                }
                            }

                            EmailAuthMode.PASSWORD_REGISTER -> {
                                Button(
                                    onClick = onRegisterWithPassword,
                                    enabled = uiState.canSubmitPasswordRegister,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(56.dp)
                                        .testTag("password_register_button"),
                                    shape = RoundedCornerShape(16.dp),
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = ElectricCyan,
                                        contentColor = MidnightNavy,
                                        disabledContainerColor = ElectricCyan.copy(alpha = 0.35f),
                                        disabledContentColor = MidnightNavy.copy(alpha = 0.7f)
                                    )
                                ) {
                                    if (uiState.isAuthenticatingPassword) {
                                        CircularProgressIndicator(
                                            modifier = Modifier.size(22.dp),
                                            color = MidnightNavy,
                                            strokeWidth = 2.5.dp
                                        )
                                        Spacer(modifier = Modifier.width(12.dp))
                                        Text(
                                            text = stringResource(R.string.auth_signing_in),
                                            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold)
                                        )
                                    } else {
                                        Text(
                                            text = stringResource(R.string.auth_password_register_button),
                                            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold)
                                        )
                                    }
                                }
                            }

                            EmailAuthMode.PASSWORD_RESET -> {
                                Button(
                                    onClick = onSendPasswordReset,
                                    enabled = uiState.canSendPasswordReset,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(56.dp)
                                        .testTag("send_password_reset_button"),
                                    shape = RoundedCornerShape(16.dp),
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = ElectricCyan,
                                        contentColor = MidnightNavy,
                                        disabledContainerColor = ElectricCyan.copy(alpha = 0.35f),
                                        disabledContentColor = MidnightNavy.copy(alpha = 0.7f)
                                    )
                                ) {
                                    if (uiState.isAuthenticatingPassword) {
                                        CircularProgressIndicator(
                                            modifier = Modifier.size(22.dp),
                                            color = MidnightNavy,
                                            strokeWidth = 2.5.dp
                                        )
                                    } else {
                                        Text(
                                            text = stringResource(R.string.auth_reset_password_button),
                                            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold)
                                        )
                                    }
                                }

                                TextButton(
                                    onClick = { onSelectAuthMode(EmailAuthMode.PASSWORD_SIGN_IN) },
                                    enabled = !uiState.isBusy,
                                    modifier = Modifier
                                        .align(Alignment.CenterHorizontally)
                                        .testTag("back_to_password_sign_in_button")
                                ) {
                                    Text(
                                        text = stringResource(R.string.auth_back_to_sign_in),
                                        color = ElectricCyan
                                    )
                                }
                            }
                        }

                        // Divider + Supabase Google OAuth (PKCE)
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            HorizontalDivider(
                                modifier = Modifier.weight(1f),
                                color = MaterialTheme.colorScheme.outlineVariant
                            )
                            Text(
                                text = stringResource(R.string.auth_or_divider),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            HorizontalDivider(
                                modifier = Modifier.weight(1f),
                                color = MaterialTheme.colorScheme.outlineVariant
                            )
                        }

                        OutlinedButton(
                            onClick = onContinueWithGoogle,
                            enabled = !uiState.isBusy,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(52.dp)
                                .testTag("supabase_google_oauth_button"),
                            shape = RoundedCornerShape(16.dp),
                            border = BorderStroke(1.dp, VeltrixViolet.copy(alpha = 0.65f))
                        ) {
                            if (uiState.isLaunchingOAuth) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(20.dp),
                                    color = ElectricCyan,
                                    strokeWidth = 2.dp
                                )
                                Spacer(modifier = Modifier.width(10.dp))
                                Text(
                                    text = stringResource(R.string.auth_launching_google),
                                    style = MaterialTheme.typography.labelLarge
                                )
                            } else {
                                Icon(
                                    imageVector = Icons.Default.AccountCircle,
                                    contentDescription = null,
                                    tint = ElectricCyan,
                                    modifier = Modifier.size(20.dp)
                                )
                                Spacer(modifier = Modifier.width(10.dp))
                                Text(
                                    text = stringResource(R.string.auth_continue_with_google),
                                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                            }
                        }

                        EmailAuthBullet(
                            icon = Icons.Default.Shield,
                            title = "Zero-Trust Supabase Auth",
                            body = stringResource(R.string.email_auth_privacy_note)
                        )

                        EmailAuthBullet(
                            icon = Icons.Default.Psychology,
                            title = "Cloud Sync & Personal AI Memory",
                            body = stringResource(R.string.auth_memory_notice)
                        )
                    }
                }

                Spacer(modifier = Modifier.height(8.dp))
            }
        }
    }
}

@Composable
private fun AuthModeChip(
    label: String,
    selected: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    FilterChip(
        selected = selected,
        onClick = onClick,
        enabled = enabled,
        label = {
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium.copy(
                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium
                ),
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth()
            )
        },
        colors = FilterChipDefaults.filterChipColors(
            selectedContainerColor = ElectricCyan.copy(alpha = 0.18f),
            selectedLabelColor = ElectricCyan
        ),
        border = FilterChipDefaults.filterChipBorder(
            enabled = enabled,
            selected = selected,
            selectedBorderColor = ElectricCyan.copy(alpha = 0.75f)
        ),
        modifier = modifier.height(48.dp)
    )
}

@Composable
internal fun EmailAuthBullet(
    icon: ImageVector,
    title: String,
    body: String
) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.Top
    ) {
        Box(
            modifier = Modifier
                .size(36.dp)
                .clip(CircleShape)
                .background(ElectricCyan.copy(alpha = 0.14f)),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = ElectricCyan,
                modifier = Modifier.size(19.dp)
            )
        }
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = body,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
internal fun EmailAuthFeedbackBanner(
    message: String,
    isError: Boolean,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    val accent = if (isError) StatusErrorCoral else StatusReadyEmerald
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(16.dp),
        color = accent.copy(alpha = 0.14f),
        border = BorderStroke(1.dp, accent.copy(alpha = 0.5f))
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Icon(
                imageVector = if (isError) Icons.Default.ErrorOutline else Icons.Default.Info,
                contentDescription = null,
                tint = accent,
                modifier = Modifier.size(20.dp)
            )
            Text(
                text = message,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.weight(1f)
            )
            IconButton(
                onClick = onDismiss,
                modifier = Modifier.size(32.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.Close,
                    contentDescription = "Dismiss message",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(16.dp)
                )
            }
        }
    }
}
