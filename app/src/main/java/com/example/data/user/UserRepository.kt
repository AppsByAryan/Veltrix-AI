package com.example.data.user

import android.content.Context
import com.example.core.firebase.FirestoreProvider
import com.example.core.firebase.OperationType
import com.example.core.firebase.extractFirestoreException
import com.example.core.firebase.handleFirestoreError
import com.example.domain.model.AssistantLanguage
import com.example.domain.model.AuthenticatedUser
import com.example.domain.model.HistoryRetentionPolicy
import com.example.domain.model.ResponseStyle
import com.example.domain.model.UserProfile
import com.example.domain.model.UserProfileConstraints
import com.google.firebase.Firebase
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.auth
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.MetadataChanges
import com.google.firebase.firestore.snapshots
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.tasks.await

/**
 * Modular Cloud Firestore user profile repository boundary.
 * Strictly enforces UID-scoped document access at /users/{userId}.
 */
interface UserRepository {
    fun observeUserProfile(userId: String): Flow<UserProfile?>

    suspend fun ensureUserProfile(
        user: AuthenticatedUser,
        defaultLanguage: AssistantLanguage = AssistantLanguage.ENGLISH,
        defaultEducationMode: Boolean = false,
        defaultSchoolMode: Boolean = false
    ): Result<UserProfile>

    suspend fun updateDisplayName(userId: String, displayName: String): Result<Unit>

    suspend fun updateAssistantPreferences(
        userId: String,
        preferredLanguage: AssistantLanguage? = null,
        responseStyle: ResponseStyle? = null,
        educationModeEnabled: Boolean? = null,
        schoolModeRestricted: Boolean? = null
    ): Result<Unit>

    suspend fun updateMemorySettings(
        userId: String,
        memoryEnabled: Boolean? = null,
        memoryInitialized: Boolean? = null
    ): Result<Unit>

    suspend fun updateHistoryRetentionPolicy(
        userId: String,
        policy: HistoryRetentionPolicy
    ): Result<Unit> = Result.success(Unit)

    suspend fun deleteUserProfile(userId: String): Result<Unit>
}

class FirestoreUserRepository(
    private val db: FirebaseFirestore,
    private val auth: FirebaseAuth = Firebase.auth
) : UserRepository {

    constructor(context: Context) : this(
        db = FirestoreProvider.getDatabase(context.applicationContext),
        auth = Firebase.auth
    )

    private fun userDocRef(userId: String) =
        db.collection(UserProfileConstraints.COLLECTION_USERS).document(userId)

    private fun userDocPath(userId: String): String =
        "${UserProfileConstraints.COLLECTION_USERS}/$userId"

    /**
     * Real-time document snapshot stream for /users/{userId}.
     * Uses ServerTimestampBehavior.ESTIMATE so pending local writes never emit null timestamps.
     */
    override fun observeUserProfile(userId: String): Flow<UserProfile?> {
        val path = userDocPath(userId)
        return userDocRef(userId)
            .snapshots(MetadataChanges.EXCLUDE)
            .map { snapshot ->
                if (!snapshot.exists()) {
                    null
                } else {
                    snapshot.toObject(
                        UserProfile::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                    )
                }
            }
            .catch { error ->
                val firestoreError = extractFirestoreException(error)
                if (firestoreError != null || error !is CancellationException) {
                    handleFirestoreError(error, OperationType.GET, path)
                }
                throw error
            }
    }

    /**
     * Ensures /users/{uid} exists for an authenticated user without creating duplicates or
     * overwriting existing preferences on returning sign-ins.
     */
    override suspend fun ensureUserProfile(
        user: AuthenticatedUser,
        defaultLanguage: AssistantLanguage,
        defaultEducationMode: Boolean,
        defaultSchoolMode: Boolean
    ): Result<UserProfile> {
        val path = userDocPath(user.uid)
        return try {
            requireSignedInOwner(user.uid)

            val docRef = userDocRef(user.uid)
            val snapshot = docRef.get().await()

            if (!snapshot.exists()) {
                val safeName = sanitizeDisplayName(user.displayName ?: user.firstName)
                val safeEmail = sanitizeOptionalString(user.email, UserProfileConstraints.MAX_EMAIL_LENGTH)
                val safePhotoUrl = sanitizeOptionalString(user.photoUrl, UserProfileConstraints.MAX_PHOTO_URL_LENGTH)

                // Exact keyset aligned 1:1 with isValidUserProfile in firestore.rules
                val createPayload = mapOf<String, Any?>(
                    "uid" to user.uid,
                    "displayName" to safeName,
                    "email" to safeEmail,
                    "photoUrl" to safePhotoUrl,
                    "preferredLanguage" to defaultLanguage.name,
                    "responseStyle" to ResponseStyle.BALANCED.name,
                    "accountRole" to UserProfileConstraints.ROLE_STANDARD,
                    "memoryEnabled" to true,
                    "memoryInitialized" to false,
                    "educationModeEnabled" to defaultEducationMode,
                    "schoolModeRestricted" to defaultSchoolMode,
                    "createdAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp(),
                    "lastSignInAt" to FieldValue.serverTimestamp()
                ).filterValues { it != null }

                docRef.set(createPayload).await()

                val createdProfile = UserProfile(
                    uid = user.uid,
                    displayName = safeName,
                    email = safeEmail,
                    photoUrl = safePhotoUrl,
                    preferredLanguage = defaultLanguage.name,
                    responseStyle = ResponseStyle.BALANCED.name,
                    accountRole = UserProfileConstraints.ROLE_STANDARD,
                    memoryEnabled = true,
                    memoryInitialized = false,
                    educationModeEnabled = defaultEducationMode,
                    schoolModeRestricted = defaultSchoolMode
                )
                Result.success(createdProfile)
            } else {
                val existingProfile = snapshot.toObject(
                    UserProfile::class.java,
                    DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                ) ?: UserProfile(
                    uid = user.uid,
                    displayName = sanitizeDisplayName(user.displayName ?: user.firstName)
                )

                // Preserve user-customized displayName, language, responseStyle, and memory settings.
                // Only refresh sign-in timestamp and non-blank Google metadata if updated.
                val partialUpdates = mutableMapOf<String, Any>(
                    "lastSignInAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp()
                )

                val safeEmail = sanitizeOptionalString(user.email, UserProfileConstraints.MAX_EMAIL_LENGTH)
                if (safeEmail != null && safeEmail != existingProfile.email) {
                    partialUpdates["email"] = safeEmail
                }

                val safePhotoUrl = sanitizeOptionalString(user.photoUrl, UserProfileConstraints.MAX_PHOTO_URL_LENGTH)
                if (safePhotoUrl != null && safePhotoUrl != existingProfile.photoUrl) {
                    partialUpdates["photoUrl"] = safePhotoUrl
                }

                docRef.update(partialUpdates).await()
                Result.success(
                    existingProfile.copy(
                        email = safeEmail ?: existingProfile.email,
                        photoUrl = safePhotoUrl ?: existingProfile.photoUrl
                    )
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, path)
            Result.failure(e)
        }
    }

    override suspend fun updateDisplayName(userId: String, displayName: String): Result<Unit> {
        val path = userDocPath(userId)
        val trimmed = displayName.trim()
        if (trimmed.length !in UserProfileConstraints.MIN_DISPLAY_NAME_LENGTH..UserProfileConstraints.MAX_DISPLAY_NAME_LENGTH) {
            return Result.failure(
                IllegalArgumentException(
                    "Display name must be between ${UserProfileConstraints.MIN_DISPLAY_NAME_LENGTH} and ${UserProfileConstraints.MAX_DISPLAY_NAME_LENGTH} characters."
                )
            )
        }

        return try {
            requireSignedInOwner(userId)
            userDocRef(userId).update(
                mapOf(
                    "displayName" to trimmed,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    override suspend fun updateAssistantPreferences(
        userId: String,
        preferredLanguage: AssistantLanguage?,
        responseStyle: ResponseStyle?,
        educationModeEnabled: Boolean?,
        schoolModeRestricted: Boolean?
    ): Result<Unit> {
        val path = userDocPath(userId)
        val updates = mutableMapOf<String, Any>()
        preferredLanguage?.let { updates["preferredLanguage"] = it.name }
        responseStyle?.let { updates["responseStyle"] = it.name }
        educationModeEnabled?.let { updates["educationModeEnabled"] = it }
        schoolModeRestricted?.let { updates["schoolModeRestricted"] = it }

        if (updates.isEmpty()) {
            return Result.success(Unit)
        }
        updates["updatedAt"] = FieldValue.serverTimestamp()

        return try {
            requireSignedInOwner(userId)
            userDocRef(userId).update(updates).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    override suspend fun updateMemorySettings(
        userId: String,
        memoryEnabled: Boolean?,
        memoryInitialized: Boolean?
    ): Result<Unit> {
        val path = userDocPath(userId)
        val updates = mutableMapOf<String, Any>()
        memoryEnabled?.let { updates["memoryEnabled"] = it }
        memoryInitialized?.let { updates["memoryInitialized"] = it }

        if (updates.isEmpty()) {
            return Result.success(Unit)
        }
        updates["updatedAt"] = FieldValue.serverTimestamp()

        return try {
            requireSignedInOwner(userId)
            userDocRef(userId).update(updates).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    override suspend fun updateHistoryRetentionPolicy(
        userId: String,
        policy: HistoryRetentionPolicy
    ): Result<Unit> {
        val path = userDocPath(userId)
        return try {
            requireSignedInOwner(userId)
            userDocRef(userId).update(
                mapOf(
                    "historyRetentionPolicy" to policy.name,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    override suspend fun deleteUserProfile(userId: String): Result<Unit> {
        val path = userDocPath(userId)
        return try {
            requireSignedInOwner(userId)
            userDocRef(userId).delete().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, path)
            Result.failure(e)
        }
    }

    private fun requireSignedInOwner(expectedUserId: String) {
        val currentUid = auth.currentUser?.uid
        check(!currentUid.isNullOrBlank()) {
            "User must be authenticated before accessing Cloud Firestore."
        }
        require(currentUid == expectedUserId) {
            "Authenticated UID does not match requested profile document."
        }
    }

    private fun sanitizeDisplayName(raw: String): String {
        val cleaned = raw.trim()
            .take(UserProfileConstraints.MAX_DISPLAY_NAME_LENGTH)
        return cleaned.ifBlank { "VELTRIX User" }
    }

    private fun sanitizeOptionalString(raw: String?, maxLength: Int): String? {
        val cleaned = raw?.trim()?.takeIf { it.isNotBlank() } ?: return null
        return cleaned.take(maxLength)
    }
}
