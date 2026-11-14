import { strict as assert } from 'node:assert';
import { hashRecoveryCode, newRecoveryCode, normalizeRecoveryCode } from './recovery-code.ts';
Deno.test('recovery codes contain 256 random bits and hashes accept display formatting', async () => {
  const a = newRecoveryCode(), b = newRecoveryCode();
  assert.match(a, /^[0-9a-f]{64}$/);
  assert.notEqual(a, b);
  const formatted = a.match(/.{8}/g)!.join('-').toUpperCase();
  assert.equal(normalizeRecoveryCode(formatted), a);
  assert.equal(await hashRecoveryCode(a), await hashRecoveryCode(formatted));
  assert.notEqual(await hashRecoveryCode(a), a);
  await assert.rejects(hashRecoveryCode('short'));
});
