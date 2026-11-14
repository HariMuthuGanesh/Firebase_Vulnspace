import { createClient } from 'npm:@supabase/supabase-js@2.118.0';
import { fetchPage, pageUrl, PageError } from '../_shared/safe-page.ts';
import { extractMetadata } from '../_shared/page-metadata.ts';

const categories = new Set(['CTF','HACKATHON','INTERNSHIP','CONFERENCE','WORKSHOP','STUDY_MATERIAL','TOOL','WRITEUP','COURSE','DOCUMENTATION','OTHER_RESOURCE']);
const headers = { 'Content-Type': 'application/json', 'Access-Control-Allow-Origin': '*',
  'Access-Control-Allow-Headers': 'authorization, x-client-info, apikey, content-type', 'Access-Control-Allow-Methods': 'POST, OPTIONS' };
const reply = (status: number, body: unknown) => new Response(JSON.stringify(body), { status, headers });

Deno.serve(async (req: Request) => {
  if (req.method === 'OPTIONS') return new Response('ok', { headers });
  if (req.method !== 'POST') return reply(405, { error: 'Method not allowed.' });
  const admin = createClient(Deno.env.get('SUPABASE_URL')!, Deno.env.get('SUPABASE_SERVICE_ROLE_KEY')!);
  let jobId: string | undefined;
  try {
    const token = req.headers.get('Authorization')?.replace(/^Bearer\s+/i, '');
    if (!token) return reply(401, { error: 'Sign in again.' });
    const { data: { user }, error: authError } = await admin.auth.getUser(token);
    if (authError || !user) return reply(401, { error: 'Sign in again.' });
    const body = await req.json();
    if (typeof body.url !== 'string' || typeof body.community_id !== 'string' || !/^[0-9a-f-]{36}$/i.test(body.community_id)) {
      return reply(400, { error: 'Enter a valid link and community.' });
    }
    let url: URL;
    try { url = pageUrl(body.url.trim()); }
    catch { return reply(400, { error: 'Use a public HTTP or HTTPS page without credentials or a custom port.', status: 'BLOCKED' }); }
    const category = categories.has(body.category) ? body.category : 'OTHER_RESOURCE';
    const { data: claim, error: claimError } = await admin.rpc('begin_link_submission', {
      p_user: user.id, p_community: body.community_id, p_url: url.href, p_domain: url.hostname, p_category: category,
    });
    if (claimError || !claim) throw new Error('Claim failed');
    if (claim.status === 'FORBIDDEN') return reply(403, { error: 'Active community membership is required.' });
    if (claim.status === 'DUPLICATE') return reply(409, { error: 'This link was already submitted to your community.' });
    if (claim.status === 'RATE_LIMITED') return reply(429, { error: 'Submission limit reached. Please try again later.' });
    if (claim.status === 'READY') return reply(200, claim);
    if (claim.status === 'PROCESSING') return reply(202, claim);
    if (claim.status !== 'CLAIMED') throw new Error('Unexpected claim result');
    jobId = claim.job_id;
    let page;
    try { page = await fetchPage(url.href); }
    catch (error) {
      const blocked = error instanceof PageError && error.blocked;
      const result = blocked ? 'BLOCKED' : 'FAILED';
      const { data: finished, error: finishError } = await admin.rpc('finish_link_submission', { p_job: jobId, p_result: result, p_metadata: {} });
      if (finishError || !finished) throw new Error('Completion failed');
      jobId = undefined;
      return reply(blocked ? 200 : 502, { status: result, content_id: claim.content_id,
        error: blocked ? 'This destination cannot be shared.' : 'Could not read this public HTML page. You can retry or add details manually.' });
    }
    const metadata = { ...extractMetadata(page.html, new URL(page.finalUrl).hostname), category,
      source_url: url.href, final_url: page.finalUrl, safety_status: page.insecure ? 'NEEDS_REVIEW' : 'LOW_RISK' };
    const { data: finished, error: finishError } = await admin.rpc('finish_link_submission', {
      p_job: jobId, p_result: 'READY', p_metadata: metadata,
    });
    if (finishError || !finished) throw new Error('Completion failed');
    jobId = undefined;
    return reply(200, { status: 'READY', content_id: claim.content_id, metadata });
  } catch {
    if (jobId) {
      try { await admin.rpc('finish_link_submission', { p_job: jobId, p_result: 'FAILED', p_metadata: {} }); } catch { /* Lease permits retry after a backend outage. */ }
    }
    // Never return database details, target URLs or credential-bearing request data.
    console.error('link_submission_failed');
    return reply(503, { status: 'FAILED', error: 'Could not process the link. Please try again.' });
  }
});
