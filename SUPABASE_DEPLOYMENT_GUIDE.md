# VELTRIX — Supabase & Direct Gemini Deployment Guide (Stage 2)

This guide covers deploying the VELTRIX backend on the **Veltrix** Supabase project (`https://vkgqznryahkwoylzbtvw.supabase.co`) with **zero Firebase dependencies** remaining anywhere in the Android app.

---

## 1. Architecture Summary

| Layer | Implementation | Security Boundary |
|---|---|---|
| **Authentication** | Supabase Auth: Passwordless Email OTP (`send-email-otp`, `verify-email-otp`), Email/Password Registration & Login (`/auth/v1/signup`, `/auth/v1/token?grant_type=password`), Password Reset (`/auth/v1/recover`), Google OAuth PKCE (`/auth/v1/authorize?provider=google` -> `veltrix://auth-callback` -> `/auth/v1/token?grant_type=pkce`), Auto Token Refresh & Logout | RFC 7636 S256 PKCE single-use verifiers; salted PBKDF2-SHA256 OTP hashes in `private_auth` (`service_role` only); zero client secrets in APK |
| **Database** | Supabase PostgreSQL (`public.profiles`, `public.user_settings`, `public.user_app_data`, `public.ai_memories`, `public.conversations`) | `ENABLE` + `FORCE ROW LEVEL SECURITY` on every table; `REVOKE ALL FROM anon, public`; strict `auth.uid() = id / user_id` policies; `user_id` immutability triggers; `auth.users` signup bootstrap trigger |
| **Account Deletion** | `delete-user-account` Edge Function | Verifies caller JWT (`auth.getUser()`), cascades deletion across `auth.users` and all user tables |
| **Multi-Provider AI Router & Zero-Budget Guard** | `ai-router` Edge Function + `public.ai_service_config` + `public.ai_usage_logs` + `private_auth.ai_rate_limits` | Enforces instant kill switch (`VELTRIX_FREE_TIER_ENABLED` env var or DB flag), strict free-tier Gemini allowlist (`gemini-2.5-flash`, `gemini-2.5-flash-lite`), rolling per-user rate limit, daily/monthly quotas, and `CHECK (allow_paid_fallback = false)`. Never receives or stores user BYOK keys. |
| **Gemini Legacy Proxy & Live Voice** | `gemini-proxy` & `gemini-live-token` Edge Functions | Both invoke `enforceFreeTierGuard(...)` so legacy endpoints and ephemeral Live tokens cannot bypass quotas or the emergency kill switch |
| **User BYOK Keys (Device-Only)** | Android Keystore AES-256-GCM (`EncryptedByokKeyVault`) | Supports Google Gemini, OpenAI, Anthropic, and OpenRouter directly from the device over HTTPS; never transmitted to or persisted on Supabase |
| **Android Client** | Public `SUPABASE_URL` and `SUPABASE_ANON_KEY` (publishable key) via AI Studio Secrets -> `BuildConfig` | Zero private keys (`SUPABASE_SERVICE_ROLE_KEY`, `EMAIL_API_KEY`, `GEMINI_API_KEY`) in APK or source |

---

## 2. Apply Database Migrations (`001`, `002`, & `003`)

Link your workspace to the **Veltrix** Supabase project (`vkgqznryahkwoylzbtvw`) and push all migrations:

```bash
supabase link --project-ref vkgqznryahkwoylzbtvw
supabase db push
```

Verify in **Supabase Dashboard -> Database -> Tables & Policies**:
- `public.profiles`, `public.user_settings`, `public.user_app_data`, `public.ai_memories`, `public.conversations`, `public.ai_service_config`, and `public.ai_usage_logs` exist with **Row Level Security enabled and forced** and zero `anon` privileges.
- `public.ai_service_config` has `allow_paid_fallback = false` enforced by a PostgreSQL `CHECK` constraint.
- `auth.users` has trigger `on_auth_user_created_veltrix` to auto-initialize `public.profiles` and `public.user_settings`.
- `private_auth.otp_challenges`, `private_auth.otp_rate_limits`, and `private_auth.ai_rate_limits` are inaccessible to `anon` and `authenticated`.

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

## 4. Configure Server-Only Edge Function Secrets & Emergency Kill Switch

Set all private credentials strictly on Supabase Edge Functions (never in `.env`, `.env.example`, Git, or Android `BuildConfig`):

```bash
supabase secrets set \
  EMAIL_PROVIDER=resend \
  EMAIL_API_KEY=<YOUR_RESEND_OR_POSTMARK_OR_SENDGRID_API_KEY> \
  EMAIL_FROM="VELTRIX <noreply@yourdomain.com>" \
  GEMINI_API_KEY=<YOUR_GEMINI_API_KEY> \
  VELTRIX_FREE_TIER_ENABLED=true \
  ALLOWED_ORIGINS="https://yourdomain.com"
```

### Emergency Free Tier Kill Switch (Instant Zero-Budget Protection)
To pause all Free Tier traffic immediately without pushing a new app build:
1. **Option 1 (Instant Secret Override):**
   ```bash
   supabase secrets set VELTRIX_FREE_TIER_ENABLED=false
   ```
2. **Option 2 (Database Toggle + Custom Message):**
   ```sql
   UPDATE public.ai_service_config
   SET free_tier_enabled = false,
       kill_switch_message = 'Free Tier is temporarily paused for maintenance. Connect your own API key (BYOK) in Settings.'
   WHERE id = 1;
   ```
BYOK users continue working uninterrupted because BYOK traffic goes directly from their Android device to their chosen provider.

---

## 5. Deploy All 6 Supabase Edge Functions

```bash
supabase functions deploy send-email-otp --no-verify-jwt
supabase functions deploy verify-email-otp --no-verify-jwt
supabase functions deploy delete-user-account
supabase functions deploy ai-router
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
# 1. Supabase Edge Function OTP & Zero-Budget policy tests (Node.js)
node --test supabase/test/otpService.test.mjs supabase/test/zeroBudgetGuard.test.mjs

# 2. Android unit, Robolectric UI, Multi-Provider/Zero-Budget, Auth/RLS, and Sentinel AI tests
gradle :sentinel-core:testDebugUnitTest :app:testDebugUnitTest

# 3. Full Android Debug APK build & Release Kotlin compilation
gradle :app:assembleDebug :app:compileReleaseKotlin
```

