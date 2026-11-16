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
  try { await db.exec(sql); } catch(e) { console.error('Migration failed:', name, e.message); process.exit(1); }
}
console.log('All migrations applied in isolated PostgreSQL (PGlite)');
const { default: assert } = await import('node:assert/strict');

const uid = n => `10000000-0000-4000-8000-${String(n).padStart(12,'0')}`;
const head=uid(1), member=uid(2), peer=uid(3), outsider=uid(4), community=uid(10), otherCommunity=uid(11);
for (const id of [head,member,peer,outsider]) await db.query('insert into auth.users(id) values($1)',[id]);
await db.query("insert into communities(id,name,created_by) values($1,'A',$3),($2,'B',$3)",[community,otherCommunity,head]);
await db.query("insert into community_members(community_id,user_id,username,role) values($1,$2,'head','COMMUNITY_HEAD'),($3,$4,'outside','MEMBER')",[community,head,otherCommunity,outsider]);
await db.query("insert into invite_links(community_id,token_hash,created_by,max_uses) values($1,'JOIN',$2,3)",[community,head]);
await db.exec('grant usage on schema auth to authenticated;');
async function asUser(id) { await db.exec('reset role; set role authenticated'); await db.query("select set_config('request.jwt.claim.sub',$1,false)",[id]); }
async function admin() { await db.exec('reset role'); }
async function join(user,name) { await asUser(user); return db.query("select join_community_atomic('JOIN',$1)",[name]); }
await join(member,'member'); await join(member,'member');
await admin(); assert.equal((await db.query("select uses from invite_links where token_hash='JOIN'")).rows[0].uses,1);
await asUser(member); await db.query('select leave_community($1)',[community]); await join(member,'member');
await admin(); assert.equal((await db.query("select uses from invite_links where token_hash='JOIN'")).rows[0].uses,2);
await join(peer,'peer');
await assert.rejects(join(outsider,'outside'),/reached its limit/);
await admin(); await db.query("update community_members set status='REMOVED',voluntarily_left=false where user_id=$1",[member]);
await assert.rejects(join(member,'member'),/restore your membership/);
await admin(); await db.query("update community_members set status='ACTIVE' where user_id=$1",[member]);
await asUser(head); await assert.rejects(db.query('select leave_community($1)',[community]),/Unable to leave/);

const fields={title:'Workshop',description:'Test',category:'WORKSHOP',source_url:'',tags:['web','web','security'],registration_deadline:new Date(Date.now()+12*3600000).toISOString()};
async function save(id,changes={},cid=community) { return (await db.query('select save_content($1,$2,$3) id',[cid,id,{...fields,...changes}])).rows[0].id; }
await asUser(member); const event=await save(null);
assert.equal((await db.query('select tags from content where id=$1',[event])).rows[0].tags.length,2);
await save(event,{location:'Kovilpatti',is_online:false});
let logistics=(await db.query('select location,is_online,safety_status from content where id=$1',[event])).rows[0];
assert.equal(logistics.location,'Kovilpatti'); assert.equal(logistics.is_online,false);
await save(event,{title:'Legacy edit',safety_status:'LOW_RISK'});
logistics=(await db.query('select location,is_online,safety_status from content where id=$1',[event])).rows[0];
assert.equal(logistics.location,'Kovilpatti'); assert.equal(logistics.is_online,false);
assert.equal(logistics.safety_status,'UNKNOWN');
await assert.rejects(save(event,{is_online:'yes'}),/Invalid event mode/);
await assert.rejects(save(event,{start_at:'2026-11-20T09:00:00'}),/timezone/);
await assert.rejects(save(event,{start_at:'2026-11-20T09:00:00Z',end_at:'2026-11-19T09:00:00Z'}),/End date/);
await save(event,{location:'',is_online:null});
logistics=(await db.query('select location,is_online from content where id=$1',[event])).rows[0];
assert.equal(logistics.location,null); assert.equal(logistics.is_online,null);
const undated=await save(null,{registration_deadline:'',start_at:'',end_at:''});
await assert.rejects(db.query('select set_event_reminder($1,true)',[undated]),/upcoming event/);
const startOnly=await save(null,{registration_deadline:'',start_at:new Date(Date.now()+3600000).toISOString()});
await db.query('select set_event_reminder($1,true)',[startOnly]);
await db.query('select set_event_reminder($1,false)',[startOnly]);


await assert.rejects(db.query("update content set safety_status='LOW_RISK' where id=$1",[event]),/permission denied/);
await asUser(peer); await assert.rejects(save(event,{title:'Hijacked'}),/not editable/);
await asUser(outsider); assert.equal((await db.query('select * from content where id=$1',[event])).rows.length,0);
await assert.rejects(save(null),/Active membership/);
await asUser(head); await save(event,{title:'Head correction'});
await asUser(outsider); await assert.rejects(db.query('select set_event_reminder($1,true)',[event]),/Reminders require/);
await asUser(member); await db.query('select set_event_reminder($1,true)',[event]);
await db.query('select register_device_token($1)',['test-token-that-is-long-enough']);
await admin(); await db.exec('select generate_deadline_alerts(); select generate_deadline_alerts();');
assert.equal((await db.query("select count(*)::int n from notifications where type='EVENT_DEADLINE'")).rows[0].n,1);
await asUser(peer); assert.equal((await db.query("select * from notifications where type='EVENT_DEADLINE'")).rows.length,0);
await asUser(member); const notice=(await db.query("select id from notifications where type='EVENT_DEADLINE'")).rows[0].id;
await assert.rejects(db.query("update notifications set body='tampered' where id=$1",[notice]),/permission denied/);
await db.query('update notifications set read_at=now() where id=$1',[notice]);
await admin(); assert.equal((await db.query('select * from claim_push_deliveries()')).rows.length,1);
assert.equal((await db.query('select * from claim_push_deliveries()')).rows.length,0);
await asUser(member); await db.query('select set_event_reminder($1,false)',[event]);
await admin(); await db.exec("update push_deliveries set lease_until=now()-interval '1 minute'");
assert.equal((await db.query('select * from claim_push_deliveries()')).rows.length,0);
assert.ok((await db.query('select failed_at from push_deliveries')).rows[0].failed_at);
await asUser(member); await db.query('select set_event_reminder($1,true)',[event]);
await save(event,{registration_deadline:new Date(Date.now()+1800000).toISOString()});
await admin(); await db.exec('select generate_deadline_alerts(); select generate_deadline_alerts();');
assert.equal((await db.query("select count(*)::int n from notifications where type='EVENT_DEADLINE'")).rows[0].n,2);
await asUser(member); await db.query('select remove_content($1)',[event]);
await admin(); assert.equal((await db.query('select * from claim_push_deliveries()')).rows.length,0);
await asUser(member); const resource=await save(null,{category:'DOCUMENTATION',title:'Guide'});
assert.equal((await db.query('select registration_deadline from content where id=$1',[resource])).rows[0].registration_deadline,null);
await assert.rejects(db.query('select set_event_reminder($1,true)',[resource]),/Reminders require/);
await assert.rejects(save(null,{category:''}),/invalid input/);
await assert.rejects(save(null,{source_url:'javascript:alert(1)'}),/valid HTTP/);
await asUser(peer); await assert.rejects(db.query('select remove_content($1)',[resource]),/not editable/);
await asUser(member); await db.query('select remove_content($1)',[resource]);
console.log('PASS: atomic invite limits, repeat join, voluntary leave/rejoin, removal protection, head guard, author CRUD, community isolation, manual resources, tags, immutable safety, reminders, personalized alerts, dedupe, leases, opt-out, deadline changes and removal cancellation');
// A moved deadline invalidates already queued pushes before a new schedule is generated.
await asUser(member); const moved=await save(null,{title:'Moved event'});
await db.query('select set_event_reminder($1,true)',[moved]);
await admin(); await db.exec('select generate_deadline_alerts()');
await asUser(member); await save(moved,{registration_deadline:new Date(Date.now()+3*86400000).toISOString()});
await admin(); assert.equal((await db.query('select * from claim_push_deliveries()')).rows.length,0);
// A different account taking over the same device must not receive the previous account's queued message.
await asUser(member); const transfer=await save(null,{title:'Device transfer'});
await db.query('select set_event_reminder($1,true)',[transfer]);
await admin(); await db.exec('select generate_deadline_alerts()');
await asUser(peer); await db.query('select register_device_token($1)',['test-token-that-is-long-enough']);
await admin(); assert.equal((await db.query('select * from claim_push_deliveries()')).rows.length,0);
await asUser(member); const past=await save(null,{registration_deadline:new Date(Date.now()-1000).toISOString()});
await assert.rejects(db.query('select set_event_reminder($1,true)',[past]),/Reminders require/);
await admin(); await db.query("update communities set status='SUSPENDED' where id=$1",[community]);
await asUser(member); await assert.rejects(db.query('select set_event_reminder($1,true)',[moved]),/Reminders require/);
console.log('PASS: changed-deadline cancellation, account/device transfer isolation, past deadline and suspended community checks');
// Service-only link claims: retries, leases, duplicate prevention, stale completion and rate limits.
await admin(); await db.query("update communities set status='ACTIVE' where id=$1",[community]);
const begin = async (url, user=member, comm=community) => (await db.query(
  "select begin_link_submission($1,$2,$3,'example.com','OTHER_RESOURCE') result",[user,comm,url])).rows[0].result;
const finish = async (job,result='READY') => (await db.query(
  "select finish_link_submission($1,$2,$3) ok",[job,result,{title:'Extracted',safety_status:'LOW_RISK',final_url:'https://example.com/final'}])).rows[0].ok;
await asUser(member); await assert.rejects(begin('https://example.com/forbidden'),/permission denied/);
await admin(); assert.equal((await begin('https://example.com/outside',outsider)).status,'FORBIDDEN');
const first=await begin('https://example.com/retry'); assert.equal(first.status,'CLAIMED');
assert.equal((await begin('https://example.com/retry')).status,'PROCESSING');
assert.equal((await begin('https://example.com/retry',peer)).status,'DUPLICATE');
await asUser(member); await assert.rejects(save(first.content_id),/still processing/);
await admin(); assert.equal(await finish(first.job_id,'FAILED'),true);
const retried=await begin('https://example.com/retry'); assert.equal(retried.content_id,first.content_id);
assert.notEqual(retried.job_id,first.job_id); assert.equal(await finish(first.job_id),false);
assert.equal(await finish(retried.job_id),true);
assert.equal((await begin('https://example.com/retry')).status,'READY');
const stale=await begin('https://example.com/stale');
await db.query("update processing_jobs set lease_until=now()-interval '1 second' where id=$1",[stale.job_id]);
const recovered=await begin('https://example.com/stale'); assert.equal(recovered.status,'CLAIMED');
assert.equal(await finish(stale.job_id),false); assert.equal(await finish(recovered.job_id,'BLOCKED'),true);
const pending=await begin('https://example.com/pending');
await asUser(member); await db.query('select remove_content($1)',[pending.content_id]);
await admin(); assert.equal(await finish(pending.job_id),false);
await db.query("update processing_jobs set state='FAILED' where id=$1",[pending.job_id]);
const a=await begin('https://example.com/a'), b=await begin('https://example.com/b');
assert.equal((await begin('https://example.com/c')).status,'RATE_LIMITED');
await finish(a.job_id); await finish(b.job_id);
console.log('PASS: service-only link RPCs, membership, duplicate requests, retry after failure, stale leases, readiness, blocked links, removal and concurrency limit');
// Recovery codes are never readable by members and can only be consumed once.
await admin();
const hash='a'.repeat(64);
await db.query('insert into member_recovery_codes(user_id,code_hash) values($1,$2)',[member,hash]);
await asUser(peer); await assert.rejects(db.query('select * from member_recovery_codes'),/permission denied/);
await assert.rejects(db.query('select consume_member_recovery($1)',[hash]),/permission denied/);
await admin();
assert.equal((await db.query('select consume_member_recovery($1) id',[hash])).rows[0].id,member);
assert.equal((await db.query('select consume_member_recovery($1) id',[hash])).rows[0].id,null);
assert.equal((await db.query("select allow_recovery_attempt('test',1) ok")).rows[0].ok,true);
assert.equal((await db.query("select allow_recovery_attempt('test',1) ok")).rows[0].ok,false);
console.log('PASS: recovery secret isolation, service-only consumption, single use and rate limit');
await admin();
await db.query("update auth.users set email='member@members.vulnspace.invalid' where id=$1",[member]);
await db.query('select set_pending_recovery_contact($1,$2,$3)',[member,'old@example.com','good']);
assert.equal((await db.query("select find_member_recovery_email('member') email")).rows[0].email,null);
assert.equal((await db.query('select verify_recovery_contact($1,$2) ok',[member,'good'])).rows[0].ok,true);
assert.equal((await db.query('select verify_recovery_contact($1,$2) ok',[member,'good'])).rows[0].ok,false);
await db.query('select set_pending_recovery_contact($1,$2,$3)',[member,'new@example.com','next']);
assert.equal((await db.query("select find_member_recovery_email('member') email")).rows[0].email,'old@example.com');
for(let i=0;i<5;i++) assert.equal((await db.query('select verify_recovery_contact($1,$2) ok',[member,'wrong'])).rows[0].ok,false);
assert.equal((await db.query('select verify_recovery_contact($1,$2) ok',[member,'next'])).rows[0].ok,false);
await db.query('select set_pending_recovery_contact($1,$2,$3)',[member,'new@example.com','next']);
await db.query("update member_recovery_contacts set verification_expires_at=now()-interval '1 second' where user_id=$1",[member]);
assert.equal((await db.query('select verify_recovery_contact($1,$2) ok',[member,'next'])).rows[0].ok,false);
await asUser(peer); await assert.rejects(db.query('select * from member_recovery_contacts'),/permission denied/);
await assert.rejects(db.query("select find_member_recovery_email('member')"),/permission denied/);
console.log('PASS: recovery email verification, single use, attempt cap, expiry, old-address preservation and privacy');
await db.close();
