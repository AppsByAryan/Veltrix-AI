package com.example.data.conversations

import android.content.Context
import com.example.core.firebase.FirestoreProvider
import com.example.core.firebase.OperationType
import com.example.core.firebase.extractFirestoreException
import com.example.core.firebase.handleFirestoreError
import com.example.domain.model.ActionSafetyLevel
import com.example.domain.model.AssistantLanguage
import com.example.domain.model.ConversationConstraints
import com.example.domain.model.ConversationRecord
import com.example.domain.model.ConversationSourceChannel
import com.example.domain.model.UserProfileConstraints
import com.google.firebase.Firebase
import com.google.firebase.Timestamp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.auth
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.MetadataChanges
import com.google.firebase.firestore.Query
import com.google.firebase.firestore.snapshots
import java.util.Date
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.tasks.await

/**
 * Modular Cloud Firestore repository for user-owned conversation history stored at
 * `/users/{userId}/conversations/{conversationId}`.
 *
 * Strictly separated from persistent AI memory (`/users/{userId}/memories/{memoryId}`).
 */
interface ConversationRepository {
    fun observeConversations(
        userId: String,
        limit: Long = ConversationConstraints.DEFAULT_QUERY_LIMIT
    ): Flow<List<ConversationRecord>>

    suspend fun saveConversation(
        userId: String,
        title: String,
        userPrompt: String,
        assistantResponse: String,
        language: AssistantLanguage,
        safetyClassification: ActionSafetyLevel,
        modeTag: String,
        sourceChannel: ConversationSourceChannel
    ): Result<ConversationRecord>

    suspend fun deleteConversation(
        userId: String,
        conversationId: String
    ): Result<Unit>

    suspend fun clearAllConversations(userId: String): Result<Int>

    suspend fun pruneOlderThanDays(
        userId: String,
        retentionDays: Int,
        nowEpochMillis: Long = System.currentTimeMillis()
    ): Result<Int>
}

class FirestoreConversationRepository(
    private val db: FirebaseFirestore,
    private val auth: FirebaseAuth = Firebase.auth
) : ConversationRepository {

    constructor(context: Context) : this(
        db = FirestoreProvider.getDatabase(context.applicationContext),
        auth = Firebase.auth
    )

    private fun conversationsCollection(userId: String) =
        db.collection(UserProfileConstraints.COLLECTION_USERS)
            .document(userId)
            .collection(ConversationConstraints.SUBCOLLECTION_CONVERSATIONS)

    private fun conversationsPath(userId: String): String =
        "${UserProfileConstraints.COLLECTION_USERS}/$userId/${ConversationConstraints.SUBCOLLECTION_CONVERSATIONS}"

    /**
     * Real-time cross-device snapshot stream of the authenticated user's conversation history,
     * ordered newest first. Uses ServerTimestampBehavior.ESTIMATE for smooth optimistic UI.
     */
    override fun observeConversations(
        userId: String,
        limit: Long
    ): Flow<List<ConversationRecord>> {
        val path = conversationsPath(userId)
        return conversationsCollection(userId)
            .orderBy("createdAt", Query.Direction.DESCENDING)
            .limit(limit.coerceIn(1L, 200L))
            .snapshots(MetadataChanges.EXCLUDE)
            .map { querySnapshot ->
                querySnapshot.documents.mapNotNull { doc ->
                    doc.toObject(
                        ConversationRecord::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                    )
                }
            }
            .catch { error ->
                val firestoreError = extractFirestoreException(error)
                if (firestoreError != null || error !is CancellationException) {
                    handleFirestoreError(error, OperationType.LIST, path)
                }
                throw error
            }
    }

    /**
     * Writes a completed conversation turn to `/users/{userId}/conversations/{conversationId}`.
     * Explicitly omits `@DocumentId` `"id"` from the payload map to match `firestore.rules`.
     */
    override suspend fun saveConversation(
        userId: String,
        title: String,
        userPrompt: String,
        assistantResponse: String,
        language: AssistantLanguage,
        safetyClassification: ActionSafetyLevel,
        modeTag: String,
        sourceChannel: ConversationSourceChannel
    ): Result<ConversationRecord> {
        val path = conversationsPath(userId)
        return try {
            requireSignedInOwner(userId)

            val safeTitle = title.trim()
                .ifEmpty { "Conversation" }
                .take(ConversationConstraints.MAX_TITLE_LENGTH)
            val safePrompt = userPrompt.trim()
                .ifEmpty { "(Empty prompt)" }
                .take(ConversationConstraints.MAX_USER_PROMPT_LENGTH)
            val safeReply = assistantResponse.trim()
                .ifEmpty { "(No response)" }
                .take(ConversationConstraints.MAX_ASSISTANT_RESPONSE_LENGTH)
            val safeModeTag = modeTag.trim()
                .ifEmpty { "Gemini 3.8" }
                .take(ConversationConstraints.MAX_MODE_TAG_LENGTH)

            val docRef = conversationsCollection(userId).document()
            val payload = mapOf<String, Any>(
                "uid" to userId,
                "title" to safeTitle,
                "userPrompt" to safePrompt,
                "assistantResponse" to safeReply,
                "language" to language.name,
                "safetyClassification" to safetyClassification.name,
                "modeTag" to safeModeTag,
                "sourceChannel" to sourceChannel.name,
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp()
            )

            docRef.set(payload).await()

            val nowEstimate = Timestamp.now()
            Result.success(
                ConversationRecord(
                    id = docRef.id,
                    uid = userId,
                    title = safeTitle,
                    userPrompt = safePrompt,
                    assistantResponse = safeReply,
                    language = language.name,
                    safetyClassification = safetyClassification.name,
                    modeTag = safeModeTag,
                    sourceChannel = sourceChannel.name,
                    createdAt = nowEstimate,
                    updatedAt = nowEstimate
                )
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, path)
            Result.failure(e)
        }
    }

    override suspend fun deleteConversation(
        userId: String,
        conversationId: String
    ): Result<Unit> {
        val path = "${conversationsPath(userId)}/$conversationId"
        return try {
            requireSignedInOwner(userId)
            conversationsCollection(userId).document(conversationId).delete().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, path)
            Result.failure(e)
        }
    }

    override suspend fun clearAllConversations(userId: String): Result<Int> {
        val path = conversationsPath(userId)
        return try {
            requireSignedInOwner(userId)
            val snapshot = conversationsCollection(userId).get().await()
            val docs = snapshot.documents
            if (docs.isEmpty()) {
                return Result.success(0)
            }
            docs.chunked(400).forEach { chunk ->
                val batch = db.batch()
                chunk.forEach { doc -> batch.delete(doc.reference) }
                batch.commit().await()
            }
            Result.success(docs.size)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, path)
            Result.failure(e)
        }
    }

    override suspend fun pruneOlderThanDays(
        userId: String,
        retentionDays: Int,
        nowEpochMillis: Long
    ): Result<Int> {
        if (retentionDays <= 0) return Result.success(0)
        val path = conversationsPath(userId)
        return try {
            requireSignedInOwner(userId)
            val cutoffMillis = nowEpochMillis - retentionDays.toLong() * 24L * 60L * 60L * 1000L
            val cutoffTimestamp = Timestamp(Date(cutoffMillis))

            val expiredSnapshot = conversationsCollection(userId)
                .whereLessThan("createdAt", cutoffTimestamp)
                .get()
                .await()

            val expiredDocs = expiredSnapshot.documents
            if (expiredDocs.isEmpty()) {
                return Result.success(0)
            }

            expiredDocs.chunked(400).forEach { chunk ->
                val batch = db.batch()
                chunk.forEach { doc -> batch.delete(doc.reference) }
                batch.commit().await()
            }
            Result.success(expiredDocs.size)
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
            "User must be authenticated before accessing conversation history."
        }
        require(currentUid == expectedUserId) {
            "Authenticated UID does not match requested conversation history collection."
        }
    }
}
