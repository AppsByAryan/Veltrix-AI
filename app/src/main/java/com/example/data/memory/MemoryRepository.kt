package com.example.data.memory

import android.content.Context
import com.example.core.firebase.FirestoreProvider
import com.example.core.firebase.OperationType
import com.example.core.firebase.extractFirestoreException
import com.example.core.firebase.handleFirestoreError
import com.example.domain.model.MemoryCategory
import com.example.domain.model.MemoryConstraints
import com.example.domain.model.MemoryItem
import com.example.domain.model.MemorySource
import com.example.domain.model.UserProfileConstraints
import com.google.firebase.Firebase
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.auth
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.MetadataChanges
import com.google.firebase.firestore.Query
import com.google.firebase.firestore.snapshots
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.tasks.await

/**
 * Modular Cloud Firestore repository for UID-isolated persistent AI memories
 * at /users/{userId}/memories/{memoryId}.
 */
interface MemoryRepository {
    fun observeMemories(userId: String): Flow<List<MemoryItem>>

    suspend fun getMemoriesOnce(userId: String): Result<List<MemoryItem>>

    suspend fun createMemory(
        userId: String,
        category: MemoryCategory,
        content: String,
        normalizedKey: String,
        source: MemorySource,
        confidence: Double,
        pinned: Boolean,
        deterministicDocId: String? = null
    ): Result<MemoryItem>

    suspend fun updateMemory(
        userId: String,
        memoryId: String,
        category: MemoryCategory,
        content: String,
        normalizedKey: String,
        confidence: Double? = null,
        pinned: Boolean? = null
    ): Result<Unit>

    suspend fun deleteMemory(userId: String, memoryId: String): Result<Unit>

    suspend fun clearAllMemories(userId: String): Result<Int>

    suspend fun touchLastReferenced(userId: String, memoryIds: List<String>): Result<Unit>
}

class FirestoreMemoryRepository(
    private val db: FirebaseFirestore,
    private val auth: FirebaseAuth = Firebase.auth
) : MemoryRepository {

    constructor(context: Context) : this(
        db = FirestoreProvider.getDatabase(context.applicationContext),
        auth = Firebase.auth
    )

    private fun memoriesCollection(userId: String) =
        db.collection(UserProfileConstraints.COLLECTION_USERS)
            .document(userId)
            .collection(MemoryConstraints.SUBCOLLECTION_MEMORIES)

    private fun memoriesPath(userId: String): String =
        "${UserProfileConstraints.COLLECTION_USERS}/$userId/${MemoryConstraints.SUBCOLLECTION_MEMORIES}"

    private fun memoryDocPath(userId: String, memoryId: String): String =
        "${memoriesPath(userId)}/$memoryId"

    /**
     * Real-time synchronized memory stream ordered by latest update.
     * Matches firestore.rules: allow list on /users/{userId}/memories/{memoryId} checks isOwner(userId).
     */
    override fun observeMemories(userId: String): Flow<List<MemoryItem>> {
        val path = memoriesPath(userId)
        return memoriesCollection(userId)
            .orderBy("updatedAt", Query.Direction.DESCENDING)
            .limit(MemoryConstraints.DEFAULT_LIST_LIMIT)
            .snapshots(MetadataChanges.EXCLUDE)
            .map { querySnapshot ->
                querySnapshot.documents.mapNotNull { doc ->
                    doc.toObject(
                        MemoryItem::class.java,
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

    override suspend fun getMemoriesOnce(userId: String): Result<List<MemoryItem>> {
        val path = memoriesPath(userId)
        return try {
            requireSignedInOwner(userId)
            val snapshot = memoriesCollection(userId)
                .orderBy("updatedAt", Query.Direction.DESCENDING)
                .limit(MemoryConstraints.DEFAULT_LIST_LIMIT)
                .get()
                .await()

            val items = snapshot.documents.mapNotNull { doc ->
                doc.toObject(
                    MemoryItem::class.java,
                    DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                )
            }
            Result.success(items)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.LIST, path)
            Result.failure(e)
        }
    }

    override suspend fun createMemory(
        userId: String,
        category: MemoryCategory,
        content: String,
        normalizedKey: String,
        source: MemorySource,
        confidence: Double,
        pinned: Boolean,
        deterministicDocId: String?
    ): Result<MemoryItem> {
        val trimmedContent = content.trim()
        val boundedKey = normalizedKey.trim().take(MemoryConstraints.MAX_NORMALIZED_KEY_LENGTH)
        val clampedConfidence = confidence.coerceIn(0.0, 1.0)

        if (trimmedContent.length !in MemoryConstraints.MIN_CONTENT_LENGTH..MemoryConstraints.MAX_CONTENT_LENGTH) {
            return Result.failure(
                IllegalArgumentException(
                    "Memory content must be ${MemoryConstraints.MIN_CONTENT_LENGTH}..${MemoryConstraints.MAX_CONTENT_LENGTH} characters."
                )
            )
        }
        if (boundedKey.isEmpty()) {
            return Result.failure(IllegalArgumentException("Memory normalizedKey cannot be blank."))
        }

        val docRef = if (!deterministicDocId.isNullOrBlank()) {
            memoriesCollection(userId).document(deterministicDocId)
        } else {
            memoriesCollection(userId).document()
        }
        val path = memoryDocPath(userId, docRef.id)

        return try {
            requireSignedInOwner(userId)

            // Exact keyset aligned 1:1 with isValidMemoryItem in firestore.rules (NEVER include 'id')
            val payload = mapOf<String, Any>(
                "uid" to userId,
                "category" to category.name,
                "content" to trimmedContent,
                "normalizedKey" to boundedKey,
                "source" to source.name,
                "confidence" to clampedConfidence,
                "pinned" to pinned,
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp(),
                "lastReferencedAt" to FieldValue.serverTimestamp()
            )

            docRef.set(payload).await()

            Result.success(
                MemoryItem(
                    id = docRef.id,
                    uid = userId,
                    category = category.name,
                    content = trimmedContent,
                    normalizedKey = boundedKey,
                    source = source.name,
                    confidence = clampedConfidence,
                    pinned = pinned
                )
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, path)
            Result.failure(e)
        }
    }

    override suspend fun updateMemory(
        userId: String,
        memoryId: String,
        category: MemoryCategory,
        content: String,
        normalizedKey: String,
        confidence: Double?,
        pinned: Boolean?
    ): Result<Unit> {
        val path = memoryDocPath(userId, memoryId)
        val trimmedContent = content.trim()
        val boundedKey = normalizedKey.trim().take(MemoryConstraints.MAX_NORMALIZED_KEY_LENGTH)

        if (trimmedContent.length !in MemoryConstraints.MIN_CONTENT_LENGTH..MemoryConstraints.MAX_CONTENT_LENGTH) {
            return Result.failure(
                IllegalArgumentException(
                    "Memory content must be ${MemoryConstraints.MIN_CONTENT_LENGTH}..${MemoryConstraints.MAX_CONTENT_LENGTH} characters."
                )
            )
        }

        val updates = mutableMapOf<String, Any>(
            "category" to category.name,
            "content" to trimmedContent,
            "normalizedKey" to boundedKey,
            "updatedAt" to FieldValue.serverTimestamp(),
            "lastReferencedAt" to FieldValue.serverTimestamp()
        )
        confidence?.let { updates["confidence"] = it.coerceIn(0.0, 1.0) }
        pinned?.let { updates["pinned"] = it }

        return try {
            requireSignedInOwner(userId)
            memoriesCollection(userId).document(memoryId).update(updates).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    override suspend fun deleteMemory(userId: String, memoryId: String): Result<Unit> {
        val path = memoryDocPath(userId, memoryId)
        return try {
            requireSignedInOwner(userId)
            memoriesCollection(userId).document(memoryId).delete().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, path)
            Result.failure(e)
        }
    }

    /**
     * Deletes all documents in /users/{userId}/memories in safe WriteBatches (<= 450 ops per batch).
     * Used both for "Clear All Memories" and permanent account deletion cleanup.
     */
    override suspend fun clearAllMemories(userId: String): Result<Int> {
        val path = memoriesPath(userId)
        return try {
            requireSignedInOwner(userId)
            var deletedCount = 0
            while (true) {
                val snapshot = memoriesCollection(userId).limit(400).get().await()
                if (snapshot.isEmpty) break
                val batch = db.batch()
                snapshot.documents.forEach { doc ->
                    batch.delete(doc.reference)
                    deletedCount++
                }
                batch.commit().await()
            }
            Result.success(deletedCount)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, path)
            Result.failure(e)
        }
    }

    override suspend fun touchLastReferenced(userId: String, memoryIds: List<String>): Result<Unit> {
        val validIds = memoryIds.filter { it.isNotBlank() }.distinct().take(10)
        if (validIds.isEmpty()) return Result.success(Unit)
        val path = memoriesPath(userId)
        return try {
            requireSignedInOwner(userId)
            val batch = db.batch()
            validIds.forEach { id ->
                batch.update(
                    memoriesCollection(userId).document(id),
                    mapOf("lastReferencedAt" to FieldValue.serverTimestamp())
                )
            }
            batch.commit().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    private fun requireSignedInOwner(expectedUserId: String) {
        val currentUid = auth.currentUser?.uid
        check(!currentUid.isNullOrBlank()) {
            "User must be authenticated before accessing Cloud Firestore memories."
        }
        require(currentUid == expectedUserId) {
            "Authenticated UID does not match requested memory collection."
        }
    }
}
