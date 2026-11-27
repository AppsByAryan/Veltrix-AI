package com.example.domain.model

/**
 * Immutable representation of an authenticated VELTRIX user backed by Firebase Authentication.
 * Always keyed by Firebase UID; never stores passwords or raw OAuth tokens.
 */
data class AuthenticatedUser(
    val uid: String,
    val displayName: String?,
    val email: String?,
    val photoUrl: String?,
    val isEmailVerified: Boolean = false,
    val providerId: String = "google.com"
) {
    val firstName: String
        get() = displayName
            ?.trim()
            ?.split(Regex("\\s+"))
            ?.firstOrNull()
            ?.takeIf { it.isNotBlank() }
            ?: email?.substringBefore("@")?.takeIf { it.isNotBlank() }
            ?: "Explorer"

    val initials: String
        get() {
            val parts = displayName?.trim()?.split(Regex("\\s+"))?.filter { it.isNotBlank() }
            return when {
                parts != null && parts.size >= 2 ->
                    "${parts.first().first().uppercaseChar()}${parts.last().first().uppercaseChar()}"
                parts != null && parts.size == 1 ->
                    parts.first().take(2).uppercase()
                !email.isNullOrBlank() ->
                    email.take(2).uppercase()
                else -> "VX"
            }
        }
}

sealed interface AuthState {
    data object Loading : AuthState
    data object Unauthenticated : AuthState
    data class Authenticated(val user: AuthenticatedUser) : AuthState
}

sealed interface AuthActionResult {
    data class Success(val user: AuthenticatedUser? = null) : AuthActionResult
    data object Cancelled : AuthActionResult
    data class RequiresRecentLogin(val message: String) : AuthActionResult
    data class Failure(val message: String) : AuthActionResult
}
