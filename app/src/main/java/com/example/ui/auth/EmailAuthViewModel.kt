package com.example.ui.auth

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.core.auth.EmailValidator
import com.example.core.supabase.SupabaseClientProvider
import com.example.data.auth.EmailAuthRepository
import com.example.domain.model.EmailAuthMode
import com.example.domain.model.EmailAuthStep
import com.example.domain.model.EmailOtpErrorReason
import com.example.domain.model.EmailOtpRequestResult
import com.example.domain.model.EmailOtpVerifyResult
import com.example.domain.model.PasswordAuthResult
import com.example.domain.model.PasswordResetResult
import java.util.Locale
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class EmailAuthUiState(
    val step: EmailAuthStep = EmailAuthStep.EMAIL_ENTRY,
    val authMode: EmailAuthMode = EmailAuthMode.EMAIL_OTP,
    val email: String = "",
    val emailValidationError: String? = null,
    val fullName: String = "",
    val password: String = "",
    val confirmPassword: String = "",
    val passwordValidationError: String? = null,
    val otpCode: String = "",
    val isSendingOtp: Boolean = false,
    val isVerifyingOtp: Boolean = false,
    val isResendingOtp: Boolean = false,
    val isAuthenticatingPassword: Boolean = false,
    val isLaunchingOAuth: Boolean = false,
    val pendingOAuthLaunchUrl: String? = null,
    val resendCooldownSeconds: Int = 0,
    val otpExpiresInSeconds: Int = 300,
    val errorMessage: String? = null,
    val infoMessage: String? = null
) {
    val isBusy: Boolean
        get() = isSendingOtp || isVerifyingOtp || isResendingOtp || isAuthenticatingPassword || isLaunchingOAuth

    val canSendOtp: Boolean
        get() = !isBusy && email.trim().isNotEmpty()

    val canVerifyOtp: Boolean
        get() = !isBusy && EmailValidator.isValidOtp(otpCode)

    val canResendOtp: Boolean
        get() = !isBusy && resendCooldownSeconds == 0

    val canSubmitPasswordSignIn: Boolean
        get() = !isBusy && email.trim().isNotEmpty() && password.isNotEmpty()

    val canSubmitPasswordRegister: Boolean
        get() = !isBusy && email.trim().isNotEmpty() && password.isNotEmpty() && confirmPassword.isNotEmpty()

    val canSendPasswordReset: Boolean
        get() = !isBusy && email.trim().isNotEmpty()

    val formattedCooldown: String
        get() {
            val mins = resendCooldownSeconds / 60
            val secs = resendCooldownSeconds % 60
            return String.format(Locale.US, "%02d:%02d", mins, secs)
        }
}

class EmailAuthViewModel(
    private val emailAuthRepository: EmailAuthRepository
) : ViewModel() {

    private val _uiState = MutableStateFlow(EmailAuthUiState())
    val uiState: StateFlow<EmailAuthUiState> = _uiState.asStateFlow()

    private var cooldownJob: Job? = null

    fun selectAuthMode(mode: EmailAuthMode) {
        if (_uiState.value.isBusy) return
        _uiState.update { state ->
            state.copy(
                authMode = mode,
                passwordValidationError = null,
                errorMessage = null,
                infoMessage = null
            )
        }
    }

    fun onEmailChanged(rawEmail: String) {
        _uiState.update { state ->
            state.copy(
                email = rawEmail,
                emailValidationError = null,
                errorMessage = null
            )
        }
    }

    fun onFullNameChanged(rawName: String) {
        _uiState.update { state ->
            state.copy(
                fullName = rawName.take(120),
                errorMessage = null
            )
        }
    }

    fun onPasswordChanged(rawPassword: String) {
        _uiState.update { state ->
            state.copy(
                password = rawPassword.take(EmailAuthRepository.MAX_PASSWORD_LENGTH),
                passwordValidationError = null,
                errorMessage = null
            )
        }
    }

    fun onConfirmPasswordChanged(rawConfirm: String) {
        _uiState.update { state ->
            state.copy(
                confirmPassword = rawConfirm.take(EmailAuthRepository.MAX_PASSWORD_LENGTH),
                passwordValidationError = null,
                errorMessage = null
            )
        }
    }

    fun onOtpChanged(rawOtp: String) {
        val sanitized = EmailValidator.sanitizeOtpInput(rawOtp)
        _uiState.update { state ->
            state.copy(
                otpCode = sanitized,
                errorMessage = null
            )
        }
    }

    fun sendOtp() {
        val current = _uiState.value
        if (current.isBusy) return

        val validationError = EmailValidator.validateEmailError(current.email)
        if (validationError != null) {
            _uiState.update { it.copy(emailValidationError = validationError) }
            return
        }

        val normalizedEmail = EmailValidator.normalize(current.email)
        _uiState.update {
            it.copy(
                email = normalizedEmail,
                emailValidationError = null,
                isSendingOtp = true,
                errorMessage = null,
                infoMessage = null
            )
        }

        viewModelScope.launch {
            when (val result = emailAuthRepository.requestEmailOtp(normalizedEmail)) {
                is EmailOtpRequestResult.Sent -> {
                    _uiState.update {
                        it.copy(
                            step = EmailAuthStep.OTP_VERIFICATION,
                            otpCode = "",
                            isSendingOtp = false,
                            otpExpiresInSeconds = result.expiresInSeconds,
                            errorMessage = null,
                            infoMessage = "A 6-digit verification code has been sent to $normalizedEmail."
                        )
                    }
                    startResendCooldown(result.cooldownSeconds)
                }

                is EmailOtpRequestResult.Failure -> {
                    if (result.reason == EmailOtpErrorReason.COOLDOWN_ACTIVE &&
                        result.retryAfterSeconds != null
                    ) {
                        _uiState.update {
                            it.copy(
                                step = EmailAuthStep.OTP_VERIFICATION,
                                isSendingOtp = false,
                                errorMessage = result.message
                            )
                        }
                        startResendCooldown(result.retryAfterSeconds)
                    } else {
                        _uiState.update {
                            it.copy(
                                isSendingOtp = false,
                                errorMessage = result.message
                            )
                        }
                    }
                }
            }
        }
    }

    fun signInWithPassword() {
        val current = _uiState.value
        if (current.isBusy) return

        val emailError = EmailValidator.validateEmailError(current.email)
        if (emailError != null) {
            _uiState.update { it.copy(emailValidationError = emailError) }
            return
        }
        if (current.password.isBlank()) {
            _uiState.update { it.copy(passwordValidationError = "Please enter your password.") }
            return
        }

        val normalizedEmail = EmailValidator.normalize(current.email)
        _uiState.update {
            it.copy(
                email = normalizedEmail,
                emailValidationError = null,
                passwordValidationError = null,
                isAuthenticatingPassword = true,
                errorMessage = null,
                infoMessage = null
            )
        }

        viewModelScope.launch {
            when (val result = emailAuthRepository.signInWithPassword(normalizedEmail, current.password)) {
                is PasswordAuthResult.Authenticated -> {
                    _uiState.update {
                        it.copy(
                            isAuthenticatingPassword = false,
                            password = "",
                            confirmPassword = "",
                            errorMessage = null,
                            infoMessage = null
                        )
                    }
                }

                is PasswordAuthResult.ConfirmationRequired -> {
                    _uiState.update {
                        it.copy(
                            isAuthenticatingPassword = false,
                            password = "",
                            infoMessage = result.message,
                            errorMessage = null
                        )
                    }
                }

                is PasswordAuthResult.Failure -> {
                    _uiState.update {
                        it.copy(
                            isAuthenticatingPassword = false,
                            errorMessage = result.message
                        )
                    }
                }
            }
        }
    }

    fun registerWithPassword() {
        val current = _uiState.value
        if (current.isBusy) return

        val emailError = EmailValidator.validateEmailError(current.email)
        if (emailError != null) {
            _uiState.update { it.copy(emailValidationError = emailError) }
            return
        }
        val passwordError = EmailAuthRepository.validatePasswordForRegistration(current.password)
        if (passwordError != null) {
            _uiState.update { it.copy(passwordValidationError = passwordError) }
            return
        }
        if (current.password != current.confirmPassword) {
            _uiState.update { it.copy(passwordValidationError = "Passwords do not match.") }
            return
        }

        val normalizedEmail = EmailValidator.normalize(current.email)
        _uiState.update {
            it.copy(
                email = normalizedEmail,
                emailValidationError = null,
                passwordValidationError = null,
                isAuthenticatingPassword = true,
                errorMessage = null,
                infoMessage = null
            )
        }

        viewModelScope.launch {
            when (
                val result = emailAuthRepository.registerWithPassword(
                    rawEmail = normalizedEmail,
                    password = current.password,
                    displayName = current.fullName.takeIf { it.isNotBlank() }
                )
            ) {
                is PasswordAuthResult.Authenticated -> {
                    _uiState.update {
                        it.copy(
                            isAuthenticatingPassword = false,
                            password = "",
                            confirmPassword = "",
                            errorMessage = null,
                            infoMessage = null
                        )
                    }
                }

                is PasswordAuthResult.ConfirmationRequired -> {
                    _uiState.update {
                        it.copy(
                            authMode = EmailAuthMode.PASSWORD_SIGN_IN,
                            isAuthenticatingPassword = false,
                            password = "",
                            confirmPassword = "",
                            infoMessage = result.message,
                            errorMessage = null
                        )
                    }
                }

                is PasswordAuthResult.Failure -> {
                    _uiState.update {
                        it.copy(
                            isAuthenticatingPassword = false,
                            errorMessage = result.message
                        )
                    }
                }
            }
        }
    }

    fun sendPasswordReset() {
        val current = _uiState.value
        if (current.isBusy) return

        val emailError = EmailValidator.validateEmailError(current.email)
        if (emailError != null) {
            _uiState.update { it.copy(emailValidationError = emailError) }
            return
        }

        val normalizedEmail = EmailValidator.normalize(current.email)
        _uiState.update {
            it.copy(
                email = normalizedEmail,
                emailValidationError = null,
                isAuthenticatingPassword = true,
                errorMessage = null,
                infoMessage = null
            )
        }

        viewModelScope.launch {
            when (val result = emailAuthRepository.sendPasswordResetEmail(normalizedEmail)) {
                is PasswordResetResult.Sent -> {
                    _uiState.update {
                        it.copy(
                            authMode = EmailAuthMode.PASSWORD_SIGN_IN,
                            isAuthenticatingPassword = false,
                            infoMessage = result.message,
                            errorMessage = null
                        )
                    }
                }

                is PasswordResetResult.Failure -> {
                    _uiState.update {
                        it.copy(
                            isAuthenticatingPassword = false,
                            errorMessage = result.message
                        )
                    }
                }
            }
        }
    }

    fun startGoogleOAuth() {
        if (_uiState.value.isBusy) return
        _uiState.update {
            it.copy(
                isLaunchingOAuth = true,
                errorMessage = null,
                infoMessage = null
            )
        }
        emailAuthRepository.prepareGoogleOAuthLaunchUrl()
            .onSuccess { url ->
                _uiState.update {
                    it.copy(
                        isLaunchingOAuth = false,
                        pendingOAuthLaunchUrl = url,
                        infoMessage = "Complete Google sign-in in your browser to return to VELTRIX."
                    )
                }
            }
            .onFailure { err ->
                _uiState.update {
                    it.copy(
                        isLaunchingOAuth = false,
                        errorMessage = err.message ?: "Unable to start Google sign-in."
                    )
                }
            }
    }

    fun consumeOAuthLaunchUrl() {
        _uiState.update { it.copy(pendingOAuthLaunchUrl = null) }
    }

    fun handleOAuthCallbackUri(callbackUri: String) {
        _uiState.update {
            it.copy(
                isLaunchingOAuth = true,
                pendingOAuthLaunchUrl = null,
                errorMessage = null,
                infoMessage = null
            )
        }
        viewModelScope.launch {
            when (val result = emailAuthRepository.completeOAuthCallback(callbackUri)) {
                is PasswordAuthResult.Authenticated -> {
                    cancelCooldown()
                    _uiState.update {
                        it.copy(
                            isLaunchingOAuth = false,
                            password = "",
                            confirmPassword = "",
                            otpCode = "",
                            errorMessage = null,
                            infoMessage = null
                        )
                    }
                }

                is PasswordAuthResult.ConfirmationRequired -> {
                    _uiState.update {
                        it.copy(
                            isLaunchingOAuth = false,
                            infoMessage = result.message
                        )
                    }
                }

                is PasswordAuthResult.Failure -> {
                    _uiState.update {
                        it.copy(
                            isLaunchingOAuth = false,
                            errorMessage = result.message
                        )
                    }
                }
            }
        }
    }

    fun resendOtp() {
        val current = _uiState.value
        if (!current.canResendOtp) return

        val normalizedEmail = EmailValidator.normalize(current.email)
        if (!EmailValidator.isValidEmail(normalizedEmail)) {
            changeEmail()
            return
        }

        _uiState.update {
            it.copy(
                isResendingOtp = true,
                errorMessage = null,
                infoMessage = null
            )
        }

        viewModelScope.launch {
            when (val result = emailAuthRepository.requestEmailOtp(normalizedEmail)) {
                is EmailOtpRequestResult.Sent -> {
                    _uiState.update {
                        it.copy(
                            otpCode = "",
                            isResendingOtp = false,
                            otpExpiresInSeconds = result.expiresInSeconds,
                            errorMessage = null,
                            infoMessage = "A fresh 6-digit code has been sent. Previous codes are now invalid."
                        )
                    }
                    startResendCooldown(result.cooldownSeconds)
                }

                is EmailOtpRequestResult.Failure -> {
                    _uiState.update {
                        it.copy(
                            isResendingOtp = false,
                            errorMessage = result.message
                        )
                    }
                    if (result.retryAfterSeconds != null &&
                        result.reason == EmailOtpErrorReason.COOLDOWN_ACTIVE
                    ) {
                        startResendCooldown(result.retryAfterSeconds)
                    }
                }
            }
        }
    }

    fun verifyOtp() {
        val current = _uiState.value
        if (current.isBusy) return

        if (!EmailValidator.isValidOtp(current.otpCode)) {
            _uiState.update {
                it.copy(errorMessage = "Please enter the complete 6-digit verification code.")
            }
            return
        }

        _uiState.update {
            it.copy(
                isVerifyingOtp = true,
                errorMessage = null,
                infoMessage = null
            )
        }

        viewModelScope.launch {
            when (
                val result = emailAuthRepository.verifyEmailOtp(
                    rawEmail = current.email,
                    rawOtp = current.otpCode
                )
            ) {
                is EmailOtpVerifyResult.Authenticated -> {
                    cancelCooldown()
                    _uiState.update {
                        it.copy(
                            isVerifyingOtp = false,
                            otpCode = "",
                            errorMessage = null,
                            infoMessage = null
                        )
                    }
                }

                is EmailOtpVerifyResult.Failure -> {
                    val shouldClearCode = result.reason in setOf(
                        EmailOtpErrorReason.OTP_EXPIRED,
                        EmailOtpErrorReason.OTP_ALREADY_USED,
                        EmailOtpErrorReason.TOO_MANY_ATTEMPTS
                    )
                    _uiState.update {
                        it.copy(
                            isVerifyingOtp = false,
                            otpCode = if (shouldClearCode) "" else it.otpCode,
                            errorMessage = result.message
                        )
                    }
                }
            }
        }
    }

    fun changeEmail() {
        cancelCooldown()
        _uiState.update { state ->
            state.copy(
                step = EmailAuthStep.EMAIL_ENTRY,
                otpCode = "",
                isSendingOtp = false,
                isVerifyingOtp = false,
                isResendingOtp = false,
                resendCooldownSeconds = 0,
                errorMessage = null,
                infoMessage = null
            )
        }
    }

    fun dismissMessages() {
        _uiState.update { it.copy(errorMessage = null, infoMessage = null) }
    }

    fun resetFlow() {
        cancelCooldown()
        _uiState.value = EmailAuthUiState()
    }

    private fun startResendCooldown(seconds: Int) {
        cancelCooldown()
        val initial = seconds.coerceAtLeast(0)
        _uiState.update { it.copy(resendCooldownSeconds = initial) }
        if (initial <= 0) return

        cooldownJob = viewModelScope.launch {
            var remaining = initial
            while (remaining > 0) {
                delay(1_000L)
                remaining -= 1
                _uiState.update { it.copy(resendCooldownSeconds = remaining) }
            }
        }
    }

    private fun cancelCooldown() {
        cooldownJob?.cancel()
        cooldownJob = null
    }

    override fun onCleared() {
        cancelCooldown()
        super.onCleared()
    }

    companion object {
        fun provideFactory(context: Context): ViewModelProvider.Factory =
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T {
                    val container = SupabaseClientProvider.get(context.applicationContext)
                    return EmailAuthViewModel(container.emailAuthRepository) as T
                }
            }
    }
}
