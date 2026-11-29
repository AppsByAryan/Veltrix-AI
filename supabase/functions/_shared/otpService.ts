/**
 * Pure, storage-injected OTP security service for VELTRIX Supabase Edge Functions.
 *
 * Enforces:
 * - Strict email validation & normalization
 * - Per-IP and per-email sliding-window rate limiting
 * - 60-second resend cooldown
 * - Immediate invalidation of previous codes when a fresh OTP is issued
 * - Salted PBKDF2-SHA256 storage only (never stores plaintext OTP)
 * - 5-minute expiry, 5-attempt lockout, strict single-use consumption
 * - Automatic challenge rollback if email delivery fails
 * - Generic anti-enumeration responses
 */

import {
  generateSaltHex,
  generateSixDigitOtp,
  hashOtp,
  isValidEmail,
  isValidOtpFormat,
  normalizeEmail,
  sha256Hex,
  verifyOtpHash,
} from "./otpCrypto.ts";
import type { EmailDeliveryAdapter } from "./emailProvider.ts";

export interface OtpChallengeRecord {
  emailHash: string;
  otpHash: string;
  salt: string;
  createdAtMs: number;
  expiresAtMs: number;
  attempts: number;
  maxAttempts: number;
  consumed: boolean;
  deliveryFailed: boolean;
}

export interface RateLimitResult {
  allowed: boolean;
  retryAfterSeconds: number;
}

export interface OtpStore {
  checkAndIncrementRateLimit(
    bucketKey: string,
    nowMs: number,
    windowMs: number,
    maxRequests: number,
  ): Promise<RateLimitResult>;
  getChallenge(emailHash: string): Promise<OtpChallengeRecord | null>;
  upsertChallenge(record: OtpChallengeRecord): Promise<void>;
  markChallengeDeliveryFailed(emailHash: string): Promise<void>;
  incrementChallengeAttempts(emailHash: string, nextAttempts: number): Promise<void>;
  consumeChallenge(emailHash: string): Promise<boolean>;
}

export interface OtpServiceConfig {
  otpTtlMs?: number;
  resendCooldownMs?: number;
  maxAttempts?: number;
  emailWindowMs?: number;
  maxEmailRequestsPerWindow?: number;
  ipWindowMs?: number;
  maxIpRequestsPerWindow?: number;
  verifyWindowMs?: number;
  maxVerifyRequestsPerWindow?: number;
}

export class OtpServiceError extends Error {
  readonly status: number;
  readonly reason: string;
  readonly extra: Record<string, unknown>;

  constructor(
    status: number,
    reason: string,
    message: string,
    extra: Record<string, unknown> = {},
  ) {
    super(message);
    this.name = "OtpServiceError";
    this.status = status;
    this.reason = reason;
    this.extra = extra;
  }
}

export const DEFAULT_OTP_CONFIG: Required<OtpServiceConfig> = {
  otpTtlMs: 5 * 60 * 1000,
  resendCooldownMs: 60 * 1000,
  maxAttempts: 5,
  emailWindowMs: 15 * 60 * 1000,
  maxEmailRequestsPerWindow: 5,
  ipWindowMs: 15 * 60 * 1000,
  maxIpRequestsPerWindow: 20,
  verifyWindowMs: 15 * 60 * 1000,
  maxVerifyRequestsPerWindow: 25,
};

export async function requestEmailOtpChallenge(params: {
  rawEmail: unknown;
  clientIp: string;
  store: OtpStore;
  emailAdapter: EmailDeliveryAdapter | null;
  nowMs?: number;
  config?: OtpServiceConfig;
}): Promise<{
  sent: boolean;
  cooldownSeconds: number;
  expiresInSeconds: number;
  message: string;
}> {
  const cfg = { ...DEFAULT_OTP_CONFIG, ...(params.config ?? {}) };
  const nowMs = params.nowMs ?? Date.now();
  const normalizedEmail = normalizeEmail(params.rawEmail);

  if (!isValidEmail(normalizedEmail)) {
    throw new OtpServiceError(400, "INVALID_EMAIL", "Please enter a valid email address.");
  }

  if (!params.emailAdapter) {
    throw new OtpServiceError(
      503,
      "EMAIL_PROVIDER_NOT_CONFIGURED",
      "Email delivery is not configured on the Supabase backend yet. Set EMAIL_API_KEY and EMAIL_FROM in Supabase Secrets.",
    );
  }

  const emailHash = await sha256Hex(`email:${normalizedEmail}`);
  const ipHash = await sha256Hex(`ip:${params.clientIp || "unknown"}`);

  // 1. Check IP rate limit first
  const ipLimit = await params.store.checkAndIncrementRateLimit(
    `send_ip:${ipHash}`,
    nowMs,
    cfg.ipWindowMs,
    cfg.maxIpRequestsPerWindow,
  );
  if (!ipLimit.allowed) {
    throw new OtpServiceError(
      429,
      "RATE_LIMITED",
      `Too many requests from this network. Please wait ${ipLimit.retryAfterSeconds}s and try again.`,
      { retryAfterSeconds: ipLimit.retryAfterSeconds },
    );
  }

  // 2. Enforce resend cooldown before overwriting prior active code
  const existing = await params.store.getChallenge(emailHash);
  if (existing && !existing.deliveryFailed && !existing.consumed) {
    const elapsedMs = nowMs - existing.createdAtMs;
    if (elapsedMs >= 0 && elapsedMs < cfg.resendCooldownMs) {
      const retryAfterSeconds = Math.max(1, Math.ceil((cfg.resendCooldownMs - elapsedMs) / 1000));
      throw new OtpServiceError(
        429,
        "COOLDOWN_ACTIVE",
        `Please wait ${retryAfterSeconds}s before requesting another code.`,
        { retryAfterSeconds },
      );
    }
  }

  // 3. Enforce per-email rate limit
  const emailLimit = await params.store.checkAndIncrementRateLimit(
    `send_email:${emailHash}`,
    nowMs,
    cfg.emailWindowMs,
    cfg.maxEmailRequestsPerWindow,
  );
  if (!emailLimit.allowed) {
    throw new OtpServiceError(
      429,
      "RATE_LIMITED",
      `Too many verification requests. Please wait ${emailLimit.retryAfterSeconds}s and try again.`,
      { retryAfterSeconds: emailLimit.retryAfterSeconds },
    );
  }

  // 4. Issue fresh CSPRNG 6-digit OTP & atomically invalidate any previous code
  const otp = generateSixDigitOtp();
  const salt = generateSaltHex();
  const otpHash = await hashOtp(normalizedEmail, otp, salt);

  await params.store.upsertChallenge({
    emailHash,
    otpHash,
    salt,
    createdAtMs: nowMs,
    expiresAtMs: nowMs + cfg.otpTtlMs,
    attempts: 0,
    maxAttempts: cfg.maxAttempts,
    consumed: false,
    deliveryFailed: false,
  });

  // 5. Deliver email; if delivery fails, mark challenge failed so cooldown doesn't trap user
  try {
    await params.emailAdapter.sendOtpEmail({
      toEmail: normalizedEmail,
      otp,
      expiryMinutes: Math.max(1, Math.round(cfg.otpTtlMs / 60_000)),
    });
  } catch {
    await params.store.markChallengeDeliveryFailed(emailHash);
    throw new OtpServiceError(
      502,
      "DELIVERY_FAILED",
      "Unable to deliver the verification email right now. Please try again shortly.",
    );
  }

  return {
    sent: true,
    cooldownSeconds: Math.round(cfg.resendCooldownMs / 1000),
    expiresInSeconds: Math.round(cfg.otpTtlMs / 1000),
    // Generic anti-enumeration message
    message: "If the email address is valid, a 6-digit verification code has been sent.",
  };
}

export async function verifyEmailOtpChallenge(params: {
  rawEmail: unknown;
  rawOtp: unknown;
  clientIp: string;
  store: OtpStore;
  nowMs?: number;
  config?: OtpServiceConfig;
}): Promise<{ normalizedEmail: string }> {
  const cfg = { ...DEFAULT_OTP_CONFIG, ...(params.config ?? {}) };
  const nowMs = params.nowMs ?? Date.now();
  const normalizedEmail = normalizeEmail(params.rawEmail);

  if (!isValidEmail(normalizedEmail)) {
    throw new OtpServiceError(400, "INVALID_EMAIL", "Please enter a valid email address.");
  }
  if (!isValidOtpFormat(params.rawOtp)) {
    throw new OtpServiceError(400, "INVALID_OTP_FORMAT", "Enter all 6 digits of your verification code.");
  }
  const candidateOtp = params.rawOtp.trim();

  const ipHash = await sha256Hex(`ip:${params.clientIp || "unknown"}`);
  const verifyIpLimit = await params.store.checkAndIncrementRateLimit(
    `verify_ip:${ipHash}`,
    nowMs,
    cfg.verifyWindowMs,
    cfg.maxVerifyRequestsPerWindow,
  );
  if (!verifyIpLimit.allowed) {
    throw new OtpServiceError(
      429,
      "RATE_LIMITED",
      `Too many verification attempts. Please try again in ${verifyIpLimit.retryAfterSeconds}s.`,
      { retryAfterSeconds: verifyIpLimit.retryAfterSeconds },
    );
  }

  const emailHash = await sha256Hex(`email:${normalizedEmail}`);
  const challenge = await params.store.getChallenge(emailHash);

  if (!challenge || challenge.deliveryFailed) {
    throw new OtpServiceError(
      400,
      "OTP_INVALID_OR_EXPIRED",
      "Verification code is invalid or expired. Please request a new code.",
    );
  }
  if (challenge.consumed) {
    throw new OtpServiceError(
      400,
      "OTP_ALREADY_USED",
      "This verification code has already been used. Please request a new code.",
    );
  }
  if (nowMs > challenge.expiresAtMs) {
    throw new OtpServiceError(
      400,
      "OTP_EXPIRED",
      "This verification code has expired. Tap Resend OTP to receive a new code.",
    );
  }
  if (challenge.attempts >= challenge.maxAttempts) {
    throw new OtpServiceError(
      429,
      "TOO_MANY_ATTEMPTS",
      "Too many incorrect attempts. Please request a new verification code.",
      { remainingAttempts: 0 },
    );
  }

  const matches = await verifyOtpHash(normalizedEmail, candidateOtp, challenge.salt, challenge.otpHash);
  if (!matches) {
    const nextAttempts = challenge.attempts + 1;
    await params.store.incrementChallengeAttempts(emailHash, nextAttempts);
    const remaining = Math.max(0, challenge.maxAttempts - nextAttempts);
    if (remaining === 0) {
      throw new OtpServiceError(
        429,
        "TOO_MANY_ATTEMPTS",
        "Too many incorrect attempts. Please request a new verification code.",
        { remainingAttempts: 0 },
      );
    }
    throw new OtpServiceError(
      400,
      "INCORRECT_OTP",
      `Incorrect verification code. ${remaining} attempt${remaining === 1 ? "" : "s"} remaining.`,
      { remainingAttempts: remaining },
    );
  }

  const consumed = await params.store.consumeChallenge(emailHash);
  if (!consumed) {
    throw new OtpServiceError(
      400,
      "OTP_ALREADY_USED",
      "This verification code has already been used. Please request a new code.",
    );
  }

  return { normalizedEmail };
}
