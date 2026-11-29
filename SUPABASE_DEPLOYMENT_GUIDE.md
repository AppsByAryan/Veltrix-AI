# VELTRIX — Supabase & Direct Gemini Deployment Guide (Stage 2)

This guide covers deploying the VELTRIX backend on the **Veltrix** Supabase project (`https://vkgqznryahkwoylzbtvw.supabase.co`) with **zero Firebase dependencies** remaining anywhere in the Android app.

---

## 1. Architecture Summary

| Layer | Implementation | Security Boundary |
|---|---|---|
| **Authentication** | Supabase Auth: Passwordless Email OTP (`send-email-otp`, `verify-email-otp`), Email/Password Registration & Login (`/auth/v1/signup`, `/auth/v1/token?grant_type=password`), Password Reset (`/auth/v1/recover`), Google OAuth PKCE (`/auth/v1/authorize?provider=google` -> `veltrix://auth-callback` -> `/auth/v1/token?grant_type=pkce`), Auto Token Refresh & Logout | RFC 7636 S256 PKCE single-use verifiers; salted PBKDF2-SHA256 OTP hashes in `private_auth` (`service_role` only); zero client secrets in APK |
| **Database** | Supabase PostgreSQL (`public.profiles`, `public.user_settings`, `public.user_app_data`, `public.ai_memories`, `public.conversations`) | `ENABLE` + `FORCE ROW LEVEL SECURITY` on every table; `REVOKE ALL FROM anon, public`; strict `auth.uid() = id / user_id` policies; `user_id` immutability triggers; `auth.users` signup bootstrap trigger |
| **Account Deletion** | `delete-user-account` Edge Function | Verifies caller JWT (`auth.getUser()`), cascades deletion across `auth.users` and all user tables |
| **Gemini AI, Vision & Audio** | `gemini-proxy` Edge Function | Holds `GEMINI_API_KEY` exclusively server-side; authenticates caller JWT before proxying streaming chat, audio transcription, vision analysis, and structured memory extraction |
| **Gemini Live Voice** | `gemini-live-token` Edge Function | Authenticates caller JWT and mints a short-lived, single-use ephemeral token for direct WebSocket full-duplex audio |
| **Android Client** | Public `SUPABASE_URL` and `SUPABASE_ANON_KEY` (publishable key) via AI Studio Secrets -> `BuildConfig` | Zero private keys (`SUPABASE_SERVICE_ROLE_KEY`, `EMAIL_API_KEY`, `GEMINI_API_KEY`) in APK or source |

---

## 2. Apply Database Migrations (`001` & `002`)

Link your workspace to the **Veltrix** Supabase project (`vkgqznryahkwoylzbtvw`) and push both migrations:

```bash
supabase link --project-ref vkgqznryahkwoylzbtvw
supabase db push
```

Verify in **Supabase Dashboard -> Database -> Tables & Policies**:
- `public.profiles`, `public.user_settings`, `public.user_app_data`, `public.ai_memories`, and `public.conversations` exist with **Row Level Security enabled and forced** and zero `anon` privileges.
- `auth.users` has trigger `on_auth_user_created_veltrix` to auto-initialize `public.profiles` and `public.user_settings`.
- `private_auth.otp_challenges` and `private_auth.otp_rate_limits` are inaccessible to `anon` and `authenticated`.

---

## 3. Configure Supabase Authentication Dashboard (Required Manual Steps)

In **Supabase Dashboard (`vkgqznryahkwoylzbtvw`) -> Authentication**:

1. **URL Configuration -> Redirect URLs**:
   - Add `veltrix://auth-callback` (required for Google OAuth PKCE and Password Reset deep links back into the Android app).
2. **Providers -> Email**:
   - Ensure Email provider is enabled for Email/Password signup, login, and password reset.
   - Configure SMTP or transactional email sender for password reset and email confirmation links.
3. **Providers -> Google**:
   - Enable **Google** provider and enter your Google Cloud OAuth 2.0 Web Client ID & Client Secret in the Supabase Dashboard (never in the Android app).
   - Add Supabase's callback URL `https://vkgqznryahkwoylzbtvw.supabase.co/auth/v1/callback` as an Authorized Redirect URI in Google Cloud Console.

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

---

## 5. Deploy All 5 Supabase Edge Functions

```bash
supabase functions deploy send-email-otp --no-verify-jwt
supabase functions deploy verify-email-otp --no-verify-jwt
supabase functions deploy delete-user-account
supabase functions deploy gemini-proxy
supabase functions deploy gemini-live-token
```

---

## 6. Configure Public Client Credentials in AI Studio Secrets / CI

Set ONLY these two public values in the **AI Studio Secrets panel** (and GitHub Actions secrets if building via CI):

- `SUPABASE_URL` = `https://vkgqznryahkwoylzbtvw.supabase.co`
- `SUPABASE_ANON_KEY` = your project's public publishable / anon key from **Supabase Dashboard -> Project Settings -> API**

Never place `SUPABASE_SERVICE_ROLE_KEY`, `EMAIL_API_KEY`, or `GEMINI_API_KEY` in Android secrets or `.env.example`.

---

## 7. Verification Commands

```bash
# 1. Supabase Edge Function OTP tests (Node.js)
node --test supabase/test/otpService.test.mjs

# 2. Android unit, Robolectric UI, Stage 2 Auth/RLS, and Sentinel AI tests
gradle :sentinel-core:testDebugUnitTest :app:testDebugUnitTest

# 3. Full Android APK build
gradle :app:assembleDebug
```
