// @ts-nocheck
// submit-head-application Edge Function
//
// Public endpoint for submitting Community Head applications.
// Validates fields, creates PENDING head_applications record,
// generates a 256-bit cryptographically secure tracking token,
// stores SHA-256 hash in head_application_status_tokens with 30-day expiration,
// and returns raw token ONCE in the response.
//
import { serve } from "https://deno.land/std@0.168.0/http/server.ts"
import { createClient } from "npm:@supabase/supabase-js@2"

console.log("submit-head-application Edge Function running")

async function sha256Hex(str: string): Promise<string> {
  const encoder = new TextEncoder()
  const data = encoder.encode(str)
  const hashBuffer = await crypto.subtle.digest("SHA-256", data)
  const hashArray = Array.from(new Uint8Array(hashBuffer))
  return hashArray.map(b => b.toString(16).padStart(2, "0")).join("")
}

function generateSecureToken(): string {
  const bytes = new Uint8Array(32) // 256 bits of entropy
  crypto.getRandomValues(bytes)
  return Array.from(bytes).map(b => b.toString(16).padStart(2, "0")).join("")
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
    const fullName = (body.fullName || body.full_name || "").trim()
    const email = (body.email || "").trim().toLowerCase()
    const phone = (body.phone || "").trim() || null
    const organization = (body.organization || "").trim()
    const proposedCommunityName = (body.proposedCommunityName || body.proposed_community_name || body.communityName || "").trim()
    const proposedDescription = (body.proposedDescription || body.proposed_description || body.communityDescription || "").trim()
    const reason = (body.reason || "").trim()

    // Validation
    if (!fullName || !email || !organization || !proposedCommunityName || !reason) {
      return new Response(JSON.stringify({
        error: "Missing required fields: fullName, email, organization, proposedCommunityName, reason are required."
      }), { headers, status: 400 })
    }

    const emailRegex = /^[^\s@]+@[^\s@]+\.[^\s@]+$/
    if (!emailRegex.test(email)) {
      return new Response(JSON.stringify({ error: "Invalid email format." }), { headers, status: 400 })
    }

    // Optional user ID if authenticated
    let applicantUserId: string | null = null
    const authHeader = req.headers.get("Authorization")
    if (authHeader && authHeader.startsWith("Bearer ")) {
      const token = authHeader.replace("Bearer ", "").trim()
      const { data: { user } } = await supabase.auth.getUser(token)
      if (user) {
        applicantUserId = user.id
      }
    }

    // 1. Insert application
    const { data: appData, error: appError } = await supabase
      .from("head_applications")
      .insert({
        applicant_user_id: applicantUserId,
        full_name: fullName,
        email: email,
        phone: phone,
        organization: organization,
        proposed_community_name: proposedCommunityName,
        proposed_description: proposedDescription || "Cybersecurity Community",
        reason: reason,
        status: "PENDING",
      })
      .select("id, status, created_at")
      .single()

    if (appError || !appData) {
      console.error("Error creating head application:", appError)
      return new Response(JSON.stringify({ error: `Failed to submit application: ${appError?.message || "Unknown error"}` }), { headers, status: 500 })
    }

    const applicationId = appData.id

    // 2. Generate cryptographically secure raw tracking token (256 bits)
    const rawTrackingToken = generateSecureToken()
    const tokenHash = await sha256Hex(rawTrackingToken)

    // Token expires in 30 days
    const expiresAt = new Date(Date.now() + 30 * 24 * 60 * 60 * 1000).toISOString()

    // 3. Store hash in head_application_status_tokens
    const { error: tokenError } = await supabase
      .from("head_application_status_tokens")
      .insert({
        application_id: applicationId,
        token_hash: tokenHash,
        expires_at: expiresAt,
      })

    if (tokenError) {
      console.error("Error storing status token hash:", tokenError)
      return new Response(JSON.stringify({ error: "Failed to generate tracking token." }), { headers, status: 500 })
    }

    // 4. Audit log (without raw token)
    try {
      await supabase.from("audit_logs").insert({
        actor_id: applicantUserId,
        action: "HEAD_APPLICATION_SUBMITTED",
        target_type: "HEAD_APPLICATION",
        target_id: applicationId,
        metadata: {
          community_name: proposedCommunityName,
          applicant_email: email,
        },
      })
    } catch (auditErr) {
      console.warn("Audit log warning:", auditErr)
    }

    console.log(`Head application ${applicationId} submitted successfully with tracking token hash.`)

    // Return the raw token ONCE
    return new Response(JSON.stringify({
      applicationId: applicationId,
      status: "PENDING",
      trackingToken: rawTrackingToken,
      expiresAt: expiresAt,
      communityName: proposedCommunityName,
    }), { headers, status: 201 })

  } catch (err: any) {
    console.error("submit-head-application exception:", err)
    return new Response(JSON.stringify({ error: err.message || "Internal server error" }), { headers, status: 500 })
  }
})
