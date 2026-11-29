package com.example.core.supabase

import com.example.BuildConfig

/**
 * Runtime Supabase endpoint configuration populated from AI Studio Secrets -> BuildConfig.
 *
 * Only PUBLIC client credentials belong here:
 * - SUPABASE_URL: e.g., https://<project-ref>.supabase.co
 * - SUPABASE_ANON_KEY: public publishable anon key (safe to ship; protected by Postgres RLS)
 *
 * Private secrets (`SUPABASE_SERVICE_ROLE_KEY`, `EMAIL_API_KEY`, `GEMINI_API_KEY`) must NEVER
 * exist in Android code or BuildConfig — they live strictly on Supabase Edge Functions.
 */
data class SupabaseConfig(
    val url: String = BuildConfig.SUPABASE_URL.trim().trimEnd('/'),
    val anonKey: String = BuildConfig.SUPABASE_ANON_KEY.trim()
) {
    private val normalizedUrl: String
        get() = url.trim().trimEnd('/')

    private val normalizedAnonKey: String
        get() = anonKey.trim()

    val isConfigured: Boolean
        get() = normalizedUrl.startsWith("https://") &&
            normalizedUrl.length > "https://".length &&
            !normalizedUrl.contains("your-project-ref", ignoreCase = true) &&
            !normalizedUrl.contains("your_project_ref", ignoreCase = true) &&
            normalizedAnonKey.isNotBlank() &&
            !normalizedAnonKey.contains("your-supabase", ignoreCase = true) &&
            !normalizedAnonKey.contains("your_supabase", ignoreCase = true)

    val restBaseUrl: String
        get() = "$normalizedUrl/rest/v1"

    val authBaseUrl: String
        get() = "$normalizedUrl/auth/v1"

    val functionsBaseUrl: String
        get() = "$normalizedUrl/functions/v1"

    companion object {
        fun fromBuildConfig(): SupabaseConfig = SupabaseConfig()
    }
}
