package com.example.data.user

import com.example.core.supabase.SupabaseHttpClient
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import org.json.JSONObject

/**
 * Domain representation of a UID-isolated structured application data entry stored in
 * Supabase `public.user_app_data`.
 */
data class UserAppDataRecord(
    val id: String = "",
    val userId: String,
    val dataKey: String,
    val payloadJson: String = "{}",
    val createdAtMillis: Long? = null,
    val updatedAtMillis: Long? = null
)

/**
 * Contract for UID-isolated user-specific application data persistence.
 */
interface UserAppDataRepository {
    fun observeAll(uid: String): Flow<List<UserAppDataRecord>>
    suspend fun fetchAll(uid: String): Result<List<UserAppDataRecord>>
    suspend fun upsertEntry(uid: String, dataKey: String, payload: JSONObject): Result<UserAppDataRecord>
    suspend fun deleteEntry(uid: String, dataKey: String): Result<Unit>
    fun clearCache()
}

/**
 * Supabase PostgreSQL implementation backed by `public.user_app_data` with strict RLS
 * (`auth.uid() = user_id`).
 */
class SupabaseUserAppDataRepository(
    private val httpClient: SupabaseHttpClient
) : UserAppDataRepository {

    private val cacheByUid = MutableStateFlow<Map<String, List<UserAppDataRecord>>>(emptyMap())

    override fun observeAll(uid: String): Flow<List<UserAppDataRecord>> =
        cacheByUid.map { it[uid].orEmpty() }

    override suspend fun fetchAll(uid: String): Result<List<UserAppDataRecord>> = runCatching {
        val rows = httpClient.postgrestGetArray(
            table = TABLE_USER_APP_DATA,
            queryParams = listOf(
                "user_id" to "eq.$uid",
                "order" to "updated_at.desc"
            )
        )
        val records = buildList {
            for (i in 0 until rows.length()) {
                val obj = rows.optJSONObject(i) ?: continue
                add(parseRecord(obj, fallbackUid = uid))
            }
        }
        cacheByUid.update { it + (uid to records) }
        records
    }

    override suspend fun upsertEntry(
        uid: String,
        dataKey: String,
        payload: JSONObject
    ): Result<UserAppDataRecord> = runCatching {
        val sanitizedKey = dataKey.trim()
        require(sanitizedKey.length in 1..120) { "dataKey must be between 1 and 120 characters." }

        val row = httpClient.postgrestInsertOrUpsert(
            table = TABLE_USER_APP_DATA,
            payload = JSONObject()
                .put("user_id", uid)
                .put("data_key", sanitizedKey)
                .put("payload", payload),
            upsert = true,
            onConflict = "user_id,data_key"
        )
        val saved = parseRecord(row, fallbackUid = uid)
        cacheByUid.update { current ->
            val updated = current[uid].orEmpty()
                .filterNot { it.dataKey == saved.dataKey }
                .let { listOf(saved) + it }
            current + (uid to updated)
        }
        saved
    }

    override suspend fun deleteEntry(uid: String, dataKey: String): Result<Unit> = runCatching {
        val sanitizedKey = dataKey.trim()
        require(sanitizedKey.isNotEmpty()) { "dataKey cannot be blank." }
        httpClient.postgrestDelete(
            table = TABLE_USER_APP_DATA,
            queryParams = listOf(
                "user_id" to "eq.$uid",
                "data_key" to "eq.$sanitizedKey"
            )
        )
        cacheByUid.update { current ->
            val remaining = current[uid].orEmpty().filterNot { it.dataKey == sanitizedKey }
            current + (uid to remaining)
        }
    }

    override fun clearCache() {
        cacheByUid.value = emptyMap()
    }

    private fun parseRecord(obj: JSONObject, fallbackUid: String): UserAppDataRecord {
        val payloadObj = obj.optJSONObject("payload") ?: JSONObject()
        return UserAppDataRecord(
            id = obj.optString("id"),
            userId = obj.optString("user_id").ifBlank { fallbackUid },
            dataKey = obj.optString("data_key"),
            payloadJson = payloadObj.toString(),
            createdAtMillis = SupabaseHttpClient.parseIsoTimestampMillis(obj.optString("created_at")),
            updatedAtMillis = SupabaseHttpClient.parseIsoTimestampMillis(obj.optString("updated_at"))
        )
    }

    companion object {
        const val TABLE_USER_APP_DATA = "user_app_data"
    }
}
