import { strict as assert } from 'node:assert';
import { fcmMessage } from './fcm-message.ts';

Deno.test('FCM uses data-only messages with recipient and stable notification identity', () => {
  const payload = fcmMessage({ token: 'device', notification_id: 'alert', user_id: 'recipient',
    content_id: null, title: 'Community', body: 'Event' });
  assert.equal(payload.message.data.recipient_user_id, 'recipient');
  assert.equal(payload.message.data.notification_id, 'alert');
  assert.equal(payload.message.data.content_id, '');
  assert.equal('notification' in payload.message, false);
  assert.equal('notification' in payload.message.android, false);
  assert.equal('collapse_key' in payload.message.android, false);
});

Deno.test('FCM bounds multibyte display text below the payload limit', () => {
  const payload = fcmMessage({ token: 't'.repeat(200), notification_id: 'a'.repeat(36), user_id: 'u'.repeat(36),
    content_id: 'c'.repeat(36), title: '😀'.repeat(1000), body: '😀'.repeat(1000) });
  assert.ok(new TextEncoder().encode(JSON.stringify(payload)).byteLength < 4096);
});
