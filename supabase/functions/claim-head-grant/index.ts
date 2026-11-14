// claim-head-grant Edge Function
//
// Authenticated endpoint for claiming an approved Community Head grant.
// Derives authenticated user ID and verified email from JWT.
// Atomically claims matching pending_head_grant, creates COMMUNITY_HEAD membership,
// sets tracking token claimed status, inserts deduplicated in-app notification,
// and records audit log.
//
import { serve } from "https://deno.land/std@0.168.0/http/server.ts"
import { createClient } from "npm:@supabase/supabase-js@2"

console.log("claim-head-grant Edge Function running")

function makeProfileUsername(fullName: string): string {
  const base = (fullName || "head").toLowerCase().replace(/[^a-z0-9]+/g, "-")
    .replace(/^-+|-+$/g, "").slice(0, 18) || "head"
  const bytes = new Uint8Array(4)
  crypto.getRandomValues(bytes)
  const suffix = Array.from(bytes).map((b) => b.toString(16).padStart(2, "0")).join("")
  return `${base}-${suffix}`
}

serve(async (req: Request) => {
  const headers = {
    "Content-Type": "application/json",
    "Access-Control-Allow-Origin": "*",
    "Access-Control-Allow-Headers": "authorization, x-client-info, apikey, content-type",
    "Access-Control-Allow-Methods": "POST, OPTIONS",
  }

  if (req.method === "OPTIONS") {
    return new Response("ok", { headers })
  }

  if (req.method !== "POST") return new Response(JSON.stringify({ error: "Method not allowed" }), { headers, status: 405 })

  try {
    const supabaseUrl = Deno.env.get("SUPABASE_URL")
    const supabaseServiceKey = Deno.env.get("SUPABASE_SERVICE_ROLE_KEY")

    if (!supabaseUrl || !supabaseServiceKey) {
      throw new Error("Missing SUPABASE_URL or SUPABASE_SERVICE_ROLE_KEY environment variables.")
    }

    const supabase = createClient(supabaseUrl, supabaseServiceKey)

    const authHeader = req.headers.get("Authorization")
    if (!authHeader) {
      return new Response(JSON.stringify({ error: "Missing Authorization header" }), { headers, status: 401 })
    }

    const token = authHeader.replace("Bearer ", "").trim()
    const { data: { user }, error: userError } = await supabase.auth.getUser(token)
    if (userError || !user) {
      return new Response(JSON.stringify({ error: "Invalid or expired session. Please sign in again." }), { headers, status: 401 })
    }

    const userEmail = user.email?.toLowerCase().trim()
    if (!userEmail || !user.email_confirmed_at || user.is_anonymous) {
      return new Response(JSON.stringify({ error: "Authenticated user has no verified email address." }), { headers, status: 400 })
    }

    console.log(`Checking and claiming pending_head_grants for user ${user.id} (${userEmail})`)

    const displayName = user.user_metadata?.full_name || user.user_metadata?.name || "Community Head"
    const profileUsername = makeProfileUsername(displayName)

    // Call atomic RPC
    const { data: rpcResult, error: rpcError } = await supabase.rpc("claim_head_grant_atomic", {
      p_claimant_id: user.id,
      p_claimant_email: userEmail,
      p_display_name: displayName,
      p_username: profileUsername,
    })

    if (rpcError) {
      console.error("claim_head_grant_atomic RPC error:", rpcError)
      // Fail closed: membership, claim and notification must commit together.
      return new Response(JSON.stringify({ error: "Could not claim community. Please retry or ask the admin to check the database migration." }), { headers, status: 503 })
    }

    if (rpcResult?.error) {
      return new Response(JSON.stringify({
        claimed: false,
        already_head: false,
        message: rpcResult.error
      }), { headers, status: 200 })
    }

    return new Response(JSON.stringify(rpcResult), { headers, status: 200 })

  } catch (err: any) {
    console.error("Unexpected error in claim-head-grant:", err)
    return new Response(JSON.stringify({ error: "Unable to claim community. Please try again." }), { headers, status: 500 })
  }
})
