import test from "node:test";
import assert from "node:assert/strict";

import {
  generateSaltHex,
  generateSixDigitOtp,
  hashOtp,
  isValidEmail,
  isValidOtpFormat,
  normalizeEmail,
  verifyOtpHash,
} from "../functions/_shared/otpCrypto.ts";
import {
  OtpServiceError,
  requestEmailOtpChallenge,
  verifyEmailOtpChallenge,
} from "../functions/_shared/otpService.ts";

class InMemoryOtpStore {
  challenges = new Map();
  rateLimits = new Map();

  async checkAndIncrementRateLimit(bucketKey, nowMs, windowMs, maxRequests) {
    const existing = this.rateLimits.get(bucketKey);
    if (!existing || nowMs - existing.windowStartMs >= windowMs) {
      this.rateLimits.set(bucketKey, { windowStartMs: nowMs, count: 1 });
      return { allowed: true, retryAfterSeconds: 0 };
    }
    if (existing.count >= maxRequests) {
      const remainingMs = Math.max(1000, windowMs - (nowMs - existing.windowStartMs));
      return { allowed: false, retryAfterSeconds: Math.ceil(remainingMs / 1000) };
    }
    existing.count += 1;
    return { allowed: true, retryAfterSeconds: 0 };
  }

  async getChallenge(emailHash) {
    const record = this.challenges.get(emailHash);
    return record ? { ...record } : null;
  }

  async upsertChallenge(record) {
    this.challenges.set(record.emailHash, { ...record });
  }

  async markChallengeDeliveryFailed(emailHash) {
    const record = this.challenges.get(emailHash);
    if (record) {
      record.deliveryFailed = true;
    }
  }

  async incrementChallengeAttempts(emailHash, nextAttempts) {
    const record = this.challenges.get(emailHash);
    if (record) {
      record.attempts = nextAttempts;
    }
  }

  async consumeChallenge(emailHash) {
    const record = this.challenges.get(emailHash);
    if (!record || record.consumed || record.deliveryFailed) return false;
    record.consumed = true;
    return true;
  }
}

test("crypto helpers generate valid 6-digit OTPs and salted PBKDF2 hashes", async () => {
  const otp = generateSixDigitOtp();
  assert.equal(isValidOtpFormat(otp), true);
  assert.equal(isValidOtpFormat("12345"), false);
  assert.equal(isValidOtpFormat("12a456"), false);

  assert.equal(normalizeEmail("  User.Test@Example.COM "), "user.test@example.com");
  assert.equal(isValidEmail("user@example.com"), true);
  assert.equal(isValidEmail("not-an-email"), false);

  const salt = generateSaltHex();
  const hash = await hashOtp("user@example.com", otp, salt);
  assert.notEqual(hash, otp);
  assert.equal(await verifyOtpHash("user@example.com", otp, salt, hash), true);
  assert.equal(await verifyOtpHash("user@example.com", "000000", salt, hash), otp === "000000");
  assert.equal(await verifyOtpHash("other@example.com", otp, salt, hash), false);
});

test("OTP lifecycle enforces hashed storage, single-use consumption, and replay rejection", async () => {
  const store = new InMemoryOtpStore();
  let deliveredOtp = "";
  const emailAdapter = {
    async sendOtpEmail({ otp }) {
      deliveredOtp = otp;
    },
  };

  const t0 = 1_700_000_000_000;
  const sendRes = await requestEmailOtpChallenge({
    rawEmail: "Aryan@Example.com",
    clientIp: "203.0.113.10",
    store,
    emailAdapter,
    nowMs: t0,
  });

  assert.equal(sendRes.sent, true);
  assert.equal(isValidOtpFormat(deliveredOtp), true);

  // Stored challenge must never contain plaintext OTP.
  const stored = [...store.challenges.values()][0];
  assert.ok(stored);
  assert.notEqual(stored.otpHash, deliveredOtp);
  assert.equal(stored.otpHash.includes(deliveredOtp), false);

  // Valid verification succeeds once.
  const verified = await verifyEmailOtpChallenge({
    rawEmail: "aryan@example.com",
    rawOtp: deliveredOtp,
    clientIp: "203.0.113.10",
    store,
    nowMs: t0 + 10_000,
  });
  assert.equal(verified.normalizedEmail, "aryan@example.com");

  // Replaying the exact same OTP must fail.
  await assert.rejects(
    () =>
      verifyEmailOtpChallenge({
        rawEmail: "aryan@example.com",
        rawOtp: deliveredOtp,
        clientIp: "203.0.113.10",
        store,
        nowMs: t0 + 12_000,
      }),
    (err) => err instanceof OtpServiceError && err.reason === "OTP_ALREADY_USED",
  );
});

test("resend cooldown blocks rapid resends and invalidates prior OTP once cooldown passes", async () => {
  const store = new InMemoryOtpStore();
  const sentCodes = [];
  const emailAdapter = {
    async sendOtpEmail({ otp }) {
      sentCodes.push(otp);
    },
  };

  const t0 = 1_700_000_000_000;
  await requestEmailOtpChallenge({
    rawEmail: "user@example.com",
    clientIp: "203.0.113.20",
    store,
    emailAdapter,
    nowMs: t0,
  });

  // 15 seconds later -> cooldown active
  await assert.rejects(
    () =>
      requestEmailOtpChallenge({
        rawEmail: "user@example.com",
        clientIp: "203.0.113.20",
        store,
        emailAdapter,
        nowMs: t0 + 15_000,
      }),
    (err) => err instanceof OtpServiceError && err.reason === "COOLDOWN_ACTIVE" && err.status === 429,
  );

  // 61 seconds later -> new OTP issued; old OTP invalidated
  await requestEmailOtpChallenge({
    rawEmail: "user@example.com",
    clientIp: "203.0.113.20",
    store,
    emailAdapter,
    nowMs: t0 + 61_000,
  });
  assert.equal(sentCodes.length, 2);

  if (sentCodes[0] !== sentCodes[1]) {
    await assert.rejects(
      () =>
        verifyEmailOtpChallenge({
          rawEmail: "user@example.com",
          rawOtp: sentCodes[0],
          clientIp: "203.0.113.20",
          store,
          nowMs: t0 + 62_000,
        }),
      (err) => err instanceof OtpServiceError && err.reason === "INCORRECT_OTP",
    );
  }

  const verified = await verifyEmailOtpChallenge({
    rawEmail: "user@example.com",
    rawOtp: sentCodes[1],
    clientIp: "203.0.113.20",
    store,
    nowMs: t0 + 63_000,
  });
  assert.equal(verified.normalizedEmail, "user@example.com");
});

test("expired OTP and 5 wrong attempts are strictly rejected", async () => {
  const store = new InMemoryOtpStore();
  let issuedOtp = "";
  const emailAdapter = {
    async sendOtpEmail({ otp }) {
      issuedOtp = otp;
    },
  };

  const t0 = 1_700_000_000_000;
  await requestEmailOtpChallenge({
    rawEmail: "lockout@example.com",
    clientIp: "203.0.113.30",
    store,
    emailAdapter,
    nowMs: t0,
  });

  // Expiry check (> 5 minutes)
  await assert.rejects(
    () =>
      verifyEmailOtpChallenge({
        rawEmail: "lockout@example.com",
        rawOtp: issuedOtp,
        clientIp: "203.0.113.30",
        store,
        nowMs: t0 + 5 * 60 * 1000 + 1,
      }),
    (err) => err instanceof OtpServiceError && err.reason === "OTP_EXPIRED",
  );

  // Attempt lockout after 5 wrong guesses
  const wrongOtp = issuedOtp === "111111" ? "222222" : "111111";
  for (let i = 1; i <= 4; i++) {
    await assert.rejects(
      () =>
        verifyEmailOtpChallenge({
          rawEmail: "lockout@example.com",
          rawOtp: wrongOtp,
          clientIp: "203.0.113.30",
          store,
          nowMs: t0 + i * 1000,
        }),
      (err) => err instanceof OtpServiceError && err.reason === "INCORRECT_OTP",
    );
  }

  // 5th wrong guess triggers lockout
  await assert.rejects(
    () =>
      verifyEmailOtpChallenge({
        rawEmail: "lockout@example.com",
        rawOtp: wrongOtp,
        clientIp: "203.0.113.30",
        store,
        nowMs: t0 + 5_000,
      }),
    (err) => err instanceof OtpServiceError && err.reason === "TOO_MANY_ATTEMPTS" && err.status === 429,
  );

  // Even correct OTP is now locked out
  await assert.rejects(
    () =>
      verifyEmailOtpChallenge({
        rawEmail: "lockout@example.com",
        rawOtp: issuedOtp,
        clientIp: "203.0.113.30",
        store,
        nowMs: t0 + 6_000,
      }),
    (err) => err instanceof OtpServiceError && err.reason === "TOO_MANY_ATTEMPTS",
  );
});

test("email delivery failure marks challenge failed so user is not trapped by cooldown", async () => {
  const store = new InMemoryOtpStore();
  let shouldFail = true;
  let deliveredOtp = "";
  const emailAdapter = {
    async sendOtpEmail({ otp }) {
      if (shouldFail) throw new Error("Provider outage");
      deliveredOtp = otp;
    },
  };

  const t0 = 1_700_000_000_000;
  await assert.rejects(
    () =>
      requestEmailOtpChallenge({
        rawEmail: "retry@example.com",
        clientIp: "203.0.113.40",
        store,
        emailAdapter,
        nowMs: t0,
      }),
    (err) => err instanceof OtpServiceError && err.reason === "DELIVERY_FAILED" && err.status === 502,
  );

  // Immediate retry succeeds because failed delivery does not lock cooldown
  shouldFail = false;
  const res = await requestEmailOtpChallenge({
    rawEmail: "retry@example.com",
    clientIp: "203.0.113.40",
    store,
    emailAdapter,
    nowMs: t0 + 2_000,
  });
  assert.equal(res.sent, true);
  assert.equal(isValidOtpFormat(deliveredOtp), true);
});
