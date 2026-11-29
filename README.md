# VulnSpace: Hybrid AI Community Hub

Turn cybersecurity event and resource links into structured, reviewable community posts. This native Android app uses **Firebase AI Logic**, preferring **Gemini Nano on device** with cloud fallback when local inference is unavailable.

**#BuildHybridAI 2026** · [Watch the demo](https://www.youtube.com/watch?v=JbtT6TeMLjo) · [Devpost submission](https://devpost.com/software/vulnspace-hybrid-ai-security-triage)

## Try the app

**[Download VulnSpace 1.0.1 APK](releases/VulnSpace-1.0.1-judges.apk?raw=true)** · [SHA-256 checksum](releases/SHA256SUMS.txt)

Install on a **physical Android 8.0+ device with Google Play services** and internet access. Allow installation from your browser or file manager when Android prompts. This is a signed release build, package `com.vulnspace.app`. An older debug build with a different signature must be uninstalled first, which clears its local session.

**Release validation:** signing and automated checks passed. After configuring Firebase App Check, the maintainer confirmed successful link analysis with the signed APK on a physical phone on 29 November 2026. See [release setup](docs/SETUP.md#signed-apk-and-app-check).

### Demo accounts

Public evaluation accounts in the hackathon backend. Use synthetic content only. Password logins and backend role checks were verified on **29 November 2026**.

| Role | Login screen | Username / email | Password |
| --- | --- | --- | --- |
| Member | Member login | `judge_member` | `VulnSpace-Member-2026!` |
| Community head | Community Head Login, password option | `judge.head@demo.vulnspace.invalid` | `VulnSpace-Head-2026!` |
| Platform admin | Platform Admin Login | `judge.admin@demo.vulnspace.invalid` | `VulnSpace-Admin-2026!` |

The member and head belong to **VulnSpace Judges Demo**. The `.invalid` addresses are login identifiers, not inboxes; use password login rather than email codes or recovery. The shared admin can manage the hackathon backend. Please leave account passwords, memberships, and community status unchanged for other judges.

### Five-minute walkthrough

1. Sign in as **Member** and open the demo community.
2. Open link submission and paste a public HTTPS event page, for example `https://ctftime.org/event/3512`.
3. Run analysis. Review the title, category, summary, dates, and actual **Analyzed on device** or **Analyzed in cloud** label. Compare details with the source; missing or ambiguous information may need correction. The example event may be in the past.
4. Edit the draft and publish it. Find the post in the feed and try bookmarking it. Shared accounts may already have published the example URL; use another public page if a duplicate is reported.
5. Repeat with a resource such as `https://owasp.org/www-project-top-ten/`. Resources should not acquire invented event dates. Reminders are available for events with future deadlines or start times.

Optional: sign out and use the **community head** account to inspect members and invitations, or the **platform admin** account to inspect administration and audit history. Retry and manual entry remain available when page retrieval or AI inference fails.

## What it demonstrates

- **Hybrid AI extraction:** typed, validated output for titles, summaries, categories, tags, and event logistics.
- **Review before publishing:** members correct the draft before saving it.
- **Community workflows:** invite-based membership, member/head/admin roles, feeds, bookmarks, and moderation.
- **Event reminders:** opt-in deadline/start reminders, an alerts inbox, and FCM delivery.
- **Defensive fetching:** public HTTPS destinations, DNS/redirect checks, and bounded HTML downloads.

The community application predates the hackathon. The submission focuses on Firebase AI Logic hybrid inference, structured extraction, source reporting, and review/retry/manual-entry behavior added to that foundation.

## How hybrid AI works

```mermaid
flowchart LR
    A[Public HTTPS URL] --> B[Android page fetch and evidence extraction]
    B --> C[Firebase AI Logic: PREFER_ON_DEVICE]
    C --> D[Gemini Nano via AICore]
    C --> E[Cloud fallback]
    D --> F[Validate structured result]
    E --> F
    F --> G[Member reviews and edits]
    G --> H[Supabase Auth, RLS and publishing RPC]
    H --> I[Community feed and reminders]
```

The cloud model defaults to `gemini-3.5-flash-lite` and is configurable at build time. The source label comes from the SDK response. On eligible devices, the app requests an AICore model download when available.

**Limits:** new URL fetching, sign-in, and publication require a network connection. Cloud fallback sends extracted page evidence to the model service. On-device support depends on hardware and model availability; physical-device Nano inference has not been verified in this preparation. Extraction does not certify link safety. Login-protected, anti-bot, or JavaScript-rendered pages may require manual entry. Phone notifications depend on permissions, backend scheduling, and Android delivery policies.

## Explore the source

| Area | Entry point |
| --- | --- |
| Hybrid inference and validation | [HybridContentExtractor.kt](app/src/main/java/com/vulnspace/app/data/ai/HybridContentExtractor.kt) |
| Public-page retrieval | [PublicPageFetcher.kt](app/src/main/java/com/vulnspace/app/data/ai/PublicPageFetcher.kt) |
| App Check and model preparation | [VulnSpaceApplication.kt](app/src/main/java/com/vulnspace/app/VulnSpaceApplication.kt) |
| Review and publication | [SubmitUrlViewModel.kt](app/src/main/java/com/vulnspace/app/presentation/viewmodel/SubmitUrlViewModel.kt) |
| Database and authorization | [SQL migrations](supabase/migrations) |
| Server operations | [Edge Functions](supabase/functions) |
| Tests | [Unit tests](app/src/test), [device tests](app/src/androidTest), [database workflows](supabase/tests) |

Stack: Kotlin, Jetpack Compose, Firebase AI Logic, AICore, App Check, FCM, Supabase Auth/PostgreSQL/Realtime/Edge Functions, OkHttp, and Jsoup.

## Build and verification

See **[developer setup](docs/SETUP.md)** for prerequisites, configuration, signing, and commands. A fresh clone needs its own backend and Firebase configuration for live services; private configuration is excluded from Git.

Verified locally on **29 November 2026**:

- Debug/release APK assembly passed; Android lint reported zero errors and 42 warnings.
- **53 Android JVM tests** passed.
- Both isolated PostgreSQL/PGlite workflow suites passed.
- **15 Deno tests** passed; all 11 Edge Function entry points type-checked.
- All three demo password logins and backend role checks passed.
- Release APK signature verified with signature schemes v2 and v3.

The maintainer also confirmed successful physical-phone link analysis with the signed APK after App Check configuration. The inference source was not recorded, so this does not establish on-device Nano execution. Automated device UI tests and FCM receipt were not reverified in this run.
