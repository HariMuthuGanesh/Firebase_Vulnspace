import nodemailer from 'npm:nodemailer@10.1.7';

export async function digestText(value: string): Promise<string> {
  return Array.from(new Uint8Array(await crypto.subtle.digest('SHA-256', new TextEncoder().encode(value))), b => b.toString(16).padStart(2, '0')).join('');
}
export function smtpConfiguration(env = (key: string) => Deno.env.get(key)) {
  const host = env('SMTP_HOST'), user = env('SMTP_USER'), pass = env('SMTP_PASSWORD'), from = env('SMTP_FROM_EMAIL');
  const port = Number(env('SMTP_PORT') || '465');
  const secure = (env('SMTP_SECURE') || String(port === 465)) === 'true';
  if (!host || !user || !pass || !from || ![465, 587].includes(port) || (port === 465 && !secure)) {
    throw new Error('Recovery SMTP is not configured');
  }
  return { from, name: env('SMTP_FROM_NAME') || 'VulnSpace', options: {
    host, port, secure, requireTLS: !secure, auth: { user, pass },
    connectionTimeout: 8000, greetingTimeout: 8000, socketTimeout: 10000, dnsTimeout: 5000,
    tls: { rejectUnauthorized: true }, disableFileAccess: true, disableUrlAccess: true,
    logger: false, debug: false,
  } };
}
type RecoveryTransport = {
  sendMail(message: { from: { name: string; address: string }; to: string[]; subject: string; text: string }): Promise<{ accepted?: unknown[]; rejected?: unknown[] }>;
  close(): void;
};
export async function sendRecoveryMail(to: string, code: string, verification: boolean,
  config = smtpConfiguration(), transport: RecoveryTransport = nodemailer.createTransport(config.options)) {
  try {
    const result = await transport.sendMail({ from: { name: config.name, address: config.from }, to: [to],
      subject: verification ? 'Verify your VulnSpace recovery email' : 'Reset your VulnSpace password',
      text: verification ? `Your verification code is ${code}. Enter it in Profile > Recovery email within 10 minutes. If you did not request this, ignore this email.`
        : `Your password recovery code is ${code}. Enter it in VulnSpace > Forgot password with your username. If you did not request this, ignore this email. Never share this code.` });
    if (!result.accepted?.length || result.rejected?.length) throw new Error('SMTP rejected delivery');
  } finally { transport.close(); }
}
