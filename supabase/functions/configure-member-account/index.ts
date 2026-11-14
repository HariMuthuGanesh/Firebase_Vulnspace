import { createClient } from 'npm:@supabase/supabase-js@2';

// Username aliases are internal Auth identifiers, never recovery email addresses.
// Password hashing, credential uniqueness and login rate limits remain in Supabase Auth.
Deno.serve(async (req: Request) => {
  const headers = { 'Content-Type': 'application/json' };
  const reply = (status: number, error: string) => new Response(JSON.stringify({ error }), { status, headers });
  if (req.method !== 'POST') return reply(405, 'Method not allowed.');
  const admin = createClient(Deno.env.get('SUPABASE_URL')!, Deno.env.get('SUPABASE_SERVICE_ROLE_KEY')!);
  const token = req.headers.get('Authorization')?.replace(/^Bearer\s+/i, '');
  if (!token) return reply(401, 'Sign in again.');
  const { data: { user }, error } = await admin.auth.getUser(token);
  if (error || !user) return reply(401, 'Sign in again.');
  try {
    const { username, password } = await req.json();
    if (typeof username !== 'string' || !/^[a-z0-9_-]{3,24}$/.test(username)) return reply(400, 'Use 3–24 letters, numbers, underscores or hyphens.');
    if (typeof password !== 'string' || password.length < 12 || password.length > 128) return reply(400, 'Use a password with 12–128 characters.');
    // An established account must authenticate normally; this endpoint cannot reset it.
    if (!user.is_anonymous) return reply(409, 'This account already has login credentials. Please log in.');
    const { data: membership, error: membershipError } = await admin.from('community_members').select('id').eq('user_id', user.id).eq('role', 'MEMBER').eq('status', 'ACTIVE').limit(1);
    if (membershipError || !membership?.length) return reply(403, 'Join a community before securing your account.');
    const { error: updateError } = await admin.auth.admin.updateUserById(user.id, {
      email: `${username}@members.vulnspace.invalid`, email_confirm: true, password,
    });
    if (updateError) return reply(409, 'That login username is unavailable. Choose another username.');
    return new Response(JSON.stringify({ success: true }), { headers });
  } catch {
    return reply(400, 'Could not create login credentials. Please try again.');
  }
});
