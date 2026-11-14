export function newRecoveryCode(): string {
  return Array.from(crypto.getRandomValues(new Uint8Array(32)), b => b.toString(16).padStart(2, '0')).join('');
}
export function normalizeRecoveryCode(value: string): string { return value.replace(/[\s-]/g, '').toLowerCase(); }
export async function hashRecoveryCode(value: string): Promise<string> {
  const code = normalizeRecoveryCode(value);
  if (!/^[0-9a-f]{64}$/.test(code)) throw new Error('Invalid recovery code');
  return Array.from(new Uint8Array(await crypto.subtle.digest('SHA-256', new TextEncoder().encode(code))), b => b.toString(16).padStart(2, '0')).join('');
}
