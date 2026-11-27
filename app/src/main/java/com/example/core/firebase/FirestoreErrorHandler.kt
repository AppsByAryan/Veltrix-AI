package com.example.core.firebase

import android.content.Context
import android.util.Log
import com.example.BuildConfig
import com.example.R
import com.google.firebase.Firebase
import com.google.firebase.auth.auth
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import kotlinx.coroutines.CancellationException
import org.json.JSONArray
import org.json.JSONObject

/**
 * Operations tracked by VELTRIX's structured Firestore diagnostic logger.
 */
enum class OperationType(val value: String) {
    CREATE("create"),
    UPDATE("update"),
    DELETE("delete"),
    LIST("list"),
    GET("get"),
    WRITE("write")
}

/**
 * Centralized provider for the provisioned named Cloud Firestore database.
 * NEVER uses parameterless FirebaseFirestore.getInstance() because the (default) DB is unprovisioned.
 */
object FirestoreProvider {
    fun getDatabase(context: Context): FirebaseFirestore {
        val databaseId = context.applicationContext.getString(R.string.firestore_database_id)
        require(databaseId.isNotBlank()) {
            "firestore_database_id is missing from firebase_applet_config.xml"
        }
        return FirebaseFirestore.getInstance(databaseId)
    }
}

/**
 * Unwraps nested exception causes (including Coroutines CancellationException wrappers from
 * Firestore snapshots()) to find the underlying FirebaseFirestoreException if present.
 */
fun extractFirestoreException(exception: Throwable): FirebaseFirestoreException? {
    return generateSequence(exception) { it.cause }
        .filterIsInstance<FirebaseFirestoreException>()
        .firstOrNull()
}

internal fun sanitizeEmailForDiagnosticLog(
    email: String?,
    isDebugBuild: Boolean = BuildConfig.DEBUG
): String? {
    if (email.isNullOrBlank()) return null
    if (isDebugBuild) return email
    val atIndex = email.indexOf('@')
    return if (atIndex > 0 && atIndex < email.lastIndex) {
        "***@${email.substring(atIndex + 1)}"
    } else {
        "[redacted]"
    }
}

/**
 * Logs structured Firestore diagnostic JSON to Logcat ("FirestoreError") for every failed
 * read, write, update, delete, or snapshot listener.
 * Redacts personal email addresses in release builds to preserve user privacy.
 */
fun handleFirestoreError(
    exception: Throwable,
    operationType: OperationType,
    path: String?
): String {
    val causes = generateSequence(exception) { it.cause }
    val rootError = causes.firstOrNull { it is FirebaseFirestoreException }
        ?: causes.firstOrNull { it !is CancellationException }
        ?: exception

    val currentUser = runCatching { Firebase.auth.currentUser }.getOrNull()

    val providerInfoList = currentUser?.providerData?.map { provider ->
        JSONObject().apply {
            put("providerId", provider.providerId)
            put("email", sanitizeEmailForDiagnosticLog(provider.email))
        }
    } ?: emptyList()

    val authInfoJson = JSONObject().apply {
        put("userId", currentUser?.uid)
        put("email", sanitizeEmailForDiagnosticLog(currentUser?.email))
        put("emailVerified", currentUser?.isEmailVerified)
        put("tenantId", currentUser?.tenantId)
        put("providerInfo", JSONArray(providerInfoList))
    }

    val errorInfoJson = JSONObject().apply {
        put("error", rootError.message ?: rootError.toString())
        put("operationType", operationType.value)
        put("path", path)
        put("authInfo", authInfoJson)
    }

    val jsonString = errorInfoJson.toString()
    runCatching { Log.e("FirestoreError", "Firestore Error: $jsonString") }
    return jsonString
}

/**
 * Maps Firestore exceptions to calm, user-facing guidance without exposing raw stack traces.
 */
fun friendlyFirestoreErrorMessage(
    exception: Throwable,
    fallback: String = "Unable to sync your VELTRIX cloud profile right now."
): String {
    val firestoreException = extractFirestoreException(exception)
    val rawMessage = firestoreException?.message ?: exception.message.orEmpty()

    if (rawMessage.contains("Quota exceeded", ignoreCase = true)) {
        return "Cloud database daily quota reached. Your profile will resume syncing automatically after quota resets."
    }

    return when (firestoreException?.code) {
        FirebaseFirestoreException.Code.PERMISSION_DENIED ->
            "Access denied by database security rules. Please verify your Google Sign-In session and retry."
        FirebaseFirestoreException.Code.UNAVAILABLE,
        FirebaseFirestoreException.Code.DEADLINE_EXCEEDED ->
            "Cloud Firestore is temporarily unreachable. Check your internet connection and retry."
        FirebaseFirestoreException.Code.UNAUTHENTICATED ->
            "Your sign-in session expired. Please sign in with Google again."
        FirebaseFirestoreException.Code.RESOURCE_EXHAUSTED ->
            "Cloud database quota temporarily exhausted. Please try again later."
        else -> (exception as? IllegalArgumentException)?.message ?: fallback
    }
}
