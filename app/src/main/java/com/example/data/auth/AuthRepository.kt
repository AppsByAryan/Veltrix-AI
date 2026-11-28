package com.example.data.auth

import android.app.Activity
import android.content.Context
import android.util.Log
import androidx.credentials.ClearCredentialStateRequest
import androidx.credentials.CredentialManager
import androidx.credentials.CustomCredential
import androidx.credentials.GetCredentialRequest
import androidx.credentials.exceptions.GetCredentialCancellationException
import androidx.credentials.exceptions.GetCredentialException
import androidx.credentials.exceptions.NoCredentialException
import com.example.R
import com.example.core.diagnostics.VeltrixDiagnostics
import com.example.domain.model.AuthActionResult
import com.example.domain.model.AuthenticatedUser
import com.google.android.libraries.identity.googleid.GetGoogleIdOption
import com.google.android.libraries.identity.googleid.GetSignInWithGoogleOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential.Companion.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL
import com.google.android.libraries.identity.googleid.GoogleIdTokenParsingException
import com.google.firebase.Firebase
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseAuthRecentLoginRequiredException
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.auth.GoogleAuthProvider
import com.google.firebase.auth.auth
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext

/**
 * Platform-agnostic host wrapper for launching interactive Credential Manager UI.
 */
interface AuthHost

class ActivityAuthHost(val activity: Activity) : AuthHost

/**
 * Modular authentication boundary for VELTRIX.
 * Uses Android Credential Manager + Firebase Authentication with Google Sign-In exclusively.
 */
interface AuthRepository {
    val authStateFlow: Flow<AuthenticatedUser?>
    val currentUser: AuthenticatedUser?

    suspend fun attemptSilentSignIn(host: AuthHost): AuthActionResult
    suspend fun signInWithGoogle(host: AuthHost): AuthActionResult
    suspend fun switchAccount(host: AuthHost): AuthActionResult
    suspend fun signOut(): Result<Unit>
    suspend fun ensureRecentLoginForDeletion(host: AuthHost): AuthActionResult =
        AuthActionResult.Success(currentUser)
    suspend fun deleteAccount(host: AuthHost): AuthActionResult
}

class FirebaseAuthRepository(
    context: Context,
    private val auth: FirebaseAuth = Firebase.auth,
    private val credentialManager: CredentialManager = CredentialManager.create(context.applicationContext)
) : AuthRepository {

    private val appContext = context.applicationContext

    override val currentUser: AuthenticatedUser?
        get() = auth.currentUser?.toAuthenticatedUser()

    override val authStateFlow: Flow<AuthenticatedUser?> = callbackFlow {
        val listener = FirebaseAuth.AuthStateListener { firebaseAuth ->
            trySend(firebaseAuth.currentUser?.toAuthenticatedUser())
        }
        auth.addAuthStateListener(listener)
        awaitClose { auth.removeAuthStateListener(listener) }
    }

    /**
     * Silent startup sign-in using a single-option GetGoogleIdOption request.
     * Never prompts interactively if no authorized Google account is cached.
     */
    override suspend fun attemptSilentSignIn(host: AuthHost): AuthActionResult {
        val activity = (host as? ActivityAuthHost)?.activity
            ?: return AuthActionResult.Cancelled

        auth.currentUser?.let { existing ->
            return AuthActionResult.Success(existing.toAuthenticatedUser())
        }

        val clientId = resolveWebClientId() ?: return AuthActionResult.Cancelled

        val googleIdOption = GetGoogleIdOption.Builder()
            .setFilterByAuthorizedAccounts(true)
            .setServerClientId(clientId)
            .setAutoSelectEnabled(true)
            .build()

        // Exactly one credential option per request for API 36 bottom-sheet stability.
        val request = GetCredentialRequest.Builder()
            .addCredentialOption(googleIdOption)
            .build()

        return try {
            val result = credentialManager.getCredential(activity, request)
            val idToken = extractGoogleIdToken(result.credential)
                ?: return AuthActionResult.Cancelled
            val authResult = auth
                .signInWithCredential(GoogleAuthProvider.getCredential(idToken, null))
                .await()
            val signedIn = authResult.user?.toAuthenticatedUser()
            VeltrixDiagnostics.logAuth(event = "silent_signin_succeeded", uid = signedIn?.uid)
            AuthActionResult.Success(signedIn)
        } catch (e: CancellationException) {
            throw e
        } catch (_: NoCredentialException) {
            // Expected on clean devices or after sign-out; user will tap "Sign in with Google".
            VeltrixDiagnostics.logAuth(event = "silent_signin_no_cached_credential")
            AuthActionResult.Cancelled
        } catch (e: GetCredentialCancellationException) {
            VeltrixDiagnostics.logAuth(event = "silent_signin_cancelled", details = e.javaClass.simpleName)
            AuthActionResult.Cancelled
        } catch (e: Exception) {
            VeltrixDiagnostics.logAuth(
                event = "silent_signin_unavailable",
                details = "${e.javaClass.simpleName}: ${e.message}",
                isError = true
            )
            AuthActionResult.Cancelled
        }
    }

    /**
     * Interactive Google Sign-In using a single-option GetSignInWithGoogleOption request.
     */
    override suspend fun signInWithGoogle(host: AuthHost): AuthActionResult {
        val activity = (host as? ActivityAuthHost)?.activity
            ?: return AuthActionResult.Failure("Unable to launch Google Sign-In from current screen.")

        val clientId = resolveWebClientId()
            ?: return AuthActionResult.Failure(
                "Google Sign-In configuration missing: default_web_client_id not found in google-services.json."
            )

        return requestGoogleIdTokenAndSignIn(activity, clientId)
    }

    /**
     * Clears cached Credential Manager state so the account chooser displays all Google accounts,
     * then authenticates with the newly chosen account. If cancelled, the existing Firebase session
     * remains safely intact.
     */
    override suspend fun switchAccount(host: AuthHost): AuthActionResult {
        val activity = (host as? ActivityAuthHost)?.activity
            ?: return AuthActionResult.Failure("Unable to launch Google account chooser.")

        val clientId = resolveWebClientId()
            ?: return AuthActionResult.Failure(
                "Google Sign-In configuration missing: default_web_client_id not found."
            )

        withContext(NonCancellable) {
            clearCredentialStateSafely()
        }

        return requestGoogleIdTokenAndSignIn(activity, clientId)
    }

    /**
     * Clears Credential Manager state BEFORE calling Firebase.auth.signOut() inside NonCancellable
     * so UI unmount does not interrupt session teardown.
     */
    override suspend fun signOut(): Result<Unit> {
        return withContext(NonCancellable) {
            try {
                clearCredentialStateSafely()
                auth.signOut()
                Result.success(Unit)
            } catch (e: Exception) {
                Log.e(TAG, "Sign-out encountered an error", e)
                runCatching { auth.signOut() }
                Result.failure(e)
            }
        }
    }

    /**
     * Ensures the Firebase Auth session has a recent sign-in BEFORE permanent Firestore data
     * cleanup executes. Prevents irreversible data loss if Firebase requires re-authentication
     * and the user cancels or fails Google verification.
     */
    override suspend fun ensureRecentLoginForDeletion(host: AuthHost): AuthActionResult {
        val activity = (host as? ActivityAuthHost)?.activity
            ?: return AuthActionResult.Failure("Unable to verify account deletion right now.")

        val user = auth.currentUser
            ?: return AuthActionResult.Failure("No authenticated account found to delete.")

        val lastSignInMs = user.metadata?.lastSignInTimestamp ?: 0L
        val sessionAgeMs = System.currentTimeMillis() - lastSignInMs
        if (lastSignInMs > 0L && sessionAgeMs in 0L until RECENT_LOGIN_WINDOW_MS) {
            return AuthActionResult.Success(user.toAuthenticatedUser())
        }

        return reauthenticateCurrentUser(activity, user)
    }

    /**
     * Permanently deletes the signed-in Firebase Authentication account.
     * Automatically re-authenticates via Google Sign-In if Firebase still requires recent login.
     */
    override suspend fun deleteAccount(host: AuthHost): AuthActionResult {
        val activity = (host as? ActivityAuthHost)?.activity
            ?: return AuthActionResult.Failure("Unable to verify account deletion right now.")

        val user = auth.currentUser
            ?: return AuthActionResult.Failure("No authenticated account found to delete.")

        return try {
            user.delete().await()
            withContext(NonCancellable) {
                clearCredentialStateSafely()
                auth.signOut()
            }
            AuthActionResult.Success(null)
        } catch (e: CancellationException) {
            throw e
        } catch (_: FirebaseAuthRecentLoginRequiredException) {
            val reauthResult = reauthenticateCurrentUser(activity, user)
            if (reauthResult !is AuthActionResult.Success) {
                return reauthResult
            }
            try {
                user.delete().await()
                withContext(NonCancellable) {
                    clearCredentialStateSafely()
                    auth.signOut()
                }
                AuthActionResult.Success(null)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Account deletion after re-authentication failed", e)
                AuthActionResult.Failure(
                    e.localizedMessage ?: "Unable to delete account right now. Please try again."
                )
            }
        } catch (e: Exception) {
            Log.e(TAG, "Account deletion failed", e)
            AuthActionResult.Failure(
                e.localizedMessage ?: "Unable to delete account right now. Please try again."
            )
        }
    }

    private suspend fun reauthenticateCurrentUser(
        activity: Activity,
        user: FirebaseUser
    ): AuthActionResult {
        val clientId = resolveWebClientId()
            ?: return AuthActionResult.RequiresRecentLogin(
                "Recent Google verification is required, but OAuth configuration is missing."
            )

        val signInOption = GetSignInWithGoogleOption.Builder(serverClientId = clientId).build()
        val request = GetCredentialRequest.Builder()
            .addCredentialOption(signInOption)
            .build()

        return try {
            val result = credentialManager.getCredential(activity, request)
            val idToken = extractGoogleIdToken(result.credential)
                ?: return AuthActionResult.Failure("Unexpected credential type during verification.")

            user.reauthenticate(GoogleAuthProvider.getCredential(idToken, null)).await()
            AuthActionResult.Success(user.toAuthenticatedUser())
        } catch (e: CancellationException) {
            throw e
        } catch (e: GetCredentialCancellationException) {
            Log.w(TAG, "Re-authentication for account deletion cancelled: ${e.message}", e)
            AuthActionResult.Cancelled
        } catch (e: Exception) {
            Log.e(TAG, "Re-authentication for account deletion failed", e)
            AuthActionResult.Failure(
                e.localizedMessage ?: "Account verification failed. Please sign in with the same Google account and retry."
            )
        }
    }

    private suspend fun requestGoogleIdTokenAndSignIn(
        activity: Activity,
        clientId: String
    ): AuthActionResult {
        val signInOption = GetSignInWithGoogleOption.Builder(serverClientId = clientId).build()
        // Exactly one credential option per request for API 36 compatibility.
        val request = GetCredentialRequest.Builder()
            .addCredentialOption(signInOption)
            .build()

        return try {
            VeltrixDiagnostics.logAuth(event = "google_signin_prompt_launched")
            val result = credentialManager.getCredential(activity, request)
            val idToken = extractGoogleIdToken(result.credential)
                ?: return AuthActionResult.Failure("Unexpected credential type received from Google.")

            val authResult = auth
                .signInWithCredential(GoogleAuthProvider.getCredential(idToken, null))
                .await()
            val signedIn = authResult.user?.toAuthenticatedUser()
            VeltrixDiagnostics.logAuth(event = "google_signin_succeeded", uid = signedIn?.uid)
            AuthActionResult.Success(signedIn)
        } catch (e: CancellationException) {
            throw e
        } catch (e: GetCredentialCancellationException) {
            VeltrixDiagnostics.logAuth(event = "google_signin_cancelled", details = e.javaClass.simpleName)
            AuthActionResult.Cancelled
        } catch (e: GoogleIdTokenParsingException) {
            VeltrixDiagnostics.logAuth(
                event = "google_signin_token_parse_error",
                details = e.javaClass.simpleName,
                isError = true
            )
            AuthActionResult.Failure("Could not verify Google account credentials. Please try again.")
        } catch (e: GetCredentialException) {
            VeltrixDiagnostics.logAuth(
                event = "google_signin_credential_error",
                details = "${e.type}: ${e.message}",
                isError = true
            )
            AuthActionResult.Failure(
                e.localizedMessage ?: "Google Sign-In could not be completed on this device."
            )
        } catch (e: Exception) {
            VeltrixDiagnostics.logAuth(
                event = "google_signin_firebase_error",
                details = "${e.javaClass.simpleName}: ${e.message}",
                isError = true
            )
            AuthActionResult.Failure(
                e.localizedMessage ?: "Authentication failed. Please check your connection and retry."
            )
        }
    }

    private fun extractGoogleIdToken(credential: androidx.credentials.Credential): String? {
        if (credential is CustomCredential && credential.type == TYPE_GOOGLE_ID_TOKEN_CREDENTIAL) {
            return GoogleIdTokenCredential.createFrom(credential.data).idToken
        }
        return null
    }

    private suspend fun clearCredentialStateSafely() {
        try {
            credentialManager.clearCredentialState(ClearCredentialStateRequest())
        } catch (e: Exception) {
            Log.w(TAG, "Failed to clear credential state: ${e.message}")
        }
    }

    private fun resolveWebClientId(): String? {
        return try {
            appContext.getString(R.string.default_web_client_id).takeIf { it.isNotBlank() }
        } catch (e: Exception) {
            Log.e(TAG, "default_web_client_id string resource missing", e)
            null
        }
    }

    private fun FirebaseUser.toAuthenticatedUser(): AuthenticatedUser {
        return AuthenticatedUser(
            uid = uid,
            displayName = displayName,
            email = email,
            photoUrl = photoUrl?.toString(),
            isEmailVerified = isEmailVerified,
            providerId = providerData
                .firstOrNull { it.providerId == GoogleAuthProvider.PROVIDER_ID }
                ?.providerId ?: "google.com"
        )
    }

    private companion object {
        const val TAG = "Auth"
        const val RECENT_LOGIN_WINDOW_MS = 4L * 60L * 1000L
    }
}
