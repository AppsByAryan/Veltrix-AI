# VELTRIX — Supabase & Direct Gemini Deployment Guide

This guide covers deploying the VELTRIX backend on **Supabase** (PostgreSQL + Row Level Security + Edge Functions + Email OTP) and **Direct Gemini API** (proxied server-side via Supabase Edge Functions so zero private API keys ship in the Android APK).

---

## 1. Architecture Summary

| Layer | Implementation | Security Boundary |
|---|---|---|
| **Authentication** | Passwordless 6-digit Email OTP (`send-email-otp`, `verify-email-otp`) | Salted PBKDF2-SHA256 OTP hashes in `private_auth` schema (`service_role` only); 5-minute TTL; 60-second resend cooldown; 5 max attempts; single-use invalidation; real Supabase Auth JWT session minting |
| **Database** | Supabase PostgreSQL (`public.profiles`, `public.user_settings`, `public.ai_memories`, `public.conversations`) | `ENABLE` + `FORCE ROW LEVEL SECURITY` on every table; strict `auth.uid() = id / user_id` policies |
| **Account Deletion** | `delete-user-account` Edge Function | Verifies caller JWT (`auth.getUser()`), cascades deletion across `auth.users` and all user tables |
| **Gemini AI & Vision & Audio** | `gemini-proxy` Edge Function | Holds `GEMINI_API_KEY` exclusively server-side; authenticates caller JWT before proxying streaming chat, audio transcription, vision analysis, and structured memory extraction |
| **Gemini Live Voice** | `gemini-live-token` Edge Function | Authenticates caller JWT and mints a short-lived, single-use ephemeral token for direct WebSocket full-duplex audio (`BidiGenerateContentConstrained`) |
| **Android Client** | Public `SUPABASE_URL` and `SUPABASE_ANON_KEY` only via AI Studio Secrets -> `BuildConfig` | Zero private keys (`GEMINI_API_KEY`, `EMAIL_API_KEY`, `SUPABASE_SERVICE_ROLE_KEY`) in APK or source |

---

## 2. Prerequisites

1. A [Supabase](https://supabase.com/) project.
2. [Supabase CLI](https://supabase.com/docs/guides/cli) installed and logged in (`supabase login`).
3. A transactional email provider account (**Resend**, **Postmark**, or **SendGrid**) with a verified sender domain/address for OTP delivery.
4. A **Google AI Studio / Gemini API key** (stored ONLY in Supabase Edge Function secrets, never in the Android app).

---

## 3. Apply the Database Schema & RLS Policies

Link your local workspace to your Supabase project and push the migration (`supabase/migrations/001_veltrix_schema.sql`):

```bash
supabase link --project-ref <YOUR_PROJECT_REF>
supabase db push
```

Verify in the Supabase Dashboard (**Database -> Tables & Policies**) that:
- `public.profiles`, `public.user_settings`, `public.ai_memories`, and `public.conversations` exist with **Row Level Security enabled and forced**.
- `private_auth.email_otp_challenges` and `private_auth.email_otp_rate_limits` are not exposed to `anon` or `authenticated` roles.

---

## 4. Configure Server-Only Edge Function Secrets

Set all private credentials strictly on Supabase Edge Functions (never in `.env`, `.env.example`, Git, or Android `BuildConfig`):

```bash
supabase secrets set \
  EMAIL_PROVIDER=resend \
  EMAIL_API_KEY=<YOUR_RESEND_OR_POSTMARK_OR_SENDGRID_API_KEY> \
  EMAIL_FROM="VELTRIX <noreply@yourdomain.com>" \
  GEMINI_API_KEY=<YOUR_GEMINI_API_KEY> \
  ALLOWED_ORIGINS="https://yourdomain.com"
```

Notes:
- `SUPABASE_URL`, `SUPABASE_ANON_KEY`, and `SUPABASE_SERVICE_ROLE_KEY` are automatically injected into Supabase Edge Functions at runtime.
- Supported `EMAIL_PROVIDER` values: `resend` (default), `postmark`, `sendgrid`.
- Optional Gemini model overrides (defaults are already configured):
  - `GEMINI_MODEL_CHAT=gemini-2.5-flash`
  - `GEMINI_MODEL_VISION=gemini-2.5-flash`
  - `GEMINI_MODEL_TRANSCRIBE=gemini-2.5-flash`
  - `GEMINI_MODEL_MEMORY=gemini-2.5-flash-lite`
  - `GEMINI_MODEL_LIVE=gemini-2.5-flash-native-audio-preview-12-2025`

---

## 5. Deploy All 5 Supabase Edge Functions

Deploy the unauthenticated OTP entry points with `--no-verify-jwt` (since the user is signing in) and the authenticated endpoints with JWT verification:

```bash
supabase functions deploy send-email-otp --no-verify-jwt
supabase functions deploy verify-email-otp --no-verify-jwt
supabase functions deploy delete-user-account
supabase functions deploy gemini-proxy
supabase functions deploy gemini-live-token
```

Verify `supabase/config.toml` reflects the same JWT settings for local/CI runs.

---

## 6. Configure Public Client Credentials in AI Studio Secrets

Open the **Secrets panel in Google AI Studio** and add ONLY these two public values:

- `SUPABASE_URL` — `https://<YOUR_PROJECT_REF>.supabase.co`
- `SUPABASE_ANON_KEY` — your project's public `anon` / publishable key from **Supabase Dashboard -> Project Settings -> API**

Never add `SUPABASE_SERVICE_ROLE_KEY`, `EMAIL_API_KEY`, or `GEMINI_API_KEY` to AI Studio Secrets or `.env.example`.

---

## 7. Verification & Automated Testing

Run all automated suites before releasing a build:

```bash
# 1. Supabase Edge Function OTP lifecycle & cryptographic tests (Node.js)
node --test supabase/test/otpService.test.mjs

# 2. Android unit, Robolectric UI, and Sentinel AI core module tests
gradle :sentinel-core:testDebugUnitTest :app:testDebugUnitTest

# 3. Full Android APK compilation
gradle :app:assembleDebug
```

### Manual Device Verification Checklist
1. **Fresh Email OTP Sign-In**: Enter email -> receive 6-digit OTP email -> verify -> confirm home screen opens, profile row is created in `public.profiles`, and AI memory initializes in `public.ai_memories`.
2. **OTP Security Controls**: Confirm invalid email is rejected, resend button enforces 60s countdown, wrong OTP decrements attempts, and replaying a used OTP fails.
3. **Session Persistence & Account Switching**: Force-close and reopen VELTRIX (session restores); sign out and sign in with a second email (zero cross-account memory or history leakage).
4. **Gemini Chat, Vision, Transcription & Live Voice**: Test streaming chat, CameraX vision analysis, microphone transcription, and Gemini Live voice conversation.
5. **Sentinel AI**: Open the Security Dashboard and run a full device security scan.
6. **Account Deletion**: Trigger Delete Account in Settings -> confirm cascade removes `auth.users`, `public.profiles`, `public.user_settings`, `public.ai_memories`, and `public.conversations`.

---

## 8. Rollback Point

A complete pre-migration baseline archive of the prior Firebase configuration and source tree was preserved outside tracked source files before Phase 1 removal:

- **Archive**: `.migration-backup/veltrix-firebase-baseline.tar.gz` (gitignored)
- **SHA-256**: `7a5a81ab6b673374e213df4dcece47fba99e8f0e174bca02c5d4becdc5b2180d`

To inspect or restore from the baseline archive:

```bash
sha256sum .migration-backup/veltrix-firebase-baseline.tar.gz
tar -tzf .migration-backup/veltrix-firebase-baseline.tar.gz | head
```
