package com.example

import com.example.core.ai.DirectGeminiAiClient
import com.example.core.supabase.SupabaseApiException
import com.example.core.supabase.SupabaseConfig
import com.example.core.supabase.SupabaseHttpClient
import com.example.core.supabase.friendlySupabaseErrorMessage
import com.example.core.voice.DirectGeminiLiveVoiceClient
import com.example.data.auth.EmailAuthRepository
import com.example.domain.model.MemoryCategory
import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class SupabaseMigrationUnitTest {

    @Test
    fun `SupabaseConfig rejects placeholder or HTTP endpoints and accepts valid HTTPS config`() {
        assertFalse(SupabaseConfig(url = "", anonKey = "").isConfigured)
        assertFalse(SupabaseConfig(url = "http://example.supabase.co", anonKey = "anon_key_123").isConfigured)
        assertFalse(
            SupabaseConfig(
                url = "https://your-project-ref.supabase.co",
                anonKey = "eyJhbGciOiJIUzI1NiJ9.valid"
            ).isConfigured
        )
        assertFalse(
            SupabaseConfig(
                url = "https://abc123.supabase.co",
                anonKey = "your-supabase-anon-key"
            ).isConfigured
        )

        val valid = SupabaseConfig(
            url = "https://veltrixprod.supabase.co/",
            anonKey = "eyJhbGciOiJIUzI1NiIsInR5cCI6IkpXVCJ9.test"
        )
        assertTrue(valid.isConfigured)
        assertEquals("https://veltrixprod.supabase.co/rest/v1", valid.restBaseUrl)
        assertEquals("https://veltrixprod.supabase.co/auth/v1", valid.authBaseUrl)
        assertEquals("https://veltrixprod.supabase.co/functions/v1", valid.functionsBaseUrl)
    }

    @Test
    fun `friendlySupabaseErrorMessage maps HTTP status codes and offline errors clearly`() {
        val unconfigured = friendlySupabaseErrorMessage(
            SupabaseApiException(503, "BACKEND_NOT_CONFIGURED", "Not configured")
        )
        assertTrue(unconfigured.contains("AI Studio Secrets", ignoreCase = true))

        val unauthorized = friendlySupabaseErrorMessage(
            SupabaseApiException(401, "UNAUTHENTICATED", "Expired")
        )
        assertTrue(unauthorized.contains("session has expired", ignoreCase = true))

        val forbidden = friendlySupabaseErrorMessage(
            SupabaseApiException(403, "PERMISSION_DENIED", "Denied")
        )
        assertTrue(forbidden.contains("row-level security", ignoreCase = true))

        val rateLimited = friendlySupabaseErrorMessage(
            SupabaseApiException(429, "RATE_LIMITED", "Too many OTP requests")
        )
        assertTrue(rateLimited.contains("Too many OTP requests"))

        val serverError = friendlySupabaseErrorMessage(
            SupabaseApiException(502, "UPSTREAM_ERROR", "")
        )
        assertTrue(serverError.contains("temporarily unavailable", ignoreCase = true))

        val offline = friendlySupabaseErrorMessage(IOException("Unable to resolve host"))
        assertTrue(offline.contains("offline", ignoreCase = true))
    }

    @Test
    fun `SupabaseHttpClient parses Postgres ISO-8601 timestamptz strings and round-trips epoch millis`() {
        val sampleMillis = 1_735_689_600_123L // 2025-01-01T00:00:00.123Z
        val formatted = SupabaseHttpClient.epochMillisToIsoUtc(sampleMillis)
        assertEquals("2025-01-01T00:00:00.123Z", formatted)
        assertEquals(sampleMillis, SupabaseHttpClient.parseIsoTimestampMillis(formatted))

        // Postgres microsecond +00:00 format
        val pgMicros = SupabaseHttpClient.parseIsoTimestampMillis("2025-01-01T00:00:00.123456+00:00")
        assertEquals(sampleMillis, pgMicros)

        // Space-separated Postgres format without fractional seconds
        val pgNoFrac = SupabaseHttpClient.parseIsoTimestampMillis("2025-01-01 00:00:00+00")
        assertEquals(1_735_689_600_000L, pgNoFrac)

        assertNull(SupabaseHttpClient.parseIsoTimestampMillis(null))
        assertNull(SupabaseHttpClient.parseIsoTimestampMillis("   "))
    }

    @Test
    fun `EmailAuthRepository helper methods normalize, validate, and sanitize inputs`() {
        assertEquals("aryan@veltrix.ai", EmailAuthRepository.normalizeEmail("  Aryan@VELTRIX.ai "))
        assertTrue(EmailAuthRepository.isValidEmail("dev+test@veltrix.ai"))
        assertFalse(EmailAuthRepository.isValidEmail("invalid"))
        assertFalse(EmailAuthRepository.isValidEmail("no-tld@localhost"))
        assertEquals("482913", EmailAuthRepository.sanitizeOtp("48-29 13999"))
    }

    @Test
    fun `DirectGeminiAiClient extracts SSE chunks and parses fenced structured memory JSON`() {
        val ssePayload = """
            {
              "candidates": [
                {
                  "content": {
                    "parts": [
                      {"text": "Hello "},
                      {"text": "VELTRIX!"}
                    ]
                  }
                }
              ]
            }
        """.trimIndent()
        assertEquals("Hello VELTRIX!", DirectGeminiAiClient.extractTextFromGeminiSseChunk(ssePayload))
        assertEquals("", DirectGeminiAiClient.extractTextFromGeminiSseChunk("not-json"))

        val fencedJson = """
            ```json
            {
              "shouldSave": true,
              "memories": [
                {
                  "category": "PROJECT",
                  "content": "Building a Compose security dashboard",
                  "confidence": 0.91
                }
              ]
            }
            ```
        """.trimIndent()
        val parsed = DirectGeminiAiClient.parseStructuredMemoryJson(fencedJson)
        assertEquals(1, parsed.size)
        assertEquals(MemoryCategory.PROJECT, parsed.first().category)
        assertEquals("Building a Compose security dashboard", parsed.first().content)
    }

    @Test
    fun `DirectGeminiLiveVoiceClient builds valid BidiGenerateContent setup payload`() {
        val payload = DirectGeminiLiveVoiceClient.buildSetupPayload(
            modelName = "models/${DirectGeminiAiClient.MODEL_LIVE_CONVERSATION}",
            systemInstruction = "Be concise and helpful."
        )
        val setup = payload.optJSONObject("setup")
        assertNotNull(setup)
        assertEquals("models/${DirectGeminiAiClient.MODEL_LIVE_CONVERSATION}", setup!!.getString("model"))
        assertEquals(
            "AUDIO",
            setup.getJSONObject("generationConfig").getJSONArray("responseModalities").getString(0)
        )
        assertNotNull(setup.optJSONObject("inputAudioTranscription"))
        assertNotNull(setup.optJSONObject("outputAudioTranscription"))
        assertEquals(
            "Be concise and helpful.",
            setup.getJSONObject("systemInstruction").getJSONArray("parts").getJSONObject(0).getString("text")
        )
    }
}
