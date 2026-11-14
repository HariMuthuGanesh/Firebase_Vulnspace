import { createClient } from 'npm:@supabase/supabase-js@2.118.0';
import { digestText, sendRecoveryMail } from '../_shared/recovery-mail.ts';
import { hashRecoveryCode, newRecoveryCode } from '../_shared/recovery-code.ts';

// Deploy with --no-verify-jwt: issue verifies its own user JWT; redeem verifies a
// 256-bit bearer recovery secret. Neither operation trusts a client user ID.
Deno.serve(async (req: Request) => {
  const headers = { 'Content-Type': 'application/json', 'Cache-Control': 'no-store' };
  const reply = (status: number, body: unknown) => new Response(JSON.stringify(body), { status, headers });
  if (req.method !== 'POST') return reply(405, { error: 'Method not allowed.' });
  const url = Deno.env.get('SUPABASE_URL')!;
  const key = Deno.env.get('SUPABASE_SERVICE_ROLE_KEY')!;
  const admin = createClient(url, key, { auth: { persistSession: false, autoRefreshToken: false } });
  try {
    const body = await req.json();
    if (!['issue', 'redeem', 'set_email', 'verify_email', 'request_email', 'status'].includes(body.action)) return reply(400, { error: 'Invalid request.' });
    if (body.action === 'status') {
      const token = req.headers.get('Authorization')?.replace(/^Bearer\s+/i, '');
      const { data: { user }, error } = await admin.auth.getUser(token || 'invalid');
      if (error || !user) return reply(401, { error: 'Sign in again.' });
      const { data: contact, error: contactError } = await admin.from('member_recovery_contacts').select('email,verified_at').eq('user_id', user.id).maybeSingle();
      if (contactError) throw new Error('Lookup failed');
      return reply(200, { email: contact?.verified_at ? contact.email : null });
    }
    const { data: allowed, error: rateError } = await admin.rpc('allow_recovery_attempt', { p_bucket: 'global', p_limit: 500 });
    if (rateError || !allowed) return reply(429, { error: 'Recovery is temporarily unavailable. Try again later.' });
    if (body.action === 'request_email') {
      const generic = { message: 'If a verified recovery email is set up, a code will arrive shortly.' };
      if (typeof body.username !== 'string' || !/^[a-z0-9_-]{3,24}$/i.test(body.username)) return reply(200, generic);
      const username = body.username.toLowerCase();
      // Hash the key to avoid retaining usernames in operational rate-limit records.
      const { data: canSend, error: sendRateError } = await admin.rpc('allow_recovery_attempt', { p_bucket: `email:${await digestText(username)}`, p_limit: 3 });
      if (sendRateError || !canSend) return reply(200, generic);
      const { data: contact, error: contactError } = await admin.rpc('find_member_recovery_email', { p_username: username });
      if (contactError) throw new Error('Lookup unavailable');
      if (contact) {
        try {
          const { data: link, error: linkError } = await admin.auth.admin.generateLink({ type: 'recovery', email: `${username}@members.vulnspace.invalid` });
          if (linkError || !link.properties?.email_otp) throw new Error('Token unavailable');
          await sendRecoveryMail(contact, link.properties.email_otp, false);
        } catch { console.error('recovery_email_delivery_failed'); }
      }
      return reply(200, generic);
    }
    if (body.action === 'verify_email') {
      const token = req.headers.get('Authorization')?.replace(/^Bearer\s+/i, '');
      const { data: { user }, error } = await admin.auth.getUser(token || 'invalid');
      if (error || !user) return reply(401, { error: 'Sign in again.' });
      if (typeof body.code !== 'string' || !/^\d{6}$/.test(body.code)) return reply(400, { error: 'Enter the six-digit verification code.' });
      const { data: verified, error: verifyError } = await admin.rpc('verify_recovery_contact', { p_user: user.id, p_hash: await digestText(`${user.id}:${body.code}`) });
      if (verifyError || !verified) return reply(400, { error: 'Code is incorrect or expired. Request a new code.' });
      return reply(200, { message: 'Recovery email verified.' });
    }
    if (body.action === 'issue' || body.action === 'set_email') {
      const token = req.headers.get('Authorization')?.replace(/^Bearer\s+/i, '');
      const { data: { user }, error } = await admin.auth.getUser(token || 'invalid');
      if (error || !user || user.is_anonymous || !user.email?.endsWith('@members.vulnspace.invalid')) return reply(401, { error: 'Sign in to your member account.' });
      const { data: userAllowed, error: userRateError } = await admin.rpc('allow_recovery_attempt', { p_bucket: `issue:${user.id}`, p_limit: 5 });
      if (userRateError || !userAllowed) return reply(429, { error: 'Please try again later.' });
      if (typeof body.password !== 'string' || body.password.length > 128) return reply(400, { error: 'Enter your current password.' });
      // Separate client so reauthentication never replaces the admin Authorization header.
      const verifier = createClient(url, Deno.env.get('SUPABASE_ANON_KEY')!, { auth: { persistSession: false, autoRefreshToken: false } });
      const { data: verified, error: verifyError } = await verifier.auth.signInWithPassword({ email: user.email, password: body.password });
      if (verifyError || verified.user?.id !== user.id) return reply(401, { error: 'Current password is incorrect.' });
      if (verified.session) await admin.auth.admin.signOut(verified.session.access_token, 'local');
      if (body.action === 'set_email') {
        const email = typeof body.email === 'string' ? body.email.trim().toLowerCase() : '';
        if (email.length > 254 || !/^[^\s@]+@[^\s@]+\.[^\s@]+$/.test(email) || email.endsWith('.invalid')) return reply(400, { error: 'Enter a valid recovery email.' });
        const code = String(crypto.getRandomValues(new Uint32Array(1))[0] % 1000000).padStart(6, '0');
        const hash = await digestText(`${user.id}:${code}`);
        const { error: saveError } = await admin.rpc('set_pending_recovery_contact', { p_user: user.id, p_email: email, p_hash: hash });
        if (saveError) throw new Error('Save failed');
        await sendRecoveryMail(email, code, true);
        return reply(200, { message: 'Verification code sent.' });
      }
      const code = newRecoveryCode();
      const { error: saveError } = await admin.from('member_recovery_codes').upsert({ user_id: user.id, code_hash: await hashRecoveryCode(code), created_at: new Date().toISOString(), used_at: null });
      if (saveError) throw new Error('Save failed');
      return reply(200, { code: code.match(/.{8}/g)!.join('-') });
    }
    if (typeof body.code !== 'string') return reply(400, { error: 'Recovery code is invalid or already used.' });
    let hash: string;
    try { hash = await hashRecoveryCode(body.code); } catch { return reply(400, { error: 'Recovery code is invalid or already used.' }); }
    // Exchange the secret for a Supabase recovery OTP. Password changes use the
    // normal authenticated Auth API, avoiding a custom password-reset implementation.
    const { data: codeRow, error: readError } = await admin.from('member_recovery_codes').select('user_id').eq('code_hash', hash).is('used_at', null).maybeSingle();
    if (readError || !codeRow) return reply(400, { error: 'Recovery code is invalid or already used.' });
    const { data: account, error: accountError } = await admin.auth.admin.getUserById(codeRow.user_id);
    if (accountError || !account.user?.email?.endsWith('@members.vulnspace.invalid')) throw new Error('Account unavailable');
    // Consume before generating a link: only one concurrent request can mint a token.
    const { data: consumed, error: consumeError } = await admin.rpc('consume_member_recovery', { p_hash: hash });
    if (consumeError || consumed !== codeRow.user_id) return reply(400, { error: 'Recovery code is invalid or already used.' });
    const { data: link, error: linkError } = await admin.auth.admin.generateLink({ type: 'recovery', email: account.user.email });
    if (linkError || !link.properties?.email_otp) {
      // Generation failed before any token was returned; permit retry of this code.
      await admin.from('member_recovery_codes').update({ used_at: null }).eq('user_id', consumed).eq('code_hash', hash);
      throw new Error('Recovery unavailable');
    }
    return reply(200, { otp: link.properties.email_otp, username: account.user.email.split('@')[0] });
  } catch {
    console.error('member_recovery_failed');
    return reply(503, { error: 'Recovery is temporarily unavailable. Try again later.' });
  }
});
