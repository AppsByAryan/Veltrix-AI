import { createClient, type SupabaseClient } from "npm:@supabase/supabase-js@2.49.4";
import type { OtpChallengeRecord, OtpStore, RateLimitResult } from "./otpService.ts";

export function createServiceRoleClient(): SupabaseClient {
  const url = Deno.env.get("SUPABASE_URL") ?? "";
  const serviceKey = Deno.env.get("SUPABASE_SERVICE_ROLE_KEY") ?? "";
  if (!url || !serviceKey) {
    throw new Error("Missing SUPABASE_URL or SUPABASE_SERVICE_ROLE_KEY in Edge Function environment.");
  }
  return createClient(url, serviceKey, {
    auth: {
      persistSession: false,
      autoRefreshToken: false,
    },
  });
}

export function createSupabaseOtpStore(adminClient: SupabaseClient): OtpStore {
  return {
    async checkAndIncrementRateLimit(
      bucketKey: string,
      nowMs: number,
      windowMs: number,
      maxRequests: number,
    ): Promise<RateLimitResult> {
      const { data, error } = await adminClient.rpc("veltrix_otp_check_rate_limit", {
        p_bucket_key: bucketKey,
        p_now_ms: nowMs,
        p_window_ms: windowMs,
        p_max_requests: maxRequests,
      });
      if (error) {
        throw new Error(`Rate limit check failed: ${error.message}`);
      }
      const row = Array.isArray(data) ? data[0] : data;
      return {
        allowed: Boolean(row?.allowed),
        retryAfterSeconds: Number(row?.retry_after_seconds ?? 0),
      };
    },

    async getChallenge(emailHash: string): Promise<OtpChallengeRecord | null> {
      const { data, error } = await adminClient.rpc("veltrix_otp_get_challenge", {
        p_email_hash: emailHash,
      });
      if (error) {
        throw new Error(`Challenge lookup failed: ${error.message}`);
      }
      const row = Array.isArray(data) ? data[0] : data;
      if (!row) return null;
      return {
        emailHash: String(row.email_hash),
        otpHash: String(row.otp_hash),
        salt: String(row.salt),
        createdAtMs: Number(row.created_at_ms),
        expiresAtMs: Number(row.expires_at_ms),
        attempts: Number(row.attempts),
        maxAttempts: Number(row.max_attempts),
        consumed: Boolean(row.consumed),
        deliveryFailed: Boolean(row.delivery_failed),
      };
    },

    async upsertChallenge(record: OtpChallengeRecord): Promise<void> {
      const { error } = await adminClient.rpc("veltrix_otp_upsert_challenge", {
        p_email_hash: record.emailHash,
        p_otp_hash: record.otpHash,
        p_salt: record.salt,
        p_created_at_ms: record.createdAtMs,
        p_expires_at_ms: record.expiresAtMs,
        p_max_attempts: record.maxAttempts,
      });
      if (error) {
        throw new Error(`Challenge upsert failed: ${error.message}`);
      }
    },

    async markChallengeDeliveryFailed(emailHash: string): Promise<void> {
      const { error } = await adminClient.rpc("veltrix_otp_mark_delivery_failed", {
        p_email_hash: emailHash,
      });
      if (error) {
        throw new Error(`Challenge rollback failed: ${error.message}`);
      }
    },

    async incrementChallengeAttempts(emailHash: string, nextAttempts: number): Promise<void> {
      const { error } = await adminClient.rpc("veltrix_otp_increment_attempts", {
        p_email_hash: emailHash,
        p_next_attempts: nextAttempts,
      });
      if (error) {
        throw new Error(`Attempt increment failed: ${error.message}`);
      }
    },

    async consumeChallenge(emailHash: string): Promise<boolean> {
      const { data, error } = await adminClient.rpc("veltrix_otp_consume_challenge", {
        p_email_hash: emailHash,
      });
      if (error) {
        throw new Error(`Challenge consumption failed: ${error.message}`);
      }
      return Boolean(data);
    },
  };
}
