package com.example

import com.example.core.ai.AiChatTurn
import com.example.core.ai.ByokAnthropicAdapter
import com.example.core.ai.ByokGeminiAdapter
import com.example.core.ai.ByokOpenAiAdapter
import com.example.core.ai.ByokOpenRouterAdapter
import com.example.core.ai.FreeTierGeminiAdapter
import com.example.core.ai.MultiProviderAiClient
import com.example.core.diagnostics.VeltrixDiagnostics
import com.example.core.security.ByokKeyVault
import com.example.core.security.EncryptedByokKeyVault
import com.example.core.security.JvmAesGcmCipher
import com.example.core.supabase.SupabaseConfig
import com.example.core.supabase.SupabaseHttpClient
import com.example.core.supabase.SupabaseSession
import com.example.core.supabase.SupabaseSessionStore
import com.example.data.ai.AiProviderPreferencesRepository
import com.example.data.ai.SupabaseAiProviderPreferencesRepository
import com.example.data.user.UserAppDataRecord
import com.example.data.user.UserAppDataRepository
import com.example.domain.model.AiAccessMode
import com.example.domain.model.AiModelCatalog
import com.example.domain.model.AiProvider
import com.example.domain.model.AiProviderException
import com.example.domain.model.AuthenticatedUser
import com.example.domain.model.KeyValidationResult
import com.example.domain.model.UserAiPreferences
import com.example.ui.ai.AiProviderViewModel
import java.io.File
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class MultiProviderAndZeroBudgetTest {

    private val testDispatcher = UnconfinedTestDispatcher()

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private suspend fun <T> Flow<T>.awaitState(predicate: (T) -> Boolean): T =
        withTimeout(5_000L) { first(predicate) }

    private fun buildMockClient(handler: (Request) -> Response): OkHttpClient =
        OkHttpClient.Builder()
            .addInterceptor(Interceptor { chain -> handler(chain.request()) })
            .build()

    private fun jsonHttpResponse(
        request: Request,
        code: Int,
        body: String,
        contentType: String = "application/json"
    ): Response = Response.Builder()
        .request(request)
        .protocol(Protocol.HTTP_1_1)
        .code(code)
        .message("HTTP $code")
        .body(body.toResponseBody(contentType.toMediaType()))
        .build()

    private fun createAuthenticatedSupabaseHttpClient(
        uid: String = "user-free-001",
        handler: (Request) -> Response
    ): SupabaseHttpClient {
        val context = RuntimeEnvironment.getApplication()
        val sessionStore = SupabaseSessionStore(context)
        kotlinx.coroutines.runBlocking {
            sessionStore.saveSession(
                SupabaseSession(
                    accessToken = "test-access-token-$uid",
                    refreshToken = "test-refresh-token-$uid",
                    expiresAtEpochSec = (System.currentTimeMillis() / 1000L) + 3600L,
                    user = AuthenticatedUser(
                        uid = uid,
                        displayName = "Test User",
                        email = "$uid@veltrix.ai",
                        photoUrl = null,
                        isEmailVerified = true
                    )
                )
            )
        }
        val config = SupabaseConfig(
            url = "https://vkgqznryahkwoylzbtvw.supabase.co",
            anonKey = "sb_publishable_test_key"
        )
        return SupabaseHttpClient(
            config = config,
            sessionStore = sessionStore,
            okHttpClient = buildMockClient(handler)
        )
    }

    private class InMemoryPrefsRepo(
        initial: Map<String, UserAiPreferences> = emptyMap()
    ) : AiProviderPreferencesRepository {
        private val persisted = initial.toMutableMap()
        private val memoryCache = initial.toMutableMap()
        private val flows = mutableMapOf<String, MutableStateFlow<UserAiPreferences>>()

        override fun observePreferences(uid: String): Flow<UserAiPreferences> =
            flows.getOrPut(uid) { MutableStateFlow(persisted[uid] ?: UserAiPreferences()) }.asStateFlow()

        override suspend fun getPreferences(uid: String): UserAiPreferences =
            memoryCache[uid] ?: persisted[uid]?.also { memoryCache[uid] = it } ?: UserAiPreferences()

        override suspend fun syncFromCloud(uid: String): UserAiPreferences = getPreferences(uid)

        override suspend fun savePreferences(uid: String, preferences: UserAiPreferences): Result<Unit> {
            persisted[uid] = preferences
            memoryCache[uid] = preferences
            flows.getOrPut(uid) { MutableStateFlow(preferences) }.value = preferences
            return Result.success(Unit)
        }

        override fun clearMemoryCache() {
            memoryCache.clear()
        }
    }

    private class InMemoryKeyVault : ByokKeyVault {
        private val keys = mutableMapOf<String, String>()
        private val flows = mutableMapOf<String, MutableStateFlow<Map<AiProvider, String>>>()

        private fun snapshotFor(uid: String): Map<AiProvider, String> =
            AiProvider.entries.mapNotNull { p ->
                keys["$uid:${p.id}"]?.let { p to ByokKeyVault.maskKeyForDisplay(it) }
            }.toMap()

        override fun observeConfiguredKeys(uid: String): Flow<Map<AiProvider, String>> =
            flows.getOrPut(uid) { MutableStateFlow(snapshotFor(uid)) }.asStateFlow()

        override suspend fun saveApiKey(uid: String, provider: AiProvider, rawApiKey: String) {
            keys["$uid:${provider.id}"] = rawApiKey.trim()
            flows.getOrPut(uid) { MutableStateFlow(emptyMap()) }.value = snapshotFor(uid)
        }

        override suspend fun getApiKey(uid: String, provider: AiProvider): String? =
            keys["$uid:${provider.id}"]

        override suspend fun hasApiKey(uid: String, provider: AiProvider): Boolean =
            keys.containsKey("$uid:${provider.id}")

        override suspend fun getMaskedHint(uid: String, provider: AiProvider): String? =
            keys["$uid:${provider.id}"]?.let { ByokKeyVault.maskKeyForDisplay(it) }

        override suspend fun deleteApiKey(uid: String, provider: AiProvider) {
            keys.remove("$uid:${provider.id}")
            flows.getOrPut(uid) { MutableStateFlow(emptyMap()) }.value = snapshotFor(uid)
        }

        override suspend fun deleteAllKeysForUser(uid: String) {
            keys.keys.removeIf { it.startsWith("$uid:") }
            flows.getOrPut(uid) { MutableStateFlow(emptyMap()) }.value = emptyMap()
        }
    }

    private class FakeCloudAppDataRepo : UserAppDataRepository {
        val recordsByUid = mutableMapOf<String, MutableMap<String, UserAppDataRecord>>()
        private val flows = mutableMapOf<String, MutableStateFlow<List<UserAppDataRecord>>>()

        override fun observeAll(uid: String): Flow<List<UserAppDataRecord>> =
            flows.getOrPut(uid) { MutableStateFlow(recordsByUid[uid]?.values?.toList().orEmpty()) }.asStateFlow()

        override suspend fun fetchAll(uid: String): Result<List<UserAppDataRecord>> =
            Result.success(recordsByUid[uid]?.values?.toList().orEmpty())

        override suspend fun upsertEntry(
            uid: String,
            dataKey: String,
            payload: JSONObject
        ): Result<UserAppDataRecord> {
            val rec = UserAppDataRecord(
                id = "rec-$dataKey",
                userId = uid,
                dataKey = dataKey,
                payloadJson = payload.toString(),
                updatedAtMillis = System.currentTimeMillis()
            )
            recordsByUid.getOrPut(uid) { mutableMapOf() }[dataKey] = rec
            flows.getOrPut(uid) { MutableStateFlow(emptyList()) }.value = recordsByUid[uid]?.values?.toList().orEmpty()
            return Result.success(rec)
        }

        override suspend fun deleteEntry(uid: String, dataKey: String): Result<Unit> {
            recordsByUid[uid]?.remove(dataKey)
            flows.getOrPut(uid) { MutableStateFlow(emptyList()) }.value = recordsByUid[uid]?.values?.toList().orEmpty()
            return Result.success(Unit)
        }

        override fun clearCache() {
            // Keep persisted cloud map intact to simulate cloud persistence across logout/login
        }
    }

    // ------------------------------------------------------------------------
    // 1. Free-Tier Gemini Requests, Quota Status, Rate Limits, Quotas & Kill Switch
    // ------------------------------------------------------------------------

    @Test
    fun `Free Tier routes streaming requests to ai-router and parses quota snapshot`() = runBlocking {
        var requestedPath = ""
        val http = createAuthenticatedSupabaseHttpClient("uid-free-1") { req ->
            requestedPath = req.url.encodedPath
            val bodyString = okio.Buffer().also { req.body?.writeTo(it) }.readUtf8()
            if (bodyString.contains("\"quota_status\"")) {
                jsonHttpResponse(
                    req,
                    200,
                    """{"freeTierEnabled":true,"dailyUsed":4,"dailyLimit":30,"monthlyUsed":19,"monthlyLimit":300,"rateLimitWindowSeconds":60,"rateLimitMaxRequests":8,"availableFreeModels":["gemini-2.5-flash","gemini-2.5-flash-lite"],"providerConfigured":true}"""
                )
            } else {
                val sse = """
                    data: {"candidates":[{"content":{"parts":[{"text":"Hello from "}]}}]}

                    data: {"candidates":[{"content":{"parts":[{"text":"VELTRIX Free Tier!"}]}}]}

                """.trimIndent()
                jsonHttpResponse(req, 200, sse, "text/event-stream")
            }
        }

        val freeAdapter = FreeTierGeminiAdapter(http)
        val prefsRepo = InMemoryPrefsRepo(
            mapOf("uid-free-1" to UserAiPreferences(accessMode = AiAccessMode.FREE_TIER))
        )
        val client = MultiProviderAiClient(
            userUid = "uid-free-1",
            preferencesRepository = prefsRepo,
            keyVault = InMemoryKeyVault(),
            freeTierAdapter = freeAdapter
        )

        val chunks = client.streamAssistantResponse(
            userPrompt = "Hi VELTRIX",
            systemInstruction = "Be concise",
            recentTurns = listOf(AiChatTurn("Prev", "Reply"))
        ).toList()

        assertTrue(requestedPath.endsWith("/functions/v1/ai-router"))
        assertEquals("Hello from VELTRIX Free Tier!", chunks.joinToString(""))

        val quota = client.fetchFreeTierQuota().getOrThrow()
        assertTrue(quota.freeTierEnabled)
        assertEquals(26, quota.dailyRemaining)
        assertEquals(281, quota.monthlyRemaining)
    }

    @Test
    fun `Free Tier blocks paid models BEFORE network call and maps server rate-limit, daily-monthly quota, and kill switch`() = runBlocking {
        var networkCalls = 0
        val prefsRepo = InMemoryPrefsRepo(
            mapOf(
                "uid-guard" to UserAiPreferences(
                    accessMode = AiAccessMode.FREE_TIER,
                    selectedProvider = AiProvider.GEMINI,
                    selectedModelId = "gemini-2.5-pro" // Paid / BYOK-only model
                )
            )
        )
        val httpBlocked = createAuthenticatedSupabaseHttpClient("uid-guard") { req ->
            networkCalls++
            jsonHttpResponse(req, 200, "{}")
        }
        val clientBlocked = MultiProviderAiClient(
            userUid = "uid-guard",
            preferencesRepository = prefsRepo,
            keyVault = InMemoryKeyVault(),
            freeTierAdapter = FreeTierGeminiAdapter(httpBlocked)
        )

        val paidErr = runCatching {
            clientBlocked.streamAssistantResponse("test", "sys", emptyList()).toList()
        }.exceptionOrNull()
        assertTrue("Expected PaidModelBlockedException, got $paidErr", paidErr is AiProviderException.PaidModelBlockedException)
        assertEquals("Paid model must be blocked BEFORE network call", 0, networkCalls)

        // Now test server-side 429 RATE_LIMITED, DAILY_QUOTA_EXHAUSTED, MONTHLY_QUOTA_EXHAUSTED, and 503 FREE_TIER_DISABLED
        prefsRepo.savePreferences("uid-guard", UserAiPreferences(accessMode = AiAccessMode.FREE_TIER))

        val errorCases = listOf(
            Triple(429, """{"error":"Slow down","reason":"RATE_LIMITED","retryAfterSeconds":42}""", AiProviderException.RateLimitedException::class.java),
            Triple(429, """{"error":"Daily limit hit","reason":"DAILY_QUOTA_EXHAUSTED"}""", AiProviderException.QuotaExhaustedException::class.java),
            Triple(429, """{"error":"Monthly limit hit","reason":"MONTHLY_QUOTA_EXHAUSTED"}""", AiProviderException.QuotaExhaustedException::class.java),
            Triple(503, """{"error":"Paused by owner","reason":"FREE_TIER_DISABLED"}""", AiProviderException.FreeTierDisabledException::class.java),
            Triple(502, """{"error":"Upstream outage","reason":"GEMINI_UPSTREAM_ERROR"}""", AiProviderException.ProviderOutageException::class.java)
        )

        for ((status, payload, expectedClass) in errorCases) {
            val httpErr = createAuthenticatedSupabaseHttpClient("uid-guard") { req ->
                jsonHttpResponse(req, status, payload)
            }
            val errClient = MultiProviderAiClient(
                userUid = "uid-guard",
                preferencesRepository = prefsRepo,
                keyVault = InMemoryKeyVault(),
                freeTierAdapter = FreeTierGeminiAdapter(httpErr)
            )
            val thrown = runCatching {
                errClient.streamAssistantResponse("hello", "sys", emptyList()).toList()
            }.exceptionOrNull()
            assertNotNull("Expected $expectedClass for $payload", thrown)
            assertTrue(
                "Expected ${expectedClass.simpleName} for $payload but got ${thrown?.javaClass?.simpleName}",
                expectedClass.isInstance(thrown)
            )
        }
    }

    // ------------------------------------------------------------------------
    // 2. BYOK Across All 4 Providers (Gemini, OpenAI, Anthropic, OpenRouter)
    // ------------------------------------------------------------------------

    @Test
    fun `BYOK streams and validates keys cleanly for Google Gemini, OpenAI, Anthropic, and OpenRouter`() = runBlocking {
        // Gemini BYOK
        val geminiAdapter = ByokGeminiAdapter(buildMockClient { req ->
            if (req.method == "GET") {
                jsonHttpResponse(req, 200, """{"models":[{"name":"models/gemini-2.5-flash"}]}""")
            } else {
                assertEquals("AIzaTestGeminiByok1234567890", req.header("x-goog-api-key"))
                jsonHttpResponse(
                    req,
                    200,
                    "data: {\"candidates\":[{\"content\":{\"parts\":[{\"text\":\"Gemini BYOK OK\"}]}}]}\n\n",
                    "text/event-stream"
                )
            }
        })
        assertTrue(geminiAdapter.validateApiKey("AIzaTestGeminiByok1234567890") is KeyValidationResult.Valid)

        // OpenAI BYOK
        val openAiAdapter = ByokOpenAiAdapter(buildMockClient { req ->
            assertEquals("Bearer sk-proj-TestOpenAiKey123456", req.header("Authorization"))
            if (req.method == "GET") {
                jsonHttpResponse(req, 200, """{"data":[{"id":"gpt-4o-mini"}]}""")
            } else {
                jsonHttpResponse(
                    req,
                    200,
                    "data: {\"choices\":[{\"delta\":{\"content\":\"OpenAI BYOK OK\"}}]}\n\ndata: [DONE]\n\n",
                    "text/event-stream"
                )
            }
        })
        assertTrue(openAiAdapter.validateApiKey("sk-proj-TestOpenAiKey123456") is KeyValidationResult.Valid)

        // Anthropic BYOK
        val anthropicAdapter = ByokAnthropicAdapter(buildMockClient { req ->
            assertEquals("sk-ant-TestAnthropicKey123456", req.header("x-api-key"))
            assertEquals("2023-06-01", req.header("anthropic-version"))
            if (req.method == "GET") {
                jsonHttpResponse(req, 200, """{"data":[{"id":"claude-sonnet-4-20250514"}]}""")
            } else {
                jsonHttpResponse(
                    req,
                    200,
                    "data: {\"type\":\"content_block_delta\",\"delta\":{\"type\":\"text_delta\",\"text\":\"Anthropic BYOK OK\"}}\n\n",
                    "text/event-stream"
                )
            }
        })
        assertTrue(anthropicAdapter.validateApiKey("sk-ant-TestAnthropicKey123456") is KeyValidationResult.Valid)

        // OpenRouter BYOK
        val openRouterAdapter = ByokOpenRouterAdapter(buildMockClient { req ->
            assertEquals("Bearer sk-or-v1-TestOpenRouterKey123456", req.header("Authorization"))
            if (req.method == "GET") {
                jsonHttpResponse(req, 200, """{"data":{"label":"veltrix-test"}}""")
            } else {
                jsonHttpResponse(
                    req,
                    200,
                    "data: {\"choices\":[{\"delta\":{\"content\":\"OpenRouter BYOK OK\"}}]}\n\ndata: [DONE]\n\n",
                    "text/event-stream"
                )
            }
        })
        assertTrue(openRouterAdapter.validateApiKey("sk-or-v1-TestOpenRouterKey123456") is KeyValidationResult.Valid)

        val vault = InMemoryKeyVault()
        vault.saveApiKey("uid-byok", AiProvider.GEMINI, "AIzaTestGeminiByok1234567890")
        vault.saveApiKey("uid-byok", AiProvider.OPENAI, "sk-proj-TestOpenAiKey123456")
        vault.saveApiKey("uid-byok", AiProvider.ANTHROPIC, "sk-ant-TestAnthropicKey123456")
        vault.saveApiKey("uid-byok", AiProvider.OPENROUTER, "sk-or-v1-TestOpenRouterKey123456")

        var freeTierInvocations = 0
        val freeAdapter = FreeTierGeminiAdapter(
            createAuthenticatedSupabaseHttpClient("uid-byok") { req ->
                freeTierInvocations++
                jsonHttpResponse(req, 200, "{}")
            }
        )

        val prefsRepo = InMemoryPrefsRepo()
        val client = MultiProviderAiClient(
            userUid = "uid-byok",
            preferencesRepository = prefsRepo,
            keyVault = vault,
            freeTierAdapter = freeAdapter,
            byokAdapters = mapOf(
                AiProvider.GEMINI to geminiAdapter,
                AiProvider.OPENAI to openAiAdapter,
                AiProvider.ANTHROPIC to anthropicAdapter,
                AiProvider.OPENROUTER to openRouterAdapter
            )
        )

        val providerExpectations = listOf(
            Triple(AiProvider.GEMINI, "gemini-2.5-pro", "Gemini BYOK OK"),
            Triple(AiProvider.OPENAI, "gpt-4o-mini", "OpenAI BYOK OK"),
            Triple(AiProvider.ANTHROPIC, "claude-sonnet-4-20250514", "Anthropic BYOK OK"),
            Triple(AiProvider.OPENROUTER, "openai/gpt-4o-mini", "OpenRouter BYOK OK")
        )
        for ((provider, modelId, expectedReply) in providerExpectations) {
            prefsRepo.savePreferences(
                "uid-byok",
                UserAiPreferences(
                    accessMode = AiAccessMode.BYOK,
                    selectedProvider = provider,
                    selectedModelId = modelId
                )
            )
            val reply = client.streamAssistantResponse("Hello", "System", emptyList()).toList().joinToString("")
            assertEquals(expectedReply, reply)
        }
        assertEquals("BYOK requests must NEVER hit VELTRIX Free Tier backend", 0, freeTierInvocations)
    }

    // ------------------------------------------------------------------------
    // 3. Invalid/Revoked Keys, Outages, Network Failures & ZERO Silent Fallback
    // ------------------------------------------------------------------------

    @Test
    fun `BYOK invalid key, revoked key, provider outage, and network failure NEVER fall back to VELTRIX Free Tier`() = runBlocking {
        var freeTierHits = 0
        val freeAdapter = FreeTierGeminiAdapter(
            createAuthenticatedSupabaseHttpClient("uid-nofallback") { req ->
                freeTierHits++
                jsonHttpResponse(req, 200, "{}")
            }
        )

        val revokedOpenAi = ByokOpenAiAdapter(buildMockClient { req ->
            jsonHttpResponse(req, 401, """{"error":{"message":"Incorrect API key provided or key revoked."}}""")
        })
        val outageAnthropic = ByokAnthropicAdapter(buildMockClient { req ->
            jsonHttpResponse(req, 503, """{"error":{"message":"Overloaded"}}""")
        })
        val networkBrokenOpenRouter = ByokOpenRouterAdapter(buildMockClient {
            throw IOException("Simulated airplane mode")
        })

        // Validate key rejection
        val invalidValidation = revokedOpenAi.validateApiKey("sk-proj-RevokedKey12345")
        assertTrue(invalidValidation is KeyValidationResult.Invalid)
        assertTrue((invalidValidation as KeyValidationResult.Invalid).isRevokedOrExpired)

        val vault = InMemoryKeyVault()
        vault.saveApiKey("uid-nofallback", AiProvider.OPENAI, "sk-proj-RevokedKey12345")
        vault.saveApiKey("uid-nofallback", AiProvider.ANTHROPIC, "sk-ant-OutageKey12345")
        vault.saveApiKey("uid-nofallback", AiProvider.OPENROUTER, "sk-or-v1-NetKey12345")

        val prefsRepo = InMemoryPrefsRepo()
        val client = MultiProviderAiClient(
            userUid = "uid-nofallback",
            preferencesRepository = prefsRepo,
            keyVault = vault,
            freeTierAdapter = freeAdapter,
            byokAdapters = mapOf(
                AiProvider.GEMINI to ByokGeminiAdapter(),
                AiProvider.OPENAI to revokedOpenAi,
                AiProvider.ANTHROPIC to outageAnthropic,
                AiProvider.OPENROUTER to networkBrokenOpenRouter
            )
        )

        // Missing key for Gemini in BYOK -> MissingApiKeyException, zero Free Tier hits
        prefsRepo.savePreferences("uid-nofallback", UserAiPreferences(AiAccessMode.BYOK, AiProvider.GEMINI, "gemini-2.5-flash"))
        val missingErr = runCatching { client.streamAssistantResponse("Hi", "Sys", emptyList()).toList() }.exceptionOrNull()
        assertTrue(missingErr is AiProviderException.MissingApiKeyException)

        // Revoked OpenAI key -> InvalidApiKeyException, zero Free Tier hits
        prefsRepo.savePreferences("uid-nofallback", UserAiPreferences(AiAccessMode.BYOK, AiProvider.OPENAI, "gpt-4o-mini"))
        val invalidErr = runCatching { client.streamAssistantResponse("Hi", "Sys", emptyList()).toList() }.exceptionOrNull()
        assertTrue(invalidErr is AiProviderException.InvalidApiKeyException)

        // Outage on Anthropic -> ProviderOutageException, zero Free Tier hits
        prefsRepo.savePreferences("uid-nofallback", UserAiPreferences(AiAccessMode.BYOK, AiProvider.ANTHROPIC, "claude-sonnet-4-20250514"))
        val outageErr = runCatching { client.streamAssistantResponse("Hi", "Sys", emptyList()).toList() }.exceptionOrNull()
        assertTrue(outageErr is AiProviderException.ProviderOutageException)

        // Network failure on OpenRouter -> IOException, zero Free Tier hits
        prefsRepo.savePreferences("uid-nofallback", UserAiPreferences(AiAccessMode.BYOK, AiProvider.OPENROUTER, "openai/gpt-4o-mini"))
        val netErr = runCatching { client.streamAssistantResponse("Hi", "Sys", emptyList()).toList() }.exceptionOrNull()
        assertTrue(netErr is IOException)

        assertEquals("BYOK failures must NEVER silently fall back to VELTRIX Free Tier", 0, freeTierHits)
    }

    // ------------------------------------------------------------------------
    // 4. Local AES-256-GCM Encryption, Deletion & Diagnostics Secret Redaction
    // ------------------------------------------------------------------------

    @Test
    fun `EncryptedByokKeyVault encrypts keys with AES-256-GCM, isolates users, deletes cleanly, and never exposes plaintext`() = runBlocking {
        val context = RuntimeEnvironment.getApplication()
        val cipher = JvmAesGcmCipher()
        val vault = EncryptedByokKeyVault(context, cipher)
        val rawSecret = "sk-proj-SuperSecretByokKey9876543210"

        // Verify direct cipher output is versioned ciphertext without plaintext
        val encrypted = cipher.encrypt(rawSecret)
        assertTrue(encrypted.startsWith("v1:"))
        assertFalse(encrypted.contains(rawSecret))
        assertEquals(rawSecret, cipher.decrypt(encrypted))

        vault.saveApiKey("uid-alpha", AiProvider.OPENAI, rawSecret)
        val rawStoredCiphertext = vault.readRawStoredCiphertextForTest("uid-alpha", AiProvider.OPENAI)
        assertNotNull(rawStoredCiphertext)
        assertTrue(rawStoredCiphertext!!.startsWith("v1:"))
        assertFalse("Raw DataStore payload must NEVER contain plaintext key", rawStoredCiphertext.contains(rawSecret))

        val hint = vault.getMaskedHint("uid-alpha", AiProvider.OPENAI)
        assertNotNull(hint)
        assertFalse("Masked hint must never reveal full key", hint!!.contains("SuperSecret"))
        assertTrue(hint.endsWith("3210"))
        assertEquals(rawSecret, vault.getApiKey("uid-alpha", AiProvider.OPENAI))
        assertNull("User isolation: uid-beta must not see uid-alpha key", vault.getApiKey("uid-beta", AiProvider.OPENAI))

        // Delete key cleanly
        vault.deleteApiKey("uid-alpha", AiProvider.OPENAI)
        assertNull(vault.getApiKey("uid-alpha", AiProvider.OPENAI))
        assertFalse(vault.hasApiKey("uid-alpha", AiProvider.OPENAI))

        // Verify diagnostics sanitizer scrubs all 4 provider key formats
        val sanitized = VeltrixDiagnostics.sanitizeForLog(
            "keys: sk-proj-AbCdEf1234567890 sk-ant-api03-XyZ987654321 sk-or-v1-1234567890abcdef AIzaSyD1234567890abcdefghijk"
        )
        assertFalse(sanitized.contains("sk-proj-"))
        assertFalse(sanitized.contains("sk-ant-"))
        assertFalse(sanitized.contains("sk-or-"))
        assertFalse(sanitized.contains("AIzaSy"))
    }

    // ------------------------------------------------------------------------
    // 5. Mode Switching, Unsaved-Change Confirmation & Logout/Login Persistence
    // ------------------------------------------------------------------------

    @Test
    fun `AiProviderViewModel handles mode switch confirmation, onboarding acknowledgement, and logout-login persistence`() = runBlocking {
        val context = RuntimeEnvironment.getApplication()
        val cloudRepo = FakeCloudAppDataRepo()
        val prefsRepo = SupabaseAiProviderPreferencesRepository(context, cloudRepo)
        val vault = InMemoryKeyVault()

        val validOpenAi = ByokOpenAiAdapter(buildMockClient { req ->
            jsonHttpResponse(req, 200, """{"data":[{"id":"gpt-4o-mini"}]}""")
        })
        val freeAdapter = FreeTierGeminiAdapter(
            createAuthenticatedSupabaseHttpClient("uid-persist") { req ->
                jsonHttpResponse(
                    req,
                    200,
                    """{"freeTierEnabled":true,"dailyUsed":1,"dailyLimit":30,"monthlyUsed":5,"monthlyLimit":300,"rateLimitWindowSeconds":60,"rateLimitMaxRequests":8,"availableFreeModels":["gemini-2.5-flash","gemini-2.5-flash-lite"],"providerConfigured":true}"""
                )
            }
        )
        val aiClient = MultiProviderAiClient(
            userUid = "uid-persist",
            preferencesRepository = prefsRepo,
            keyVault = vault,
            freeTierAdapter = freeAdapter,
            byokAdapters = mapOf(
                AiProvider.GEMINI to ByokGeminiAdapter(),
                AiProvider.OPENAI to validOpenAi,
                AiProvider.ANTHROPIC to ByokAnthropicAdapter(),
                AiProvider.OPENROUTER to ByokOpenRouterAdapter()
            )
        )

        val vm = AiProviderViewModel("uid-persist", prefsRepo, vault, aiClient)
        vm.uiState.awaitState { !it.isLoading }

        // First login shows post-login access choice
        assertTrue(vm.uiState.value.showPostLoginAccessChoice)

        // Choose Free Tier -> shows exact Free Tier notice once
        vm.choosePostLoginAccessOption(AiAccessMode.FREE_TIER)
        vm.uiState.awaitState { it.activeOnboardingNoticeMode == AiAccessMode.FREE_TIER }
        assertFalse(vm.uiState.value.showPostLoginAccessChoice)

        // Acknowledge notice -> saved
        vm.acknowledgeOnboardingNotice()
        vm.uiState.awaitState { it.preferences.freeTierNoticeAcknowledged }
        assertNull(vm.uiState.value.activeOnboardingNoticeMode)

        // Switch to BYOK -> select OpenAI -> enter draft key -> attempt switch back to Free Tier
        vm.requestAccessModeSwitch(AiAccessMode.BYOK)
        vm.uiState.awaitState { it.preferences.accessMode == AiAccessMode.BYOK }
        vm.acknowledgeOnboardingNotice()
        vm.uiState.awaitState { it.preferences.byokNoticeAcknowledged }
        vm.selectProvider(AiProvider.OPENAI)
        vm.uiState.awaitState { it.preferences.selectedProvider == AiProvider.OPENAI }

        vm.onDraftApiKeyChanged("sk-proj-UnsavedDraft12345678")
        vm.requestAccessModeSwitch(AiAccessMode.FREE_TIER)
        // Must prompt confirmation instead of losing unsaved key silently!
        assertEquals(AiAccessMode.FREE_TIER, vm.uiState.value.pendingModeSwitchTarget)
        assertEquals(AiAccessMode.BYOK, vm.uiState.value.preferences.accessMode)

        // Cancel switch, validate & save key
        vm.cancelPendingModeSwitch()
        assertNull(vm.uiState.value.pendingModeSwitchTarget)
        vm.validateAndSaveByokKey()
        vm.uiState.awaitState { !it.isValidatingKey && it.selectedProviderHasSavedKey }
        assertEquals("", vm.uiState.value.draftApiKeyInput)

        // Simulate logout (clear in-memory cache) and fresh login (new ViewModel instance)
        prefsRepo.clearMemoryCache()
        val vmAfterRelogin = AiProviderViewModel("uid-persist", prefsRepo, vault, aiClient)
        vmAfterRelogin.uiState.awaitState { !it.isLoading && it.preferences.accessMode == AiAccessMode.BYOK }

        assertEquals(AiAccessMode.BYOK, vmAfterRelogin.uiState.value.preferences.accessMode)
        assertEquals(AiProvider.OPENAI, vmAfterRelogin.uiState.value.preferences.selectedProvider)
        assertFalse(vmAfterRelogin.uiState.value.showPostLoginAccessChoice)
        assertTrue(vmAfterRelogin.uiState.value.preferences.byokNoticeAcknowledged)
        // Verify cloud user_app_data NEVER received any API key
        val cloudJson = cloudRepo.recordsByUid["uid-persist"]?.get("ai_provider_settings")?.payloadJson.orEmpty()
        assertFalse("Cloud preferences must NEVER contain BYOK keys", cloudJson.contains("sk-proj-"))
    }

    // ------------------------------------------------------------------------
    // 6. Supabase Migration 003 Zero-Budget & RLS Static Audit
    // ------------------------------------------------------------------------

    @Test
    fun `Supabase migration 003 enforces FORCE RLS, CHECK allow_paid_fallback false, and atomic quota RPC`() {
        val candidates = listOf(
            File("../supabase/migrations/003_veltrix_multi_provider_zero_budget.sql"),
            File("supabase/migrations/003_veltrix_multi_provider_zero_budget.sql")
        )
        val sqlFile = candidates.firstOrNull { it.exists() }
        assertNotNull("Migration 003 SQL file must exist", sqlFile)
        val sql = sqlFile!!.readText()

        assertTrue(sql.contains("CREATE TABLE IF NOT EXISTS public.ai_service_config"))
        assertTrue(sql.contains("CHECK (allow_paid_fallback = false)"))
        assertTrue(sql.contains("ALTER TABLE public.ai_service_config FORCE ROW LEVEL SECURITY"))
        assertTrue(sql.contains("CREATE TABLE IF NOT EXISTS public.ai_usage_logs"))
        assertTrue(sql.contains("ALTER TABLE public.ai_usage_logs FORCE ROW LEVEL SECURITY"))
        assertTrue(sql.contains("CREATE TABLE IF NOT EXISTS private_auth.ai_rate_limits"))
        assertTrue(sql.contains("REVOKE ALL ON private_auth.ai_rate_limits FROM PUBLIC, anon, authenticated"))
        assertTrue(sql.contains("CREATE OR REPLACE FUNCTION public.veltrix_check_and_consume_free_quota"))
        assertTrue(sql.contains("CREATE OR REPLACE FUNCTION public.veltrix_get_free_quota_status"))
        assertTrue(sql.contains("PAID_MODEL_BLOCKED"))
        assertTrue(sql.contains("FREE_TIER_DISABLED"))
        assertTrue(sql.contains("DAILY_QUOTA_EXHAUSTED"))
        assertTrue(sql.contains("MONTHLY_QUOTA_EXHAUSTED"))
    }
}
