import { serve } from "https://deno.land/std@0.168.0/http/server.ts"
import { createClient } from "npm:@supabase/supabase-js@2"
import { reviewFailure } from "../_shared/review-errors.ts"
import { requestApprovalEmail } from "../_shared/approval-email.ts"

console.log("manage-head-application Edge Function running")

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

    const authHeader = req.headers.get("Authorization")
    if (!authHeader) {
      return new Response(JSON.stringify({ error: "Missing Authorization header" }), { headers, status: 401 })
    }

    const token = authHeader.replace("Bearer ", "").trim()
    const { data: { user }, error: userError } = await supabase.auth.getUser(token)
    if (userError || !user) {
      return new Response(JSON.stringify({ error: "Invalid or expired session. Please sign in again." }), { headers, status: 401 })
    }

    // Platform admin verification server-side against platform_admins table
    const { data: adminRecord, error: adminError } = await supabase
      .from("platform_admins")
      .select("id")
      .eq("user_id", user.id)
      .maybeSingle()

    if (adminError || !adminRecord) {
      return new Response(JSON.stringify({ error: "Forbidden: Only Platform Admins can perform this action" }), { headers, status: 403 })
    }

    const body = await req.json().catch(() => ({}))
    const applicationId = body.applicationId || body.application_id
    const rawAction = (body.action || "").toUpperCase()
    const rejectionReason = (body.reason || body.rejection_reason || "Does not meet community guidelines").trim()

    if (!applicationId || !["APPROVE", "REJECT"].includes(rawAction)) {
      return new Response(JSON.stringify({ error: "Invalid payload: applicationId and action ('APPROVE' or 'REJECT') required" }), { headers, status: 400 })
    }

    const { data: result, error: reviewError } = await supabase.rpc("review_head_application_v2", {
      p_application_id: applicationId,
      p_actor_id: user.id,
      p_action: rawAction,
      p_reason: rejectionReason,
      p_replace_existing: body.replaceExisting === true,
    })
    if (reviewError || !result) {
      console.error("Atomic application review failed", reviewError?.code)
      const failure = reviewFailure(reviewError?.code, reviewError?.message)
      return new Response(JSON.stringify(failure.body), { headers, status: failure.status })
    }
    if (result.code === "EXISTING_APPROVAL") {
      return new Response(JSON.stringify(result), { headers, status: 409 })
    }
    if (result.status === "REJECTED") {
      return new Response(JSON.stringify({ ...result, message: "Application rejected." }), { headers, status: 200 })
    }

    // Auth owns expiry, single-use verification and throttling. Custom SMTP in
    // Supabase Auth delivers through Gmail; no Gmail credential enters the APK.
    const emailStatus = await requestApprovalEmail(() => supabase.auth.signInWithOtp({
      email: result.email,
      options: { shouldCreateUser: true },
    }))
    const { email: _recipient, ...publicResult } = result
    return new Response(JSON.stringify({
      ...publicResult,
      emailStatus,
      message: emailStatus === "SENT"
        ? "Application approved. Sign-in code submitted to the email provider."
        : "Application approved, but the email could not be sent. The applicant can request a new code from Community Head Login.",
    }), { headers, status: 200 })

  } catch (error: any) {
    console.error("manage-head-application caught error:", error)
    return new Response(JSON.stringify({ error: "Unable to review application. Please try again." }), { headers, status: 400 })
  }
})
