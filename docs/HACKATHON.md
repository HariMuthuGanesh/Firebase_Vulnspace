# VulnSpace hackathon build

## Extraction verification, 2026-11-25

The debug app and instrumentation APKs assembled. All 34 JVM tests and six emulator UI tests passed, including retry after inference failure and keeping the submitted URL for manual entry. Android lint reported zero errors and 41 warnings.

The emulator debug token was subsequently registered and App Check exchange succeeded. The configured gemini-3.8-flash request timed out after 100 seconds in a direct diagnostic. gemini-3.5-flash-lite responded in about three seconds and is now the default cloud model. Live Android tests passed for the fixed event evidence (category and deadline checks) and both supplied URLs, CTFtime event 3512 and the HebeSec LinkedIn post (validated model responses). Physical-device Nano inference still needs a supported phone.

## Join and contrast repair, 2026-11-19

- Root cause of unreadable blue controls: typography embedded dark text colors, overriding Material component content colors. Typography now inherits the owning control's color, including white labels on blue buttons and selected audit filters.
- Root cause of failed new-member joins: the dedicated hackathon Auth service had anonymous sign-ins disabled. Enabled only `auth.enable_anonymous_sign_ins` on project `lrievvxwavfpupvfjpen`; all other remote settings were left unchanged.
- Live isolated check passed: anonymous signup, invite RPC, credential conversion, password login, and preserved user identity. Temporary test community and user were removed. Existing invites and real memberships were not modified.
- Join errors now distinguish registration, invite validation, and credential setup. Backend internals are not displayed. Short/invalid inputs and repeated submissions are blocked locally.
- Verification: 32 unit tests and all 5 Android 14 emulator tests passed, including rendered white-on-blue Enable/audit-filter checks and short-password submission prevention. Debug APK and test APK assembled; lint passed with 0 errors and 41 warnings. `git diff --check` passed.
- This check verifies the isolated live join flow and the changed UI. Live AI inference, FCM delivery, and physical-device acceptance were not reverified during this repair.

## Verification recorded 2026-11-16

- Fast-forward pull: already up to date at `62410cb`; no commits, pushes or rebases performed.
- Android: 31 unit tests passed; debug APK and instrumentation APK assembled; lint passed with 0 errors and 41 dependency/style warnings. Kotlin's incremental daemon fell back to non-daemon compilation successfully.
- Emulator (`test_phone`, Android 14): both Compose instrumentation tests passed. Reinstalled the debug APK and verified the unconfigured startup screen. Emulator launcher/System UI briefly showed responsiveness dialogs under host load; after dismissing those, the app displayed “App setup is incomplete”.
- Backend: both complete isolated PGlite workflow suites passed with the new migrations; all 15 Edge Function tests passed; all Edge entrypoints type-checked, including the changed notification worker.
- `git diff --check` passed.
- Not verified: hosted authentication/publication, live Firebase inference/App Check, FCM receipt, physical-device Gemini Nano, and full authenticated UI journeys. Dedicated projects are not yet configured. This APK intentionally has no original-project fallback.

## Architecture

Android fetches public HTTPS HTML with validated DNS, redirects, time and decoded-size limits. Structured page evidence is sent to Firebase AI Logic with `PREFER_ON_DEVICE`. On startup the app asks AICore to download the model on eligible devices when available for download. Available Gemini Nano inference runs in the foreground; unsupported/unavailable devices use the configured cloud model. A successful extraction requires a model-generated title and category. Invalid output, timeout or service failure leaves the link available for retry or explicit manual entry. A new URL still needs network access. The result label reflects execution, not a selectable demo mode.

The member reviews all fields and explicitly publishes. Supabase Auth, PostgreSQL RLS and the `save_content` RPC remain authoritative for membership and publishing. Client AI output cannot establish link safety. `location` and nullable `is_online` now round-trip through the RPC; dates require explicit offsets and are stored as instants.

The Alerts inbox remains in Supabase. The scheduled worker delivers data-only FCM messages so Android can check the active recipient before showing a phone alert. Deadline and start-time reminders both retain their 24-hour/1-hour windows. Subscription remains explicit. App shutdown/OS force-stop and device power policy can delay phone delivery; the durable inbox remains available.

## Dedicated project setup

Use separate hackathon projects and synthetic communities/accounts. Do not copy live community data. No remote migrations or deployments were performed as part of local implementation.

1. Create a Supabase project. Enable anonymous sign-ins under Authentication settings; the invite onboarding flow uses a temporary authenticated identity before adding password credentials. Apply all `supabase/migrations` in filename order. Existing hackathon deployments need `202611160100_content_metadata.sql` and `202611160200_reminder_eligibility.sql` after the prior migrations. The first migration preserves omitted logistics fields for older clients. The second prevents subscriptions with no future deadline or start date.
2. Deploy the Edge Functions in `supabase/functions`. Keep user authentication enabled for account/community operations. `deliver-notifications` uses its own `x-worker-secret`; it is the only notification worker endpoint that should be deployed with `--no-verify-jwt`.
3. Create/register the Firebase Android app for `com.vulnspace.app`. Replace `app/google-services.json` with that project's configuration. Enable Firebase AI Logic with the Gemini Developer API and configure App Check. Register the debug App Check token locally for development; use Play Integrity for a properly signed/distributed release. Do not put a Gemini API key in Android.
4. Enable FCM HTTP v1. Store the sender service-account JSON only as the Supabase secret `FCM_SERVICE_ACCOUNT_JSON`. Store a generated worker secret as both `NOTIFICATION_WORKER_SECRET` and the matching Vault secret used by `supabase/templates/notification-schedule.sql`; configure that template's project URL and schedule.
5. Configure Supabase email/recovery settings separately if testing head invitations or recovery. Provision test users with member, community-head and platform-admin access in separate test communities.
6. Set only public Android configuration in the build process:

```powershell
$env:VULNSPACE_SUPABASE_URL = 'https://YOUR-HACKATHON-PROJECT.supabase.co'
$env:VULNSPACE_SUPABASE_ANON_KEY = 'YOUR-PUBLIC-ANON-OR-PUBLISHABLE-KEY'
$env:VULNSPACE_AI_CLOUD_MODEL = 'gemini-3.5-flash-lite' # optional default
.\gradlew.bat :app:testDebugUnitTest :app:assembleDebug :app:lintDebug --console=plain
```

Gradle reads the explicitly named public client settings from the root `.env` as a fallback to environment/Gradle properties. It can contain server secrets and must never be packaged. Missing Android backend configuration displays “App setup is incomplete”; there is no fallback to the original Supabase project. APK: `app/build/outputs/apk/debug/app-debug.apk`.

## Reproducible checks

Run from the repository root with JDK 21, Android SDK 36, Node.js and npm:

```powershell
npm ci --prefix supabase/tests --ignore-scripts
npm test --prefix supabase/tests
npx --yes deno test --no-lock --node-modules-dir=auto --allow-env --allow-read --allow-net supabase/functions/_shared/
$edgeFiles = Get-ChildItem supabase/functions -Filter index.ts -Recurse | ForEach-Object { $_.FullName }
npx --yes deno check --no-lock --node-modules-dir=auto $edgeFiles
.\gradlew.bat :app:testDebugUnitTest :app:assembleDebug :app:lintDebug --console=plain
.\gradlew.bat :app:connectedDebugAndroidTest --console=plain
git diff --check
```

PGlite tests create isolated in-memory databases and apply the complete migration history. They do not access hosted Supabase. Compose instrumentation tests exercise review/edit/confirm behavior with fixture data, not real inference or publication.

## Device acceptance and demonstration

Use `test_phone` for emulator checks. A supported physical device with a downloaded AICore model is required to verify actual on-device inference. Do not present fixture tests or a cloud response as a Nano demonstration.

For a focused live inference check, install the debug app and instrumentation APK on the test device, open the app in the foreground, then run the command below. Use `ON_DEVICE` on a supported phone with the model downloaded, or `CLOUD` on an emulator with registered App Check. The test supplies fixed event text and calls the real model. It checks the reported source, classification, and deadline. The regular test suite skips this live request.

```powershell
adb shell am instrument -w -e class com.vulnspace.app.LiveExtractionTest -e expectedInferenceSource CLOUD com.vulnspace.app.test/androidx.test.runner.AndroidJUnitRunner
```

- Fresh member registration, restart/login, session recovery, head approval, invitation, roster/search and member removal; verify cross-community denial.
- Submit a public CTF/hackathon page and a security-tool/write-up page. Check category, title, tags, logistics and timezone-aware dates. Missing dates stay empty. Review, edit and publish; reload/edit to verify persistence.
- Change a URL or leave the screen during analysis. Verify cancellation and no stale preview. Test unreachable, private, non-HTML and oversized pages, failed AI, manual entry and duplicate publication.
- Enable reminders for a confirmed future deadline/start, then edit dates, unsubscribe or remove content. Check inbox generation and data-only phone delivery with the app foregrounded/backgrounded. Verify permission denial, account switching, sign-out, token refresh and notification taps.
- Check normal/large font settings, keyboard scrolling, back navigation, loading states and concise errors.
- Demonstration: show the real source label, review one event, publish, then show the matching community post and opted-in reminder. Use a supported device for the local path and an unsupported device/emulator for cloud fallback.

Monitor worker failures, pending/retried jobs, invalid tokens, App Check rejection and cloud quota errors. Never log page bodies, model output, access tokens or service credentials. Deploy migrations before the app/worker; preserve the data-only payload when rolling back worker changes. Avoid destructive migration rollback.

References: [Firebase hybrid inference](https://firebase.google.com/docs/ai-logic/hybrid/android/get-started), [structured output](https://firebase.google.com/docs/ai-logic/generate-structured-output), [hackathon requirements](https://firebasehybridaihackathon.devpost.com/rules).
