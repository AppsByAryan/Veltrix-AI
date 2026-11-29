# VELTRIX — Firebase-to-Supabase Migration Audit & Implementation Plan

**Project:** VELTRIX AI Android Application (`applicationId = "com.aistudio.veltrix.nxvqpr"`, `:app` namespace `com.example`, `:sentinel-core` library module)  
**Migration Mode:** Clean Development Transition (No production users or legacy user-account migration required)  
**Target State:** 100% Firebase-free VELTRIX Android app backed by **Supabase** (PostgreSQL + RLS + Supabase Auth + Edge Functions) and **Direct Gemini API** (via trusted Supabase Edge Functions + ephemeral Live API tokens, with zero hardcoded secrets in the APK)

---

## 1. Pre-Migration Baseline & Rollback Point

### Current Verified Baseline (Pre-Migration)
- **Android Build (`compile_applet`)**: Passing (`AGP 9.1.1`, `Kotlin 2.4.21`, `compileSdk 36`, `minSdk 24`, `targetSdk 36`).
- **Automated Test Baseline**:
  - `:sentinel-core:testDebugUnitTest`: **12 / 12 passing** (already 100% Firebase-free).
  - `:app:testDebugUnitTest`: **84 / 84 passing** (unit + Robolectric Compose UI tests).
  - `functions/test/otpService.test.js`: **11 / 11 passing** (legacy Firebase Cloud Functions).
  - `firestore.test.js`: **15 / 15 passing** (legacy Firestore Security Rules).

### Backup & Rollback Strategy
> **Environment Note:** The cloud build workspace does not contain a `.git` directory. Before executing Phase 1 of the destructive removal:
1. **In-Workspace Rollback Snapshot**: Archive all Firebase files, Gradle configs, and source files into a gitignored `.migration-backup/veltrix-firebase-baseline.tar.gz` before deleting or modifying any file.
2. **Recommended Local Git Checkpoint (on your GitHub repo `AppsByAryan/Veltrix-AI`)**:
   ```bash
   git checkout -b backup/firebase-baseline
   git add -A && git commit -m "chore: pre-supabase Firebase baseline snapshot"
   git tag -a pre-supabase-migration -m "Verified Firebase baseline before Supabase transition"
   git checkout main
   ```

---

## 2. Exhaustive Audit of Firebase & Google Sign-In Footprint

A full repository scan (`grep`) identified every Firebase, Firestore, Google Sign-In, Credential Manager, and Firebase AI Logic reference across the project.

### 2.1 Root & Backend Files (Firebase-Specific — To Be Removed)
| Path | Current Role | Action |
|---|---|---|
| `firebase.json` | Named Firestore DB & Firebase Functions config | **DELETE** |
| `firebase-blueprint.json` | Firestore schema blueprint | **DELETE** |
| `firestore.rules` | Firestore Security Rules | **DELETE** |
| `firestore.test.js` | Firestore Emulator rule tests | **DELETE** |
| `EMAIL_OTP_DEPLOYMENT_GUIDE.md` | Firebase Cloud Functions OTP guide | **DELETE** (replaced by `SUPABASE_DEPLOYMENT_GUIDE.md`) |
| `functions/` (all 6 files) | Firebase Cloud Functions v2 Email OTP backend | **DELETE** (replaced by `supabase/functions/`) |
| `app/google-services.json` | Firebase Android config | **DELETE** |
| `app/src/main/res/values/firebase_applet_config.xml` | Named Firestore DB ID & reCAPTCHA site key | **DELETE** |

### 2.2 Gradle & Build Configuration (To Be Updated)
| Path | Firebase / Google Auth Footprint | Planned Changes |
|---|---|---|
| `build.gradle.kts` | `alias(libs.plugins.google.services) apply false` | Remove `google-services` plugin declaration |
| `gradle/libs.versions.toml` | `firebaseBom`, `googleServices`, `credentials`, `googleid`, `firebase-ai`, `firebase-auth`, `firebase-firestore`, `firebase-functions`, `firebase-appcheck-*`, `androidx-credentials*` | Remove all Firebase, Google Services, Credential Manager, and `googleid` entries; retain `okhttp`, `logging-interceptor`, `datastore-preferences`, CameraX, Compose, Coroutines, Robolectric |
| `app/build.gradle.kts` | `google-services` plugin, `googleServices { ... }`, `firebase-bom`, all Firebase/Credential/GoogleID dependencies, `FIREBASE_APPCHECK_DEBUG_TOKEN` ignore | Remove all Firebase/Google Sign-In plugins & dependencies; enable `libs.okhttp` (already in version catalog and verified compatible with Kotlin 2.4.21 & AGP 9.1.1); preserve `signingConfigs`, `buildTypes`, `compileSdk`, `minSdk`, `targetSdk`, and `:sentinel-core` untouched |
| `app/proguard-rules.pro` | Firestore POJO keep rules | Update keep rules for Supabase JSON / domain models (remove Firestore comment references) |
| `.env.example` | Firebase-only comment | Declare uncommented placeholders for public Supabase client config (`SUPABASE_URL`, `SUPABASE_ANON_KEY`) — **never** `SUPABASE_SERVICE_ROLE_KEY`, `EMAIL_API_KEY`, or `GEMINI_API_KEY` |

### 2.3 Android Source Files to Delete (Obsolete Firebase/Google-Only Code)
| Path | Reason for Removal |
|---|---|
| `app/src/main/java/com/example/core/firebase/AppCheckInitializer.kt` | Firebase App Check SDK initialization (no longer used) |
| `app/src/main/java/com/example/core/firebase/FirestoreErrorHandler.kt` | Named Firestore provider & `FirebaseFirestoreException` mapper (replaced by `core/supabase/SupabaseErrorHandler.kt`) |
| `app/src/main/java/com/example/ui/screens/AuthScreen.kt` | Legacy Google Sign-In screen (cleanly replaced by `EmailAuthScreen.kt` & `OtpVerificationScreen.kt`) |

### 2.4 Android Source Files to Migrate / Refactor
| Layer | File | Current Firebase Coupling | Supabase / Direct Gemini Replacement |
|---|---|---|---|
| **Entry Point** | `MainActivity.kt` | Calls `configureAppCheck(this, intent)` | Remove App Check call; initialize `SupabaseClientProvider` cleanly |
| **Core Diagnostics** | `core/diagnostics/VeltrixDiagnostics.kt` | `TAG_FIRESTORE`, `logFirestore()` | Rename/add `TAG_SUPABASE` / `logDatabase()` while preserving privacy-safe PII/token redaction |
| **Domain Models** | `domain/model/AuthModels.kt` | Legacy Google provider defaults & `ExistingGoogleAccountConflict` / linking states | Clean Supabase Email OTP models (`AuthenticatedUser` with `providerId = "email_otp"`, remove legacy Google migration/linking models) |
| **Domain Models** | `domain/model/UserProfileModels.kt` | `com.google.firebase.Timestamp`, `@IgnoreExtraProperties`, `@ServerTimestamp` | Pure Kotlin `Long?` epoch millis (`createdAtEpochMs`, `updatedAtEpochMs`, `lastSignInAtEpochMs`) — zero Firebase imports |
| **Domain Models** | `domain/model/MemoryModels.kt` | `Timestamp`, `@DocumentId`, `@IgnoreExtraProperties`, `@ServerTimestamp` | Pure Kotlin `MemoryItem` with `Long?` timestamps — zero Firebase imports |
| **Domain Models** | `domain/model/ConversationHistoryModels.kt` | `Timestamp`, `@DocumentId`, `@IgnoreExtraProperties`, `@ServerTimestamp` | Pure Kotlin `ConversationRecord` with `Long?` timestamps — zero Firebase imports |
| **Data — Auth** | `data/auth/AuthRepository.kt` | `FirebaseAuth`, `CredentialManager`, `GoogleIdTokenCredential` | Replace with `SupabaseSessionRepository` / clean `AuthRepository` backed by persisted Supabase Auth session (auto-refreshing access token, sign-out, account deletion via Edge Function) |
| **Data — Email OTP** | `data/auth/EmailAuthRepository.kt` | `FirebaseFunctions`, `FirebaseAuth.signInWithCustomToken` | Replace with `SupabaseEmailAuthRepository` calling `send-email-otp` & `verify-email-otp` Edge Functions and persisting the returned Supabase Auth session (`access_token`, `refresh_token`, `user`) |
| **Data — Profiles** | `data/user/UserRepository.kt` | `FirestoreUserRepository`, `FirebaseFirestore`, `FirebaseAuth` | Replace with `SupabaseUserRepository` targeting `public.profiles` via PostgREST + RLS Bearer JWT + reactive `StateFlow` updates |
| **Data — Memory** | `data/memory/MemoryRepository.kt` | `FirestoreMemoryRepository`, `FirebaseFirestore`, `FirebaseAuth` | Replace with `SupabaseMemoryRepository` targeting `public.ai_memories` via PostgREST + RLS Bearer JWT |
| **Data — Conversations** | `data/conversations/ConversationRepository.kt` | `FirestoreConversationRepository`, `FirebaseFirestore`, `Timestamp` | Replace with `SupabaseConversationRepository` targeting `public.conversations` via PostgREST + RLS Bearer JWT |
| **Data — Settings** | `data/preferences/VeltrixPreferencesRepository.kt` | Local DataStore only | Preserve DataStore for instant startup + add `SupabaseSettingsRepository` syncing `public.user_settings` per authenticated user |
| **Core — AI** | `core/ai/VeltrixAiClient.kt` | `Firebase.ai.generativeModel(...)` (`gemini-3.8-flash`, `gemini-3.5-flash-lite`, `gemini-3.5-transcribe`) | Replace with `DirectGeminiAiClient` communicating with Gemini REST API via authenticated `gemini-proxy` Supabase Edge Function (SSE streaming chat, JSON schema memory extraction, audio transcription, CameraX multimodal vision) — zero `GEMINI_API_KEY` in APK |
| **Core — Live Voice** | `core/voice/GeminiLiveVoiceController.kt` | `Firebase.ai.liveModel(...)` (`LiveSession`) | Replace with `DirectGeminiLiveVoiceClient` requesting a short-lived ephemeral token from `gemini-live-token` Edge Function and opening a direct OkHttp WebSocket to Gemini Multimodal Live API (`BidiGenerateContentConstrained`) with full-duplex `AudioRecord` (16kHz PCM) + `AudioTrack` (24kHz PCM) + barge-in interruption + live camera JPEG frames (`realtimeInput`) |
| **Core — Memory/Device/Prompt** | `core/memory/*`, `core/ai/VeltrixPromptBuilder.kt`, `core/device/DeviceCompatibilityInspector.kt` | Comment/timestamp references to Firestore/Firebase | Clean all comments and use epoch-millis timestamps |
| **ViewModels** | `ui/auth/AuthViewModel.kt`, `ui/auth/EmailAuthViewModel.kt`, `ui/profile/UserProfileViewModel.kt`, `ui/memory/MemoryViewModel.kt`, `ui/conversations/ConversationHistoryViewModel.kt`, `ui/assistant/VeltrixAiConversationViewModel.kt`, `ui/vision/CameraVisionViewModel.kt`, `ui/VeltrixViewModel.kt` | Wire `Firestore*Repository`, `FirebaseVeltrixAiClient`, `FirebaseGeminiLiveVoiceClient`, `extractFirestoreException`, legacy Google methods | Wire Supabase repositories, `DirectGeminiAiClient`, `DirectGeminiLiveVoiceClient`, and `SupabaseErrorHandler`; remove legacy Google Sign-In & account-linking methods while keeping UID-isolated `ViewModelStoreOwner` intact |
| **UI Screens & Navigation** | `ui/navigation/VeltrixNavGraph.kt`, `ui/screens/EmailAuthScreen.kt`, `ui/screens/OtpVerificationScreen.kt`, `ui/screens/SettingsScreen.kt`, `ui/screens/HomeScreen.kt`, `ui/screens/CameraVisionScreen.kt`, `ui/screens/SplashAndOnboardingScreens.kt` | Google migration dialogs/callbacks & Firebase/Firestore copy | Remove legacy Google migration dialogs & Google Sign-In hooks; keep premium VELTRIX UI, navigation, CameraX Vision, Live Voice, Memory Manager, History, and Sentinel AI intact |
| **Resources** | `res/values/strings.xml`, `res/xml/backup_rules.xml`, `res/xml/data_extraction_rules.xml` | Mentions of Firebase, Cloud Firestore, Google Sign-In | Update user-facing strings & XML comments to Supabase & PostgreSQL RLS |

### 2.5 Preserved Subsystems (100% Untouched Core Logic)
- **`:sentinel-core` module** (`sentinel-core/build.gradle.kts`, `SentinelModels.kt`, `WeightedSecurityScoringEngine.kt`, `DemoSecurityAssessmentScanner.kt`, `SentinelSecurityEngine.kt`, and all 12 unit tests): **Verified 0 Firebase references.** Preserved completely untouched.
- **Sentinel AI UI (`app/src/main/java/com/example/ui/security/*`)**: `SecurityDashboardScreen.kt`, `SecurityReportScreen.kt`, `ThreatDetailsScreen.kt`, `SentinelSecurityViewModel.kt`, `SecurityComponents.kt` — preserved untouched.
- **CameraX Hardware Preview & Capture (`CameraVisionScreen.kt`)**: Preserved completely (only underlying AI client/memory repo changes).
- **Audio Recording & Fallback Speech (`AndroidAudioRecorder.kt`, `VeltrixVoiceController.kt`)**: Preserved completely.
- **App Icon, Theme, Brand Palette, Fonts, Edge-to-Edge**: Preserved completely.
- **Platform Metadata (`metadata.json`)**: Preserve `name`, `description`, and `MAJOR_CAPABILITY_SERVER_SIDE_GEMINI_API`.

---

## 3. Target Supabase + Direct Gemini Architecture

### 3.1 Secret Management Boundary (Zero Secrets in APK)
| Credential | Location | Exposure |
|---|---|---|
| `SUPABASE_URL` | `.env` / `.env.example` → `BuildConfig.SUPABASE_URL` | Public project URL |
| `SUPABASE_ANON_KEY` | `.env` / `.env.example` → `BuildConfig.SUPABASE_ANON_KEY` | Public publishable key (strictly gated by PostgreSQL RLS) |
| `SUPABASE_SERVICE_ROLE_KEY` | Supabase Edge Functions runtime secret only | **NEVER in Android or Git** |
| `EMAIL_API_KEY` & `EMAIL_FROM` | Supabase Edge Functions Secrets (`supabase secrets set`) | **NEVER in Android or Git** |
| `GEMINI_API_KEY` | Supabase Edge Functions Secrets (`supabase secrets set`) | **NEVER in Android or Git** |

### 3.2 Supabase PostgreSQL Schema & Strict RLS (`supabase/migrations/001_veltrix_schema.sql`)
1. **`public.profiles`**: `id uuid PRIMARY KEY REFERENCES auth.users(id) ON DELETE CASCADE`, `display_name` (1..120 chars), `email` (<=254), `photo_url` (<=1024), `preferred_language` (`ENGLISH|HINDI|HINGLISH`), `response_style` (`BALANCED|CONCISE|DETAILED|EDUCATIONAL`), `account_role` (`STANDARD`, immutable via trigger), `memory_enabled`, `memory_initialized`, `education_mode_enabled`, `school_mode_restricted`, `history_retention_policy` (`KEEP_FOREVER|DAYS_30|DAYS_7|SESSION_ONLY`), `created_at`, `updated_at`, `last_sign_in_at`.
2. **`public.user_settings`**: `user_id uuid PRIMARY KEY REFERENCES auth.users(id) ON DELETE CASCADE`, `theme_preference`, `continuous_listening`, `voice_interruption_enabled`, `speech_rate`, `require_action_confirmation`, `minimal_diagnostics`, `updated_at`.
3. **`public.ai_memories`**: `id uuid PRIMARY KEY DEFAULT gen_random_uuid()`, `user_id uuid NOT NULL REFERENCES auth.users(id) ON DELETE CASCADE`, `client_key text`, `category`, `content` (3..500 chars), `normalized_key` (1..160 chars), `source`, `confidence` (0.0..1.0), `pinned`, `created_at`, `updated_at`, `last_referenced_at`. Unique index on `(user_id, client_key)` for deterministic baseline seeding.
4. **`public.conversations`**: `id uuid PRIMARY KEY DEFAULT gen_random_uuid()`, `user_id uuid NOT NULL REFERENCES auth.users(id) ON DELETE CASCADE`, `title` (1..160), `user_prompt` (1..4000), `assistant_response` (1..8000), `language`, `safety_classification`, `mode_tag` (1..80), `source_channel` (`TEXT|VOICE`), `created_at`, `updated_at`.
5. **Private Auth Schema (`private_auth`, revoked from `anon` and `authenticated`)**:
   - `private_auth.otp_challenges` (`email_hash text PRIMARY KEY`, `otp_hash text NOT NULL`, `salt text NOT NULL`, `created_at_ms bigint`, `expires_at_ms bigint`, `attempts int`, `max_attempts int`, `consumed boolean`, `delivery_failed boolean`).
   - `private_auth.otp_rate_limits` (`bucket_key text PRIMARY KEY`, `window_start_ms bigint`, `request_count int`, `updated_at_ms bigint`).
   - Atomic PostgreSQL `SECURITY DEFINER` RPC functions (`private_auth.issue_otp_challenge`, `private_auth.consume_otp_challenge`) executable only by `service_role`.
6. **Row Level Security (RLS)**:
   - Enabled and `FORCE`d on every `public.*` table.
   - All `SELECT`, `INSERT`, `UPDATE`, `DELETE` policies enforce `auth.uid() = id` (`profiles`) or `auth.uid() = user_id` (`user_settings`, `ai_memories`, `conversations`).
   - `anon` role has zero privileges on user data tables.

### 3.3 Supabase Edge Functions (`supabase/functions/`)
1. **`_shared/otpCrypto.ts`**: Email normalization & header-injection rejection, CSPRNG 6-digit OTP (`crypto.getRandomValues` rejection-sampled for zero modulo bias), per-OTP random 16-byte salt, PBKDF2-SHA256 (100,000 iterations via Web Crypto API) hashing & constant-time comparison, SHA-256 email/IP key hashing.
2. **`_shared/emailProvider.ts`**: Branded VELTRIX HTML + text OTP email via Resend (default) or SendGrid using `EMAIL_API_KEY` & `EMAIL_FROM` from `Deno.env`. Never logs OTPs or keys.
3. **`send-email-otp/index.ts`**: Enforces per-IP & per-email rate limits + 60s cooldown + atomic invalidation of prior OTPs, stores only salted hash, sends OTP email, invalidates orphaned challenge on delivery failure, returns generic anti-enumeration response.
4. **`verify-email-otp/index.ts`**: Atomically verifies expiry (5 min), attempt cap (5), single-use flag, and constant-time hash match; creates or retrieves Supabase Auth user via Admin API; generates a genuine Supabase Auth session (`access_token`, `refresh_token`, `expires_in`, `user`) via Admin `generateLink({ type: 'magiclink' })` + GoTrue `verifyOtp({ token_hash, type: 'magiclink' })` so the client receives a real RLS-compatible Supabase JWT!
5. **`delete-user-account/index.ts`**: Validates caller's Supabase JWT, deletes the user via `supabaseAdmin.auth.admin.deleteUser(userId)` (cascading cleanly to `profiles`, `user_settings`, `ai_memories`, `conversations`).
6. **`gemini-proxy/index.ts`**: Validates caller's Supabase JWT, forwards direct Gemini API (`generativelanguage.googleapis.com/v1beta`) requests using server-side `GEMINI_API_KEY`:
   - `chat_stream`: SSE streaming response (`gemini-2.5-flash`)
   - `extract_memory`: JSON-schema constrained extraction (`gemini-2.5-flash-lite`)
   - `transcribe_audio`: Inline audio transcription
   - `analyze_vision`: CameraX JPEG multimodal analysis
7. **`gemini-live-token/index.ts`**: Validates caller's Supabase JWT and mints a short-lived Gemini API ephemeral token (`v1alpha/auth_tokens`) locked to `BidiGenerateContent` Live API using server-side `GEMINI_API_KEY`, enabling real-time WebSocket voice + camera frame streaming without embedding any API key in the Android APK.

### 3.4 Android Supabase & Direct Gemini Client Architecture (`app/src/main/java/com/example/core/supabase/`)
Using **OkHttp 4.10** (already present in `gradle/libs.versions.toml` and tested with Kotlin 2.4.21 + AGP 9.1.1) + Kotlin Coroutines + `org.json` + DataStore session persistence:
- `SupabaseConfig.kt`: Reads `BuildConfig.SUPABASE_URL` & `BuildConfig.SUPABASE_ANON_KEY`, validates configuration cleanly without crashing when placeholders are unset.
- `SupabaseSessionStore.kt`: Persists Supabase Auth session (`access_token`, `refresh_token`, `expires_at_epoch_sec`, `user_id`, `email`, `display_name`) in private DataStore and refreshes expiring access tokens automatically via `POST /auth/v1/token?grant_type=refresh_token`.
- `SupabaseHttpClient.kt`: Clean OkHttp client attaching `apikey` + refreshed `Authorization: Bearer <jwt>`, handling PostgREST CRUD/queries, Edge Function JSON & SSE streaming calls, and typed `SupabaseApiException` mapping.
- `SupabaseErrorHandler.kt`: Replaces `FirestoreErrorHandler.kt`, mapping HTTP 401/403/404/429/5xx and network errors to calm, user-friendly messages and privacy-safe `VeltrixDiagnostics` logs.

---

## 4. File-by-File Implementation Plan

### Phase 1 — Backup & Clean Dependency/Firebase Removal
1. Create `.migration-backup/veltrix-firebase-baseline.tar.gz` (gitignored).
2. Delete Firebase root files (`firebase.json`, `firebase-blueprint.json`, `firestore.rules`, `firestore.test.js`, `EMAIL_OTP_DEPLOYMENT_GUIDE.md`, `functions/`).
3. Delete Android Firebase config/code (`app/google-services.json`, `app/src/main/res/values/firebase_applet_config.xml`, `core/firebase/*`, `ui/screens/AuthScreen.kt`).
4. Update `build.gradle.kts`, `gradle/libs.versions.toml`, `app/build.gradle.kts`, `app/proguard-rules.pro`, `.env.example`, `.gitignore`.

### Phase 2 — Supabase Database Schema, RLS & Edge Functions
1. Create `supabase/config.toml` and `supabase/migrations/001_veltrix_schema.sql` (tables, constraints, immutability triggers, `private_auth` OTP tables/RPCs, and strict RLS policies).
2. Create `supabase/functions/_shared/otpCrypto.ts`, `supabase/functions/_shared/emailProvider.ts`, `supabase/functions/_shared/otpService.ts`, `supabase/functions/_shared/cors.ts`.
3. Create Edge Functions: `send-email-otp`, `verify-email-otp`, `delete-user-account`, `gemini-proxy`, `gemini-live-token`.
4. Create backend unit test suite `supabase/test/otpService.test.mjs` (verifying CSPRNG OTP, PBKDF2 hashing, constant-time verify, expiry, single-use replay, lockout, cooldown, rate limits, anti-enumeration, delivery failure rollback, and provider payload formatting) and run with `node --test`.

### Phase 3 — Android Core Supabase Client & Pure Domain Models
1. Refactor `UserProfileModels.kt`, `MemoryModels.kt`, `ConversationHistoryModels.kt`, and `AuthModels.kt` to remove all `com.google.firebase.*` imports and legacy Google Sign-In models.
2. Create `core/supabase/SupabaseConfig.kt`, `SupabaseSessionStore.kt`, `SupabaseHttpClient.kt`, `SupabaseErrorHandler.kt`.
3. Update `core/diagnostics/VeltrixDiagnostics.kt` and `MainActivity.kt`.

### Phase 4 — Supabase Repositories (Auth, Profiles, Memory, Conversations, Settings)
1. Replace `data/auth/AuthRepository.kt` with Supabase session-backed `SupabaseAuthRepository` (sign-out, session observation, refresh, account deletion via `delete-user-account` Edge Function).
2. Replace `data/auth/EmailAuthRepository.kt` with `SupabaseEmailAuthRepository` (`send-email-otp` + `verify-email-otp` -> persists real Supabase session).
3. Replace `data/user/UserRepository.kt` with `SupabaseUserRepository` (`public.profiles`).
4. Replace `data/memory/MemoryRepository.kt` with `SupabaseMemoryRepository` (`public.ai_memories`).
5. Replace `data/conversations/ConversationRepository.kt` with `SupabaseConversationRepository` (`public.conversations`).
6. Add `data/preferences/SupabaseSettingsRepository.kt` (`public.user_settings`) integrated cleanly with `VeltrixPreferencesRepository`.

### Phase 5 — Direct Gemini API & Gemini Live Replacement (Zero Firebase AI Logic)
1. Rewrite `core/ai/VeltrixAiClient.kt` (`DirectGeminiAiClient`) to call `gemini-proxy` Supabase Edge Function for SSE streaming text chat, structured JSON memory extraction, audio transcription, and CameraX multimodal vision.
2. Rewrite `core/voice/GeminiLiveVoiceController.kt` (`DirectGeminiLiveVoiceClient`) to obtain a short-lived ephemeral token from `gemini-live-token` Edge Function and stream bidirectional 16kHz/24kHz PCM audio + live transcripts + barge-in interruption + live camera JPEG frames directly over OkHttp WebSocket to Gemini Live API.

### Phase 6 — ViewModels, Navigation, UI Cleanup & Resources
1. Update `AuthViewModel.kt`, `EmailAuthViewModel.kt`, `UserProfileViewModel.kt`, `MemoryViewModel.kt`, `ConversationHistoryViewModel.kt`, `VeltrixAiConversationViewModel.kt`, `CameraVisionViewModel.kt`, `VeltrixViewModel.kt`.
2. Update `VeltrixNavGraph.kt`, `EmailAuthScreen.kt`, `OtpVerificationScreen.kt`, `SettingsScreen.kt`, `HomeScreen.kt`, `CameraVisionScreen.kt`, `SplashAndOnboardingScreens.kt` (remove legacy Google conflict/linking UI and Firebase copy; preserve all VELTRIX & Sentinel AI screens).
3. Update `res/values/strings.xml`, `res/xml/backup_rules.xml`, `res/xml/data_extraction_rules.xml`.

### Phase 7 — Verification, Testing & Documentation
1. Update existing unit/Robolectric tests to replace `FirebaseFirestoreException` / `com.google.firebase.Timestamp` / legacy Google Sign-In tests with Supabase equivalents (`SupabaseAuthRepository`, `SupabaseEmailAuthRepository`, `DirectGeminiAiClient`, `DirectGeminiLiveVoiceClient`, `SupabaseApiException`).
2. Run full verification:
   - `grep` audit confirming **zero** Firebase / Firestore / Google Sign-In references remain in `app/`, `sentinel-core/`, `gradle/`, `build.gradle.kts`, `settings.gradle.kts`.
   - `compile_applet` (full Android build).
   - `gradle :sentinel-core:testDebugUnitTest :app:testDebugUnitTest` (verify Sentinel AI + all VELTRIX unit & Robolectric tests pass).
   - `node --test supabase/test/otpService.test.mjs` (verify Supabase Edge Function OTP security tests pass).
3. Create `SUPABASE_DEPLOYMENT_GUIDE.md` with step-by-step Supabase CLI setup, SQL migration push, `supabase secrets set` (`EMAIL_API_KEY`, `EMAIL_FROM`, `GEMINI_API_KEY`), Edge Functions deployment, and `.env` / AI Studio Secrets Panel instructions (`SUPABASE_URL`, `SUPABASE_ANON_KEY`).
