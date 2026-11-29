# Developer setup

The prebuilt APK and evaluation logins are in the [README](../README.md).

## Prerequisites

- JDK 21 and the included Gradle wrapper.
- Android SDK platform 36, platform-tools, and build-tools 35.0.0 (CI configuration).
- Node.js 22 or later, npm, and Deno 2.9.6 (CI version).
- Firebase Android app `com.vulnspace.app`, with Firebase AI Logic configured for the Gemini Developer API.
- A dedicated Supabase project with this repository's migrations and functions.

Set `ANDROID_HOME`, or `sdk.dir` in ignored `local.properties`. Put your Firebase client configuration in ignored `app/google-services.json`.

## Android configuration

Copy `.env.example` to `.env` and supply the public Supabase URL and publishable/anon key. Never use a service-role or secret key as the Android client key.

Gradle checks environment variables, Gradle properties, then `.env`. Accepted names: `VULNSPACE_SUPABASE_URL` / `SUPABASE_URL`, `VULNSPACE_SUPABASE_ANON_KEY` / `SUPABASE_ANON_KEY`, and optional `VULNSPACE_AI_CLOUD_MODEL` / `AI_CLOUD_MODEL`. The default cloud model is `gemini-3.5-flash-lite`.

```powershell
.\gradlew.bat :app:testDebugUnitTest :app:lintDebug :app:assembleDebug :app:assembleRelease --console=plain
```

On macOS/Linux use `./gradlew`. Debug APK: `app/build/outputs/apk/debug/app-debug.apk`. Without signing configuration the release output is unsigned and cannot be installed. Missing backend configuration produces an incomplete-setup screen.

Debug builds use App Check's debug provider. Register each development device's token privately; never commit it or distribute an APK containing a shared debug token. Release builds use Play Integrity.

## Backend setup

1. Create an isolated Supabase project. Enable anonymous sign-in for invite onboarding, which subsequently upgrades members to password credentials.
2. Apply `supabase/migrations` in filename order to a new database. Reconcile migration history before changing an existing deployment.
3. Deploy `supabase/functions`. Review authentication per endpoint: some flows operate before login; protected operations validate the caller. The notification worker validates `x-worker-secret`. Preserve handler-level authorization.
4. Configure server-only email secrets: `SMTP_HOST`, `SMTP_PORT`, `SMTP_SECURE`, `SMTP_USER`, `SMTP_PASSWORD`, `SMTP_FROM_EMAIL`, and optional `SMTP_FROM_NAME`. Configure Supabase Auth email separately. Use owned test inboxes.
5. For push delivery, set backend secrets `FCM_SERVICE_ACCOUNT_JSON` and `NOTIFICATION_WORKER_SECRET`. Adapt `supabase/templates/notification-schedule.sql` with the project URL and matching Vault secret. Never embed these secrets in Android.
6. Provision synthetic accounts and communities. Heads use membership role `COMMUNITY_HEAD`; admins are in `platform_admins`. Keep public demo accounts away from production data.

The public demo accounts were provisioned separately in the hosted hackathon backend; migrations do not create them.

## Checks

```powershell
npm ci --prefix supabase/tests --ignore-scripts
npm test --prefix supabase/tests
npx --yes deno@2.9.6 test --no-lock --node-modules-dir=auto --allow-net=127.0.0.1 supabase/functions/_shared/
$edgeFiles = Get-ChildItem supabase/functions -Filter index.ts -Recurse | ForEach-Object FullName
npx --yes deno@2.9.6 check --no-lock --node-modules-dir=auto $edgeFiles
.\gradlew.bat :app:testDebugUnitTest :app:lintDebug :app:assembleDebug :app:assembleRelease --console=plain
git diff --check
```

Database suites use isolated PGlite databases. For connected Android UI tests, run `:app:connectedDebugAndroidTest` with Gradle. The live extraction test is skipped unless an expected source is supplied. After installing the debug app/test APK and registering private development App Check:

```powershell
adb shell am instrument -w -e class com.vulnspace.app.LiveExtractionTest -e expectedInferenceSource CLOUD com.vulnspace.app.test/androidx.test.runner.AndroidJUnitRunner
```

Use `ON_DEVICE` only on eligible hardware with the model available. The test uses fixed event evidence; optionally supply `-e sourceUrl https://YOUR-PUBLIC-EVENT-PAGE` to test page fetching too.

## Signed APK and App Check

`releases/VulnSpace-1.0.1-judges.apk` is a minified release build signed with a dedicated hackathon certificate. Its private key/passwords are outside the repository. It contains no App Check debug token resource. Verify its file hash using `releases/SHA256SUMS.txt`.

Certificate SHA-256:

```text
8D:EF:E8:3D:FE:78:EA:BB:8D:EE:39:04:71:86:26:DB:60:C5:9E:7B:FF:5D:00:13:82:45:E2:9A:20:06:04:C3
```

Register this certificate for `com.vulnspace.app` in Firebase project `vulnspace-2873e` under App Check's Play Integrity provider. For GitHub-only distribution, Firebase recommends not requiring `PLAY_RECOGNIZED` or `LICENSED`, with minimum **Device integrity**. Keep the one-hour TTL and service enforcement. If required, link this Firebase project in Google Play Console's Play Integrity API settings. See [Firebase's setup guide](https://firebase.google.com/docs/app-check/android/play-integrity-provider).

After App Check configuration, the maintainer confirmed successful signed-APK link analysis on a physical phone on 29 November 2026. The inference source was not recorded. For subsequent releases, sign in with the demo member, analyze a public page, and check the source label and Firebase App Check request metrics. An emulator does not replace this release attestation check.

For subsequent signed builds, supply `VULNSPACE_KEYSTORE`, `VULNSPACE_STORE_PASSWORD`, `VULNSPACE_KEY_ALIAS`, and `VULNSPACE_KEY_PASSWORD` as environment variables. Preserve the key for installable updates. Keep signing credentials out of shell history and repository files.
