import { strict as assert } from 'node:assert';
import { sendRecoveryMail, smtpConfiguration } from './recovery-mail.ts';
Deno.test('recovery SMTP requires TLS and checks acceptance without sending mail', async () => {
  assert.throws(() => smtpConfiguration(() => undefined));
  const values: Record<string,string> = { SMTP_HOST:'smtp.example.com', SMTP_PORT:'587', SMTP_SECURE:'false',
    SMTP_USER:'test', SMTP_PASSWORD:'test', SMTP_FROM_EMAIL:'no-reply@example.com' };
  const config = smtpConfiguration(key => values[key]);
  assert.equal(config.options.requireTLS,true);
  assert.equal(config.options.tls.rejectUnauthorized,true);
  let closed = false;
  let calls = 0;
  const transport = {
    sendMail: async (body: { to: string[]; text: string }) => {
      calls++; assert.equal(body.to[0],'owned@example.com'); assert.ok(body.text.includes('123456'));
      return { accepted:['owned@example.com'], rejected:[] };
    }, close: () => { closed = true; },
  };
  await sendRecoveryMail('owned@example.com','123456',true,config,transport);
  assert.equal(calls,1); assert.equal(closed,true);
  await assert.rejects(sendRecoveryMail('owned@example.com','123456',false,config,
    { sendMail: async () => ({accepted:[],rejected:['owned@example.com']}), close: () => {} }),/rejected/);
});
