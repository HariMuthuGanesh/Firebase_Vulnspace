// @ts-nocheck
// check-head-application-status Edge Function
//
// Endpoint for checking application status using a raw tracking token.
// Hashes the token with SHA-256 and retrieves minimal status response.
// Never reveals applicant email, phone, credentials, or token hash.
//
import { serve } from "https://deno.land/std@0.168.0/http/server.ts"
import { createClient } from "npm:@supabase/supabase-js@2"

console.log("check-head-application-status Edge Function running")

async function sha256Hex(str: string): Promise<string> {
  const encoder = new TextEncoder()
  const data = encoder.encode(str)
  const hashBuffer = await crypto.subtle.digest("SHA-256", data)
  const hashArray = Array.from(new Uint8Array(hashBuffer))
  return hashArray.map(b => b.toString(16).padStart(2, "0")).join("")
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

  if (req.method !== "POST") {
    return new Response(JSON.stringify({ error: "Method not allowed" }), { headers, status: 405 })
  }

  try {
    const supabaseUrl = Deno.env.get("SUPABASE_URL")
    const supabaseServiceKey = Deno.env.get("SUPABASE_SERVICE_ROLE_KEY")

    if (!supabaseUrl || !supabaseServiceKey) {
      throw new Error("Missing SUPABASE_URL or SUPABASE_SERVICE_ROLE_KEY environment variables.")
    }

    const supabase = createClient(supabaseUrl, supabaseServiceKey)

    const body = await req.json().catch(() => ({}))
    const rawTrackingToken = (body.trackingToken || body.tracking_token || "").trim()

    if (!rawTrackingToken || rawTrackingToken.length < 16) {
      return new Response(JSON.stringify({ error: "Invalid or missing tracking token" }), { headers, status: 400 })
    }

    const tokenHash = await sha256Hex(rawTrackingToken)

    // Lookup active token
    const { data: tokenRecord, error: tokenError } = await supabase
      .from("head_application_status_tokens")
      .select("id, application_id, expires_at, revoked_at, claimed_at, head_applications(id, status, proposed_community_name, rejection_reason)")
      .eq("token_hash", tokenHash)
      .maybeSingle()

    if (tokenError || !tokenRecord) {
      // Generic safe error for unknown tokens to prevent enumeration
      return new Response(JSON.stringify({ error: "Invalid or expired tracking token" }), { headers, status: 404 })
    }

    const now = new Date()
    const expiresAt = new Date(tokenRecord.expires_at)

    if (tokenRecord.revoked_at || now > expiresAt) {
      return new Response(JSON.stringify({
        status: "EXPIRED",
        error: "Tracking token has expired or been revoked"
      }), { headers, status: 404 })
    }

    const application = tokenRecord.head_applications
    if (!application) {
      return new Response(JSON.stringify({ error: "Application not found" }), { headers, status: 404 })
    }

    const appStatus = application.status

    if (tokenRecord.claimed_at) {
      return new Response(JSON.stringify({
        status: "CLAIMED",
        communityName: application.proposed_community_name,
        nextAction: "SIGN_IN"
      }), { headers, status: 200 })
    }

    if (appStatus === "APPROVED") {
      return new Response(JSON.stringify({
        status: "APPROVED",
        applicationId: application.id,
        communityName: application.proposed_community_name,
        nextAction: "CLAIM_WITH_GOOGLE"
      }), { headers, status: 200 })
    }

    if (appStatus === "REJECTED") {
      return new Response(JSON.stringify({
        status: "REJECTED",
        reason: application.rejection_reason || "Does not meet community guidelines"
      }), { headers, status: 200 })
    }

    // Default: PENDING
    return new Response(JSON.stringify({
      status: "PENDING",
      applicationId: application.id,
      communityName: application.proposed_community_name
    }), { headers, status: 200 })

  } catch (err: any) {
    console.error("check-head-application-status exception:", err)
    return new Response(JSON.stringify({ error: "An unexpected error occurred" }), { headers, status: 500 })
  }
})
