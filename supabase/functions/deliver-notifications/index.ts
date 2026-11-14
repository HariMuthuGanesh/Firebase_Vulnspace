import { createClient } from 'npm:@supabase/supabase-js@2';
import { JWT } from 'npm:google-auth-library@9.15.1';

// Invoke every minute from a trusted scheduler with a dedicated secret.
Deno.serve(async (req: Request) => {
  const secret = Deno.env.get('NOTIFICATION_WORKER_SECRET');
  if (req.method !== 'POST' || !secret || req.headers.get('x-worker-secret') !== secret) return new Response(null, { status: 401 });
  const db = createClient(Deno.env.get('SUPABASE_URL')!, Deno.env.get('SUPABASE_SERVICE_ROLE_KEY')!);
  try {
    const generated = await db.rpc('generate_deadline_alerts');
    if (generated.error) throw generated.error;
    const credentials = Deno.env.get('FCM_SERVICE_ACCOUNT_JSON');
    if (!credentials) return Response.json({ error: 'Push delivery is not configured. In-app alerts generated.' }, { status: 503 });
    const account = JSON.parse(credentials);
    const jwt = new JWT({ email: account.client_email, key: account.private_key, scopes: ['https://www.googleapis.com/auth/firebase.messaging'] });
    const { access_token } = await jwt.authorize();
    const claimed = await db.rpc('claim_push_deliveries');
    if (claimed.error) throw claimed.error;
    let sent = 0;
    for (const job of claimed.data ?? []) {
      try {
        const response = await fetch(`https://fcm.googleapis.com/v1/projects/${account.project_id}/messages:send`, {
          method: 'POST', signal: AbortSignal.timeout(10000),
          headers: { Authorization: `Bearer ${access_token}`, 'Content-Type': 'application/json' },
          body: JSON.stringify({ message: {
            token: job.token,
            notification: {
              title: job.title,
              body: job.body,
            },
            data: {
              notification_id: job.notification_id,
              recipient_user_id: job.user_id,
              content_id: job.content_id ?? '',
              title: job.title,
              body: job.body,
            },
            android: {
              priority: 'HIGH',
              ttl: '3600s',
              collapse_key: job.notification_id,
              notification: {
                channel_id: 'community_alerts',
                priority: 'HIGH',
                default_sound: true,
              },
            },
          } }),
        });
        if (response.ok) {
          const result = await db.from('push_deliveries').update({ sent_at: new Date().toISOString(), lease_until: null }).eq('id', job.delivery_id);
          if (result.error) throw result.error;
          sent++;
        } else {
          const result = await response.json().catch(() => ({}));
          const unregistered = result?.error?.details?.some((x: { errorCode?: string }) => x.errorCode === 'UNREGISTERED');
          if (unregistered) await db.from('device_tokens').delete().eq('fcm_token', job.token).eq('user_id', job.user_id);
          else throw new Error('Delivery failed');
        }
      } catch {
        await db.from('push_deliveries').update({
          lease_until: null,
          available_at: new Date(Date.now() + Math.min(3600, 30 * 2 ** job.attempts) * 1000).toISOString(),
          failed_at: job.attempts >= 8 ? new Date().toISOString() : null,
        }).eq('id', job.delivery_id);
      }
    }
    return Response.json({ processed: claimed.data?.length ?? 0, sent });
  } catch {
    return Response.json({ error: 'Notification worker failed; queued deliveries will retry.' }, { status: 500 });
  }
});
