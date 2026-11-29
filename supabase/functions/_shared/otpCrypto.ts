/**
 * Cryptographic primitives for VELTRIX Email OTP authentication.
 * Uses exclusively Web Crypto API (`crypto.getRandomValues`, SHA-256, PBKDF2-SHA256)
 * so the same module runs cleanly on Deno (Supabase Edge Functions) and Node.js tests.
 */

const EMAIL_PATTERN = /^[a-z0-9.!#$%&'*+/=?^_`{|}~-]+@[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?(?:\.[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?)+$/;
const OTP_PATTERN = /^\d{6}$/;

export const PBKDF2_ITERATIONS = 100_000;
export const OTP_SALT_BYTES = 16;

export function normalizeEmail(raw: unknown): string {
  if (typeof raw !== "string") return "";
  return raw.trim().toLowerCase();
}

export function isValidEmail(email: string): boolean {
  if (!email || email.length > 254) return false;
  if (email.includes("\r") || email.includes("\n") || email.includes("\0")) return false;
  return EMAIL_PATTERN.test(email);
}

export function isValidOtpFormat(raw: unknown): raw is string {
  return typeof raw === "string" && OTP_PATTERN.test(raw.trim());
}

/**
 * Generates a cryptographically secure 6-digit numeric OTP using rejection sampling
 * to eliminate modulo bias across [0, 999999].
 */
export function generateSixDigitOtp(): string {
  const range = 1_000_000;
  const maxUnbiased = Math.floor(0x1_0000_0000 / range) * range;
  const buf = new Uint32Array(1);
  while (true) {
    crypto.getRandomValues(buf);
    const value = buf[0];
    if (value < maxUnbiased) {
      return String(value % range).padStart(6, "0");
    }
  }
}

export function generateSaltHex(byteLength = OTP_SALT_BYTES): string {
  const bytes = new Uint8Array(byteLength);
  crypto.getRandomValues(bytes);
  return bytesToHex(bytes);
}

export async function sha256Hex(input: string): Promise<string> {
  const encoded = new TextEncoder().encode(input);
  const digest = await crypto.subtle.digest("SHA-256", encoded);
  return bytesToHex(new Uint8Array(digest));
}

export async function hashOtp(
  normalizedEmail: string,
  otp: string,
  saltHex: string,
): Promise<string> {
  const encoder = new TextEncoder();
  const keyMaterial = await crypto.subtle.importKey(
    "raw",
    encoder.encode(`${normalizedEmail}:${otp}`),
    { name: "PBKDF2" },
    false,
    ["deriveBits"],
  );
  const derived = await crypto.subtle.deriveBits(
    {
      name: "PBKDF2",
      hash: "SHA-256",
      salt: hexToBytes(saltHex),
      iterations: PBKDF2_ITERATIONS,
    },
    keyMaterial,
    256,
  );
  return bytesToHex(new Uint8Array(derived));
}

/**
 * Constant-time hex string comparison to prevent timing side channels.
 */
export function constantTimeEqualHex(a: string, b: string): boolean {
  if (a.length !== b.length || a.length === 0) return false;
  let diff = 0;
  for (let i = 0; i < a.length; i++) {
    diff |= a.charCodeAt(i) ^ b.charCodeAt(i);
  }
  return diff === 0;
}

export async function verifyOtpHash(
  normalizedEmail: string,
  candidateOtp: string,
  saltHex: string,
  expectedHashHex: string,
): Promise<boolean> {
  const computed = await hashOtp(normalizedEmail, candidateOtp, saltHex);
  return constantTimeEqualHex(computed, expectedHashHex);
}

function bytesToHex(bytes: Uint8Array): string {
  let out = "";
  for (let i = 0; i < bytes.length; i++) {
    out += bytes[i].toString(16).padStart(2, "0");
  }
  return out;
}

function hexToBytes(hex: string): Uint8Array {
  const clean = hex.length % 2 === 0 ? hex : `0${hex}`;
  const out = new Uint8Array(clean.length / 2);
  for (let i = 0; i < out.length; i++) {
    out[i] = parseInt(clean.slice(i * 2, i * 2 + 2), 16);
  }
  return out;
}
