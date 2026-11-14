import { createClient } from "npm:@supabase/supabase-js@2";
Deno.serve(async (req: Request) => {
  const headers = { "Content-Type": "application/json" };
  if (req.method !== "POST") return new Response(null, { status: 405 });
  const authorization = req.headers.get("Authorization");
  if (!authorization) return new Response(JSON.stringify({ error: "Sign in again." }), { status: 401, headers });
  const client = createClient(Deno.env.get("SUPABASE_URL")!, Deno.env.get("SUPABASE_ANON_KEY")!, { global: { headers: { Authorization: authorization } } });
  try {
    const { code, username } = await req.json();
    const { data, error } = await client.rpc("join_community_atomic", { p_code: code, p_username: username });
    if (error) return new Response(JSON.stringify({ error: "Could not join. Check the invite and username or contact your community head." }), { status: 400, headers });
    return new Response(JSON.stringify({ community_id: data }), { headers });
  } catch { return new Response(JSON.stringify({ error: "Invalid request." }), { status: 400, headers }); }
});
