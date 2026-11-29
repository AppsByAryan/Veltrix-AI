/**
 * Trusted server-side OTP email delivery adapter for Supabase Edge Functions.
 * Supports Resend (default) and SendGrid via server-only environment secrets:
 * - EMAIL_API_KEY
 * - EMAIL_FROM (e.g., "VELTRIX Security <no-reply@yourdomain.com>")
 * - EMAIL_PROVIDER ("resend" | "sendgrid", defaults to "resend")
 *
 * SECURITY: Never logs OTP values, recipient email addresses, or API keys.
 */

export interface EmailProviderConfig {
  provider: "resend" | "sendgrid";
  apiKey: string;
  fromAddress: string;
}

export interface EmailDeliveryAdapter {
  sendOtpEmail(params: { toEmail: string; otp: string; expiryMinutes: number }): Promise<void>;
}

export function loadEmailProviderConfig(
  getEnv: (key: string) => string | undefined,
): EmailProviderConfig | null {
  const apiKey = (getEnv("EMAIL_API_KEY") ?? "").trim();
  const fromAddress = (getEnv("EMAIL_FROM") ?? "").trim();
  if (!apiKey || !fromAddress) {
    return null;
  }
  const providerRaw = (getEnv("EMAIL_PROVIDER") ?? "resend").trim().toLowerCase();
  const provider = providerRaw === "sendgrid" ? "sendgrid" : "resend";
  return { provider, apiKey, fromAddress };
}

export function buildOtpEmailContent(otp: string, expiryMinutes: number): {
  subject: string;
  text: string;
  html: string;
} {
  // Escape strictly (OTP is already validated 6 digits)
  const safeOtp = otp.replace(/[^0-9]/g, "").slice(0, 6);
  const subject = "Your VELTRIX verification code";
  const text = [
    "VELTRIX — Secure Verification",
    "",
    `Your 6-digit verification code is: ${safeOtp}`,
    "",
    `This code expires in ${expiryMinutes} minutes and can only be used once.`,
    "If you did not request this code, you can safely ignore this email.",
  ].join("\n");

  const html = `<!DOCTYPE html>
<html lang="en">
<head><meta charset="utf-8" /></head>
<body style="margin:0;padding:24px;background-color:#10172B;font-family:-apple-system,BlinkMacSystemFont,'Segoe UI',Roboto,sans-serif;color:#F4F7FF;">
  <table role="presentation" width="100%" cellspacing="0" cellpadding="0" style="max-width:480px;margin:0 auto;background-color:#171F35;border:1px solid #263354;border-radius:16px;padding:28px;">
    <tr>
      <td style="text-align:center;padding-bottom:16px;">
        <div style="font-size:13px;letter-spacing:2px;color:#00D9FF;font-weight:700;">VELTRIX</div>
        <h1 style="margin:8px 0 4px;font-size:22px;color:#F4F7FF;">Verify your email</h1>
        <p style="margin:0;font-size:14px;color:#A8B6D6;">Your intelligence, securely connected.</p>
      </td>
    </tr>
    <tr>
      <td style="padding:18px 0;text-align:center;">
        <div style="display:inline-block;background-color:#10172B;border:1px solid #00D9FF;border-radius:12px;padding:16px 28px;font-size:32px;font-weight:700;letter-spacing:8px;color:#00D9FF;">${safeOtp}</div>
      </td>
    </tr>
    <tr>
      <td style="font-size:13px;line-height:1.5;color:#A8B6D6;text-align:center;">
        This code expires in <strong style="color:#F4F7FF;">${expiryMinutes} minutes</strong> and can only be used once.<br/>
        If you did not request this sign-in, you can safely ignore this email.
      </td>
    </tr>
  </table>
</body>
</html>`;

  return { subject, text, html };
}

export function createHttpEmailAdapter(
  config: EmailProviderConfig,
  fetchImpl: typeof fetch = fetch,
): EmailDeliveryAdapter {
  return {
    async sendOtpEmail({ toEmail, otp, expiryMinutes }): Promise<void> {
      const content = buildOtpEmailContent(otp, expiryMinutes);

      if (config.provider === "sendgrid") {
        const res = await fetchImpl("https://api.sendgrid.com/v3/mail/send", {
          method: "POST",
          headers: {
            "Authorization": `Bearer ${config.apiKey}`,
            "Content-Type": "application/json",
          },
          body: JSON.stringify({
            personalizations: [{ to: [{ email: toEmail }] }],
            from: { email: config.fromAddress },
            subject: content.subject,
            content: [
              { type: "text/plain", value: content.text },
              { type: "text/html", value: content.html },
            ],
          }),
        });
        if (!res.ok) {
          throw new Error(`Email provider rejected delivery (HTTP ${res.status}).`);
        }
        return;
      }

      const res = await fetchImpl("https://api.resend.com/emails", {
        method: "POST",
        headers: {
          "Authorization": `Bearer ${config.apiKey}`,
          "Content-Type": "application/json",
        },
        body: JSON.stringify({
          from: config.fromAddress,
          to: [toEmail],
          subject: content.subject,
          text: content.text,
          html: content.html,
        }),
      });
      if (!res.ok) {
        throw new Error(`Email provider rejected delivery (HTTP ${res.status}).`);
      }
    },
  };
}
