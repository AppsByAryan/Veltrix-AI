# VELTRIX AI — Multi-Provider & Zero-Budget Architecture Audit

## 1. Current Architecture Summary

VELTRIX AI is a Kotlin + Jetpack Compose + Material 3 Android application (`applicationId = "com.aistudio.veltrix.nxvqpr"`, `minSdk = 24`, `targetSdk = 36`) paired with a Supabase backend (`https://vkgqznryahkwoylzbtvw.supabase.co`) and an independent `:sentinel-core` mobile security library module.

### Current Android Layers
- **Authentication (`data/auth/`, `core/supabase/SupabaseAuthOAuthHelper.kt`, `ui/auth/`)**:
  - 100% Supabase Auth with zero Firebase dependencies: Passwordless Email OTP (`send-email-otp` / `verify-email-otp`), Email/Password signup & login, Password Reset, Google OAuth with RFC 7636 PKCE (`veltrix://auth-callback`), persistent DataStore sessions, and automatic refresh-token rotation.
- **Data & Persistence (`data/user/`, `data/memory/`, `data/conversations/`, `data/preferences/`)**:
  - Supabase PostgreSQL tables: `public.profiles`, `public.user_settings`, `public.user_app_data`, `public.ai_memories`, `public.conversations` — all protected with `ENABLE` + `FORCE ROW LEVEL SECURITY` and `auth.uid()` ownership policies.
  - Local preferences via Jetpack DataStore (`VeltrixPreferencesRepository`).
- **AI & Voice (`core/ai/VeltrixAiClient.kt`, `core/voice/GeminiLiveVoiceController.kt`, `ui/assistant/VeltrixAiConversationViewModel.kt`, `ui/vision/CameraVisionViewModel.kt`)**:
  - Single-provider `DirectGeminiAiClient` hardcoded to call `gemini-proxy` Edge Function for streaming chat (`gemini-2.5-flash`), audio transcription, CameraX vision analysis, and memory extraction (`gemini-2.5-flash-lite`).
  - `DirectGeminiLiveVoiceClient` mints short-lived ephemeral tokens via `gemini-live-token` Edge Function for bidirectional Gemini Live audio.
- **Supabase Backend (`supabase/migrations/001`, `002`, `supabase/functions/`)**:
  - 5 Edge Functions: `send-email-otp`, `verify-email-otp`, `delete-user-account`, `gemini-proxy`, `gemini-live-token`.
  - **Gap Identified**: `gemini-proxy` and `gemini-live-token` currently have **no per-user daily/monthly quota enforcement, no per-user AI rate limiting, no emergency kill switch, no usage audit table, and no model allowlist enforcement**.
- **CI/CD & Signing (`.github/workflows/android-release.yml`, `app/build.gradle.kts`)**:
  - Signed release APK workflow via GitHub Secrets (`ANDROID_KEYSTORE_BASE64`, `ANDROID_STORE_PASSWORD`, `ANDROID_KEY_ALIAS`, `ANDROID_KEY_PASSWORD`). Must remain **100% untouched**.

---

## 2. Existing Functionality That Must Be Preserved

1. Supabase Authentication: Google OAuth PKCE, Email/Password registration & login, Password Reset, Passwordless Email OTP, account switching, sign-out, and cascade account deletion.
2. User profiles (`public.profiles`), synced settings (`public.user_settings`), and user app data (`public.user_app_data`).
3. Persistent Automatic AI Memory (`MemoryManager`, `MemoryContextRetriever`, `MemoryManagementScreen`) with sensitive-data filtering and UID isolation.
4. Synced Conversation History (`ConversationHistoryViewModel`, `ConversationHistoryScreen`).
5. Gemini Live real-time voice conversations, microphone audio transcription, and CameraX AI Vision.
6. Sentinel AI security module (`:sentinel-core`, `SecurityDashboardScreen`, `SecurityReportScreen`, `ThreatDetailsScreen`).
7. Adaptive Jetpack Compose navigation (`NavigationBar` / `NavigationRail`), dark/light theming, edge-to-edge layout, and existing signing / GitHub Actions workflow.

---

## 3. Security Risks & Zero-Budget Threat Model

| Risk | Mitigation in Multi-Provider Architecture |
|---|---|
| **Unexpected Owner API Bills** | Hardcoded zero-budget guard on both client and server: Free Tier strictly allowlists verified free-tier Gemini models (`gemini-2.5-flash`, `gemini-2.5-flash-lite`), rejects paid models with HTTP `403 PAID_MODEL_BLOCKED`, enforces configurable daily/monthly quotas & rolling rate limits in Postgres, provides an instant DB + env **Emergency Kill Switch**, and enforces a Postgres `CHECK (allow_paid_fallback = false)` constraint. |
| **Owner API Key Exposure** | Owner's `GEMINI_API_KEY` stays strictly in Supabase Edge Function Secrets — never shipped in Android APK, `.env`, or GitHub. |
| **BYOK User Key Exposure / Backend Leakage** | BYOK keys are encrypted locally on-device using **Android Keystore AES-256-GCM** (random 12-byte IV, 128-bit auth tag) and stored only as ciphertext scoped per `(uid, provider)`. BYOK API calls go directly over HTTPS from the user's device to the chosen provider (Google Gemini, OpenAI, Anthropic, OpenRouter) — user keys are **never sent to or persisted on the VELTRIX Supabase backend**. |
| **Silent Fallback to Owner Key on BYOK Failure** | `MultiProviderAiClient` strictly isolates `BYOK` and `FREE_TIER` execution paths. Missing, invalid, expired, or revoked BYOK keys surface explicit provider errors and NEVER fall back to VELTRIX's server-side free tier. |
| **API Key Leakage in Logs/Crash Reports** | Expand `VeltrixDiagnostics.SECRET_REGEX` to scrub OpenAI (`sk-proj-...`), Anthropic (`sk-ant-...`), OpenRouter (`sk-or-...`), Gemini (`AIza...`), and auth headers (`x-api-key`, `x-goog-api-key`, `Bearer ...`). UI displays only masked key hints (e.g., `sk-••••a9f2`). |
| **Quota Tampering via Client PostgREST** | `public.ai_usage_logs` grants `SELECT` only to `authenticated` (scoped via `FORCE ROW LEVEL SECURITY` to `auth.uid() = user_id`) and revokes `INSERT`/`UPDATE`/`DELETE`. Only `service_role` Edge Functions can check and increment usage atomically. |

---

## 4. Supabase Changes Required

1. **New Migration `supabase/migrations/003_veltrix_multi_provider_zero_budget.sql`**:
   - `public.ai_service_config`: configurable single-row owner controls (`free_tier_enabled` kill switch, `kill_switch_message`, `free_daily_limit_per_user`, `free_monthly_limit_per_user`, `rate_limit_window_seconds`, `rate_limit_max_requests`, `allowed_free_models`, `allow_paid_fallback` locked `false`).
   - `public.ai_usage_logs`: per-user, per-provider, per-model, per-action usage tracking with `FORCE ROW LEVEL SECURITY` (read-only for owner user, write-only for `service_role`).
   - `private_auth.ai_rate_limits`: atomic rolling-window rate limiting per user.
   - `public.veltrix_check_and_consume_free_quota(...)` & `public.veltrix_get_free_quota_status(...)`: atomic `SECURITY DEFINER` RPCs executable only by `service_role`.
   - Reuse existing `public.user_app_data` (key `ai_provider_settings`) to persist non-secret user AI mode, provider, model, and onboarding acknowledgement across devices and logout/login — zero extra user tables needed!
2. **New Shared Guard & Edge Function**:
   - `supabase/functions/_shared/zeroBudgetGuard.ts`: shared kill-switch, paid-model blocking, rate-limit, and quota enforcement helper.
   - `supabase/functions/ai-router/index.ts`: provider-aware Free Tier router + `quota_status` endpoint.
   - Harden existing `supabase/functions/gemini-proxy/index.ts` and `supabase/functions/gemini-live-token/index.ts` with `zeroBudgetGuard`.
   - Register `[functions.ai-router]` (`verify_jwt = true`) in `supabase/config.toml`.

---

## 5. Files to Modify & Create

### New Files
- **Domain & Security**:
  - `app/src/main/java/com/example/domain/model/AiProviderModels.kt`
  - `app/src/main/java/com/example/core/security/ByokKeyVault.kt`
- **Multi-Provider AI Layer**:
  - `app/src/main/java/com/example/core/ai/AiProviderAdapter.kt`
  - `app/src/main/java/com/example/core/ai/FreeTierGeminiAdapter.kt`
  - `app/src/main/java/com/example/core/ai/ByokGeminiAdapter.kt`
  - `app/src/main/java/com/example/core/ai/ByokOpenAiAdapter.kt`
  - `app/src/main/java/com/example/core/ai/ByokAnthropicAdapter.kt`
  - `app/src/main/java/com/example/core/ai/ByokOpenRouterAdapter.kt`
  - `app/src/main/java/com/example/core/ai/MultiProviderAiClient.kt`
- **Data & ViewModel**:
  - `app/src/main/java/com/example/data/ai/AiProviderPreferencesRepository.kt`
  - `app/src/main/java/com/example/ui/ai/AiProviderViewModel.kt`
- **UI**:
  - `app/src/main/java/com/example/ui/screens/AiProviderSettingsScreen.kt`
  - `app/src/main/java/com/example/ui/components/AiAccessOnboardingDialog.kt`
- **Supabase Backend & Tests**:
  - `supabase/migrations/003_veltrix_multi_provider_zero_budget.sql`
  - `supabase/functions/_shared/zeroBudgetGuard.ts`
  - `supabase/functions/ai-router/index.ts`
  - `supabase/test/zeroBudgetGuard.test.mjs`
  - `app/src/test/java/com/example/MultiProviderAndZeroBudgetTest.kt`
  - `app/src/test/java/com/example/MultiProviderUiRobolectricTest.kt`

### Modified Files
- `app/src/main/java/com/example/core/diagnostics/VeltrixDiagnostics.kt` (harden secret regex for all 4 providers)
- `app/src/main/java/com/example/core/supabase/SupabaseClientProvider.kt` (expose `byokKeyVault`, `aiProviderPreferencesRepository`, `multiProviderAiClient`, clear caches on account switch)
- `app/src/main/java/com/example/ui/assistant/VeltrixAiConversationViewModel.kt` (wire `MultiProviderAiClient`, expose quota-exhausted / kill-switch state cleanly)
- `app/src/main/java/com/example/ui/vision/CameraVisionViewModel.kt` (wire `MultiProviderAiClient`)
- `app/src/main/java/com/example/ui/navigation/VeltrixNavGraph.kt` (add `ROUTE_AI_PROVIDER_SETTINGS`, post-login Free Tier / BYOK onboarding modal, active provider badge)
- `app/src/main/java/com/example/ui/screens/SettingsScreen.kt` (add AI Provider & Model Settings entry card)
- `app/src/main/java/com/example/ui/screens/HomeScreen.kt` (add active AI mode/model chip & friendly quota-exhausted banner with CTA to AI Provider Settings)
- `app/src/main/res/values/strings.xml` (exact Free Tier & BYOK onboarding copy and Settings strings)
- `supabase/functions/gemini-proxy/index.ts`, `supabase/functions/gemini-live-token/index.ts`, `supabase/config.toml`
- `SUPABASE_DEPLOYMENT_GUIDE.md`

---

## 6. Phased Implementation Plan

1. **Stage 1 (Done)**: Audit repository and create `MULTI_PROVIDER_MIGRATION_AUDIT.md`.
2. **Stage 2**: Implement provider-independent models, verified model catalog, and `ByokKeyVault` (Android Keystore AES-256-GCM encryption + per-UID isolation).
3. **Stage 3**: Implement provider adapters (`FreeTierGeminiAdapter`, `ByokGeminiAdapter`, `ByokOpenAiAdapter`, `ByokAnthropicAdapter`, `ByokOpenRouterAdapter`) and `MultiProviderAiClient` with zero-budget paid-model blocking and zero silent fallback.
4. **Stage 4**: Implement Supabase migration `003`, `zeroBudgetGuard.ts`, `ai-router`, and harden `gemini-proxy` & `gemini-live-token`.
5. **Stage 5**: Implement `AiProviderPreferencesRepository` (Supabase `user_app_data` + local cache persistence across logout/login), `AiProviderViewModel`, onboarding notifications (`AiAccessOnboardingDialog`), `AiProviderSettingsScreen`, and Home/Settings integration.
6. **Stage 6**: Execute full Node.js Edge Function tests, Android JVM & Robolectric test suites, release build verification (`:app:assembleRelease` / `compile_applet`), and update `SUPABASE_DEPLOYMENT_GUIDE.md`.
