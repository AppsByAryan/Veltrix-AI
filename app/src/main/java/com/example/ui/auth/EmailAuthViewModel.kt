package com.example.ui.auth

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.core.auth.EmailValidator
import com.example.core.supabase.SupabaseClientProvider
import com.example.data.auth.EmailAuthRepository
import com.example.domain.model.EmailAuthStep
import com.example.domain.model.EmailOtpErrorReason
import com.example.domain.model.EmailOtpRequestResult
import com.example.domain.model.EmailOtpVerifyResult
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
    val email: String = "",
    val emailValidationError: String? = null,
    val otpCode: String = "",
    val isSendingOtp: Boolean = false,
    val isVerifyingOtp: Boolean = false,
    val isResendingOtp: Boolean = false,
    val resendCooldownSeconds: Int = 0,
    val otpExpiresInSeconds: Int = 300,
    val errorMessage: String? = null,
    val infoMessage: String? = null
) {
    val isBusy: Boolean
        get() = isSendingOtp || isVerifyingOtp || isResendingOtp

    val canSendOtp: Boolean
        get() = !isBusy && email.trim().isNotEmpty()

    val canVerifyOtp: Boolean
        get() = !isBusy && EmailValidator.isValidOtp(otpCode)

    val canResendOtp: Boolean
        get() = !isBusy && resendCooldownSeconds == 0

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

    fun onEmailChanged(rawEmail: String) {
        _uiState.update { state ->
            state.copy(
                email = rawEmail,
                emailValidationError = null,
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
