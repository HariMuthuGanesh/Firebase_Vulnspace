# Private pilot release

## Scope

Kotlin/Compose remains the client. Supabase handles Auth, PostgreSQL, authorization,
link processing and notification jobs. FCM delivers Android push messages. The existing SMTP provider
delivers member recovery email; no separate application server is required.

Implemented in this change:

- Public-address-only fetching with connection IP pinning, original TLS hostname
  verification, manual redirects (maximum three), nine-second total timeout,
  streamed 512,000-byte limit, HTML-only responses and no custom ports/credentials.
- Atomic service-only submission claims and completion, community/user limits,
  failed-job retries, expired-lease recovery, stale-result rejection and a ready
  draft state. Processing stays synchronous for this small pilot; if execution is
  interrupted, resubmitting after the 30-second lease recovers it. There is no
  unattended link worker or scheduled automatic retry in this milestone.
- HTML parser metadata extraction. Event dates and AI extraction are not added.
- Member recovery email verification, private contact storage, attempt/expiry
  enforcement and native Supabase recovery OTP/password update. Username aliases
  remain the Auth identifiers. Saved 256-bit, single-use codes are an optional
  backup; only hashes are stored. A saved code must be generated while signed in.
- API 36 target, Gradle/AGP compatibility update, release signing configuration,
  disabled app backups and cleartext app traffic, and CI verification.

## External configuration

The existing project has FCM secrets configured and an active notification cron
job, but no sent push deliveries were recorded during this review. Local SMTP
configuration already exists. Use that same mailbox for member recovery by setting
Edge secrets `SMTP_HOST`, `SMTP_PORT`, `SMTP_SECURE`, `SMTP_USER`, `SMTP_PASSWORD`,
`SMTP_FROM_EMAIL`, and optionally `SMTP_FROM_NAME`. TLS is required (465 implicit
TLS or 587 STARTTLS); certificate validation stays enabled. Keep these credentials
only in backend secrets. Supabase Auth's own SMTP configuration remains relevant
for head/admin workflows and is separate from the Edge Function environment.
Resend is not required for this implementation.

Set Supabase Auth email OTP expiry to a short interval (for example 10 minutes)
and verify its OTP verification rate limits. The contact-verification challenge
has its own ten-minute expiry and five-attempt cap. Public reset requests give a
generic response to avoid revealing account/contact existence. Delivery failures
are logged as `recovery_email_delivery_failed`; do not treat that generic response
as proof of delivery.

No email is sent by the local test suites. Never test with real users' addresses
or change their passwords. Use a dedicated pilot test account and owned inbox.

## Deploy in this order

1. Take a database backup and verify the restoration procedure in an isolated
   project. Review pending migrations with `supabase migration list --linked`.
   During this review, the linked project's remote migration history was empty.
   Existing schema may have been applied manually. **Do not run a blanket
   `db push`**: first compare the live schema against the historical migrations
   and establish a reviewed baseline. Marking migrations applied without that
   comparison can conceal schema drift.
2. Apply migrations `202610210100`, `202610210200`, and `202610210300` to staging.
   They add service-only RPCs and private recovery tables. Do not accidentally
   apply unrelated pending migrations to production.
   Build the staging app with `VULNSPACE_SUPABASE_URL` and
   `VULNSPACE_SUPABASE_ANON_KEY` set to that project's public client configuration.
   Set both together; never use the service-role key. Without overrides the app
   retains its existing project configuration.
3. Deploy `submit-content-url` and `member-recovery` including their shared modules.
   Both functions verify authorization themselves; the recovery endpoint must
   accept logged-out requests for OTP/code recovery:

   ```sh
   supabase functions deploy submit-content-url --project-ref PROJECT_REF --no-verify-jwt
   supabase functions deploy member-recovery --project-ref PROJECT_REF --no-verify-jwt
   ```

4. Verify pinned DNS/TLS fetching on the hosted Edge runtime. Local Deno success
   alone does not establish hosted Node networking compatibility. Never replace
   pinning with ordinary unchecked `fetch` to work around a runtime failure.
5. Install the new app only after the backend returns `READY`. Run the acceptance
   checks below, then roll out to the small pilot group.

The new Android client expects the new extraction response. Keep the previous app
artifact for rollback. If extraction is unhealthy, disable that endpoint and use
manual authoring while fixing forward; do not restore the unsafe fetcher. Keep
private recovery tables when rolling back the UI so recovery secrets are not lost.

## Signing

With no signing variables, `assembleRelease` creates an **unsigned** APK suitable
for packaging verification, not installation/distribution. Use the established
app signing identity; do not generate a replacement key for an existing release.

Provide these environment variables through a local secret manager or protected CI:
`VULNSPACE_KEYSTORE`, `VULNSPACE_STORE_PASSWORD`, `VULNSPACE_KEY_ALIAS`,
`VULNSPACE_KEY_PASSWORD`. Then run `:app:assembleRelease` or `:app:bundleRelease`.
Retain and back up the keystore separately. Verify the signed artifact with
Android build-tools `apksigner verify --verbose` before distribution.

## Verification commands

```sh
npm install --prefix .gradle/workflow-tests --no-save @electric-sql/pglite@0.5.10
node supabase/tests/head-workflow.mjs
node supabase/tests/community-workflows.mjs
deno check --no-lock --node-modules-dir=auto supabase/functions/submit-content-url/index.ts supabase/functions/member-recovery/index.ts supabase/functions/deliver-notifications/index.ts
deno test --no-lock --node-modules-dir=auto --allow-net=127.0.0.1 supabase/functions/_shared/
```

Android: `gradlew :app:testDebugUnitTest :app:lintDebug :app:assembleDebug :app:assembleRelease`.
The GitHub workflow performs these checks without deploying or sending mail.

## Required acceptance tests

- Public HTTPS page, HTTP warning, allowed redirect, private-address redirect,
  slow response, oversized page, unsupported download, duplicate taps and retry
  after failed/abandoned extraction. A removed draft must not be resurrected.
- Add/edit/publish, other member receives content, different community cannot
  read it, removed user cannot submit, resource remains after event expiry.
- Profile → Recovery email: confirm password, receive code, reject wrong/expired
  code, verify address. Sign out → Forgot password: receive OTP, reset password,
  confirm old password fails and old sessions follow Auth revocation policy.
- Generate backup code, recover once, reject replay, generate a replacement.
  Codes are bearer credentials. A lost response after a code exchange can consume
  it; use verified email recovery if that happens. Never log OTPs/codes/passwords.
- FCM with app backgrounded/closed; denied permission; token refresh; notification
  tap; sign-out before delivery; changed/deleted deadline; offline reconnect.
- API 24 and a current Android device: system bar insets, keyboard, large text,
  recovery dialogs, navigation, and release build notification delivery.

## Operations

Use the read-only queries in `supabase/templates/pilot-health.sql` to inspect stuck
jobs, processing failures and push backlog. Alert on sustained increases rather
than individual network failures. Inspect Edge errors by event name, not full
request bodies. Record extraction success rate, latency and recovery email
delivery failures. Set a retention policy for processing/audit records and review
database growth, backups, Auth abuse protection and provider quotas before launch.

Release gate: staging backend acceptance, owned-inbox recovery, signed release
artifact, phone notification acceptance, and backup restoration must all pass.
This document and local builds alone do not certify the app as production-ready.
