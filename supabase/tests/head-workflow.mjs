process.on('uncaughtException', e => { console.error(e.message, e.where || ''); process.exit(1); });
import { PGlite } from '@electric-sql/pglite';
import { readFileSync, readdirSync } from 'node:fs';
const db = new PGlite();
await db.exec(`create role anon; create role authenticated; create role service_role bypassrls;
create schema auth;
create table auth.users(id uuid primary key, email text, email_confirmed_at timestamptz, is_anonymous boolean default false, raw_user_meta_data jsonb default '{}');
create function auth.uid() returns uuid language sql stable as $$ select nullif(current_setting('request.jwt.claim.sub',true),'')::uuid $$;
create publication supabase_realtime;`);
for (const name of readdirSync('supabase/migrations').filter(n => n.endsWith('.sql')).sort()) {
  let sql = readFileSync(`supabase/migrations/${name}`, 'utf8').replace(/create extension if not exists pgcrypto;/gi, '');
  try { await db.exec(sql); } catch (e) { console.error('Migration failed:', name, e.message); process.exit(1); }
}
console.log('All migrations applied in isolated PostgreSQL (PGlite)');
const { default: assert } = await import('node:assert/strict');
const uid = n => `00000000-0000-4000-8000-${String(n).padStart(12, '0')}`;
const admin = uid(1), head = uid(2), anon = uid(3), other = uid(4), unverified = uid(5);
for (const [id, email, verified, anonymous] of [[admin, 'admin@test.invalid', true, false], [head, 'head@test.invalid', true, false], [anon, null, false, true], [other, 'other@test.invalid', true, false], [unverified, 'unverified@test.invalid', false, false]]) {
  await db.query('insert into auth.users(id,email,email_confirmed_at,is_anonymous) values($1,$2,case when $3 then now() else null end,$4)', [id, email, verified, anonymous]);
}
await db.query('insert into public.platform_admins(user_id) values($1)', [admin]);
async function application(n, email = 'head@test.invalid', name = 'Same community name') {
  await db.query(`insert into public.head_applications(id,applicant_user_id,full_name,email,organization,proposed_community_name,proposed_description,reason)
    values($1,$2,'Applicant',$3,'College',$4,'Description','Reason')`, [uid(n), anon, email, name]); return uid(n);
}
async function review(id, actor = admin, action = 'APPROVE') {
  return (await db.query('select public.review_head_application_atomic($1,$2,$3,$4) as result', [id, actor, action, 'Test reason'])).rows[0].result;
}
async function claim(id, email) {
  return (await db.query('select public.claim_head_grant_atomic($1,$2,$3,$4) as result', [id, email, 'Head', `head-${id}`])).rows[0].result;
}
const a = await application(10);
await assert.rejects(review(a, other), /admin access/);
const approved = await review(a);
assert.equal(approved.status, 'APPROVED');
assert.equal((await review(a)).communityId, approved.communityId);
assert.equal((await db.query('select count(*)::int n from public.pending_head_grants where application_id=$1', [a])).rows[0].n, 1);
await assert.rejects(review(a, admin, 'REJECT'), /already been reviewed/);
const duplicate = await application(11);
await assert.rejects(review(duplicate), /another unclaimed/);
assert.equal((await db.query('select status from public.head_applications where id=$1', [duplicate])).rows[0].status, 'PENDING');
assert.equal((await db.query('select count(*)::int n from public.communities')).rows[0].n, 1);
await assert.rejects(claim(other, 'head@test.invalid'), /verified email/);
await assert.rejects(claim(unverified, 'unverified@test.invalid'), /verified email/);
await assert.rejects(claim(anon, 'head@test.invalid'), /verified email/);
assert.equal((await claim(other, 'other@test.invalid')).claimed, false);
const claimed = await claim(head, 'HEAD@test.invalid');
assert.equal(claimed.claimed, true); assert.equal(claimed.password_configured, false);
const alerts = (await db.query("select * from public.notifications where application_id=$1 and type='HEAD_APPLICATION_APPROVED'", [a])).rows;
assert.equal(alerts.length, 1); assert.equal(alerts[0].recipient_user_id, head);
await db.query('update public.profiles set password_configured=true where id=$1', [head]);
const again = await claim(head, 'head@test.invalid');
assert.equal(again.already_head, true); assert.equal(again.password_configured, true);
await review(a);
assert.equal((await db.query('select claimed_by from public.pending_head_grants where application_id=$1', [a])).rows[0].claimed_by, head);
const b = await application(12, 'other@test.invalid'); const second = await review(b);
assert.notEqual(second.communityId, approved.communityId);
await db.query("insert into public.community_members(community_id,user_id,username,role,status) values($1,$2,'existing','MEMBER','ACTIVE')", [second.communityId, other]);
assert.equal((await claim(other, 'other@test.invalid')).claimed, true);
const c = await application(13, 'unverified@test.invalid'); const suspended = await review(c);
await db.query('update auth.users set email_confirmed_at=now() where id=$1', [unverified]);
await db.query("update public.communities set status='SUSPENDED' where id=$1", [suspended.communityId]);
await assert.rejects(claim(unverified, 'unverified@test.invalid'), /unavailable/);
assert.equal((await db.query('select claimed_at from public.pending_head_grants where application_id=$1', [c])).rows[0].claimed_at, null);
assert.equal((await db.query("select has_function_privilege('authenticated','public.claim_head_grant_atomic(uuid,text,text,text)','EXECUTE') allowed")).rows[0].allowed, false);
assert.equal((await db.query("select has_function_privilege('authenticated','public.review_head_application_atomic(uuid,uuid,text,text)','EXECUTE') allowed")).rows[0].allowed, false);
// RLS: a member cannot read the head's private decision notification.
await db.query("insert into public.community_members(community_id,user_id,username,role,status) values($1,$2,'visitor','MEMBER','ACTIVE')", [approved.communityId, other]);
await db.exec('grant usage on schema auth to authenticated; set role authenticated;');
await db.query("select set_config('request.jwt.claim.sub',$1,false)", [other]);
assert.equal((await db.query("select count(*)::int n from public.notifications where application_id=$1 and type='HEAD_APPLICATION_APPROVED'", [a])).rows[0].n, 0);
await db.query("select set_config('request.jwt.claim.sub',$1,false)", [head]);
assert.equal((await db.query("select count(*)::int n from public.notifications where application_id=$1 and type='HEAD_APPLICATION_APPROVED'", [a])).rows[0].n, 1);
await db.exec('reset role;');
const rejectedApp = await application(20, 'rejected@test.invalid');
assert.equal((await review(rejectedApp, admin, 'REJECT')).status, 'REJECTED');
assert.equal((await review(rejectedApp, admin, 'REJECT')).status, 'REJECTED');
await assert.rejects(review(rejectedApp), /already been reviewed/);
// Simulate the old approval-without-grant bug, then reapply the repair migration.
const legacy = await application(21, 'legacy@test.invalid');
const legacyCommunity = (await db.query("insert into public.communities(name,description,created_by,status) values('Legacy','Test',$1,'ACTIVE') returning id", [admin])).rows[0].id;
await db.query("update public.head_applications set status='APPROVED',community_id=$1 where id=$2", [legacyCommunity, legacy]);
const migration = readFileSync('supabase/migrations/202610170100_reliable_head_email_workflow.sql', 'utf8');
await db.exec(migration); await db.exec(migration);
assert.equal((await db.query('select count(*)::int n from public.pending_head_grants where application_id=$1', [legacy])).rows[0].n, 1);
assert.equal((await db.query('select claimed_by from public.pending_head_grants where application_id=$1', [a])).rows[0].claimed_by, head);
console.log('PASS: notification RLS, rejection, legacy repair and migration idempotency');
console.log('PASS: authorization, approval idempotency, conflicting reviews, atomic rollback, email verification, claim, notification retargeting, repeat login, member promotion, name isolation, suspended communities and RPC permissions');
// New review conflict path: no silent replacement; explicit resolution is atomic.
async function reviewV2(id, replace = false, actor = admin) {
  return (await db.query('select public.review_head_application_v2($1,$2,$3,$4,$5) as result', [id, actor, 'APPROVE', null, replace])).rows[0].result;
}
const oldRequest = await application(30, 'replace@test.invalid', 'Old empty community');
const oldApproved = await reviewV2(oldRequest);
const newRequest = await application(31, 'replace@test.invalid', 'New community');
const conflict = await reviewV2(newRequest);
assert.equal(conflict.code, 'EXISTING_APPROVAL'); assert.equal(conflict.canReplace, true);
assert.equal(conflict.existingCommunityName, 'Old empty community');
await assert.rejects(reviewV2(newRequest, true, other), /admin access/);
await db.query("insert into public.community_members(community_id,user_id,username,role,status) values($1,$2,'protect','MEMBER','ACTIVE')", [oldApproved.communityId, other]);
assert.equal((await reviewV2(newRequest, true)).canReplace, false);
assert.equal((await db.query('select status from public.head_applications where id=$1', [oldRequest])).rows[0].status, 'APPROVED');
await db.query('delete from public.community_members where community_id=$1', [oldApproved.communityId]);
const replacement = await reviewV2(newRequest, true);
assert.equal(replacement.status, 'APPROVED');
assert.equal((await db.query('select status from public.head_applications where id=$1', [oldRequest])).rows[0].status, 'REJECTED');
assert.equal((await db.query('select status from public.communities where id=$1', [oldApproved.communityId])).rows[0].status, 'SUSPENDED');
assert.equal((await db.query('select count(*)::int n from public.pending_head_grants where application_id=$1', [oldRequest])).rows[0].n, 0);
assert.equal((await reviewV2(newRequest, true)).communityId, replacement.communityId);
assert.equal((await db.query("select has_function_privilege('authenticated','public.review_head_application_v2(uuid,uuid,text,text,boolean)','EXECUTE') allowed")).rows[0].allowed, false);
console.log('PASS: typed approval conflict, explicit replacement, membership protection, admin authorization, history retention and repeat replacement');
await db.close();
