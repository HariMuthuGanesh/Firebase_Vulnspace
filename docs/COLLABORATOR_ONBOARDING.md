# VulnSpace — Engineering & Project Onboarding Guide

Welcome to the **VulnSpace** project. This document serves as the comprehensive architectural and operational handbook for engineering collaborators onboarding to the codebase.

---

## 1. Project Mission & Core Vision

VulnSpace is an invite-only, mobile-first Android platform engineered specifically for closed cybersecurity student groups, college cyber clubs, and CTF teams. 

In cybersecurity communities, discovery of CTFs, hackathons, internships, security write-ups, and tooling is often fragmented across multiple platforms, chat channels, and social media. VulnSpace centralizes this workflow:
- Members paste or enter links for cybersecurity events or educational resources.
- The backend automatically extracts metadata, validates destination safety, categorizes the submission, and flags deadline urgency.
- Real-time updates and push notifications synchronize content across all active members of that community.
- High-level platform administration and community head governance are built directly into the system with zero web dashboard overhead.

---

## 2. Core Product Principles

1. **Mobile-Only:** Native Android application exclusively. No web dashboard exists or is planned.
2. **Events vs. Resources Distinction:**
   - **Events** (CTFs, Hackathons, Internships, Conferences, Workshops) are time-sensitive, deadline-driven, and move to an archive once expired.
   - **Resources** (Tools, Write-ups, Documentation, Courses, Study Material) are permanent knowledge bases and must never expire.
3. **Low-Friction Ingestion:** Members paste a URL instead of filling out lengthy forms. The backend worker extracts titles, dates, organizers, and categories.
4. **Autonomous Community Governance:** Community Heads manage their communities, members, and invite codes. Heads do not need to manually approve every single event submission.
5. **Database as the Source of Truth:** All access control, isolation, and security rules are enforced at the PostgreSQL layer using Row Level Security (RLS) and Edge Functions. The mobile client never holds database admin keys.
6. **URL Safety Screening:** The application screens URLs against basic security threats (SSRF prevention, bad reputation, executables). It is a safety screening mechanism, not an offensive scanner.

---

## 3. Technology Stack

### Mobile Client (Android)
- **Language:** Kotlin (1.9+)
- **UI Framework:** Jetpack Compose with Material 3 design system
- **Architecture:** MVVM (Model-View-ViewModel) with Repository pattern
- **Asynchronous & Reactive State:** Kotlin Coroutines, StateFlow, SharedFlow
- **Navigation:** Navigation Compose (`NavHost`, typed routes)
- **Local Security:** Android Keystore with `EncryptedSharedPreferences` for secure token management
- **Background Work:** Android `WorkManager` for reliable FCM device token registration
- **Push Receiver:** Firebase Cloud Messaging (`FirebaseMessagingService`)

### Backend & Cloud Infrastructure
- **Database:** Supabase PostgreSQL (PostgreSQL 15+)
- **Authentication:** Supabase Auth (username and password accounts mapped to internal email aliases; anonymous session upgrades)
- **Access Control:** PostgreSQL Row Level Security (RLS) with security definer stored procedures
- **Edge Computing:** Supabase Edge Functions (Deno / TypeScript runtime)
- **Realtime Engine:** Supabase Realtime (WebSockets streaming PostgreSQL changes directly to active apps)
- **Task Scheduling:** PostgreSQL `pg_cron` extension triggering minute-by-minute notification outbox leases
- **Push Delivery:** Firebase Cloud Messaging (FCM HTTP v1 API) orchestrated via Edge Functions and Firebase Admin SDK

---

## 4. User Roles & Detailed Workflows

VulnSpace defines three distinct roles:

```
[ Platform Admin ] ── reviews applications & oversees all communities
         │
[ Community Head ] ── manages invites, members, and content moderation
         │
[ Community Member ] ── submits URLs, bookmarks, and subscribes to alerts
```

### A. Community Member
- **Joining:** Uses an invite code provided by a Community Head. Creates a unique username and a password.
- **Content Browsing:** Accesses the live community feed showing rectangular cards for events (displaying urgency, deadline countdown, and safety status) and resources (displaying source domain, category, and tags).
- **Search & Filtering:** Filters by content type, event categories, or free-text search.
- **Submission:** Pastes a cybersecurity link or manually enters a draft. Once processed, content is immediately published to active community members. Authors can edit or delete their own submissions.
- **Urgency Reminders:** Members can opt into deadline notifications for published events, receiving notifications 24 hours and 1 hour before deadlines.
- **Moderation Reporting:** Members can submit anonymous reports against suspicious or inaccurate entries.
- **Identity Preservation:** Members can sign out and log back in without losing their submissions or bookmarks. If removed by a head, they cannot bypass removal by rejoining.

### B. Community Head
- **Creation & Claiming:** Individuals submit a Head Application. Once approved by the Platform Admin, the head claims their community using their approved credentials.
- **Head Console:** A dedicated management dashboard integrated into the mobile app.
- **Invite Code Management:** Generates alphanumeric invite codes with configurable usage limits (`max_uses`) and expiration dates. Can revoke active invite codes instantly.
- **Member Management:** Views all active community members and has authority to remove disruptive members (soft delete with status `REMOVED`).
- **Content Moderation:** Can remove broken, duplicate, or inappropriate content from their community.

### C. Platform Admin
- **Dashboard:** High-level platform statistics showing pending applications, total active communities, active heads, and total active members.
- **Application Adjudication:** Reviews incoming head applications. Approves valid requests (which creates pending grants and triggers email setup instructions) or rejects with a recorded reason.
- **Community Lifecycle:** Can suspend communities immediately (revoking access for all their members) or reactivate suspended communities.
- **Audit Logging:** Comprehensive platform audit feed with category filtering (Members, Applications, Communities), semantic badging, human-readable actor resolution, and metadata parsing.

---

## 5. System Architecture & Ingestion Pipeline

```mermaid
flowchart TD
    subgraph Android_App [Mobile Client: Android Compose]
        UI[User Interface & ViewModels]
        Repo[Data Repositories]
        EncStorage[Encrypted Token Storage]
        FCMService[Firebase Push Service]
    end

    subgraph Supabase_Cloud [Supabase Backend]
        Auth[Supabase Auth]
        PostgREST[PostgREST API Engine]
        Realtime[Realtime WebSocket Engine]
        DB[(PostgreSQL Database)]
        Cron[pg_cron Scheduler]
    end

    subgraph Edge_Functions [Supabase Edge Functions: Deno]
        FN_Join[join-community]
        FN_Submit[submit-content-url]
        FN_Member[manage-member]
        FN_Notify[deliver-notifications]
    end

    subgraph External_Services [External Services]
        FCM_API[Firebase Cloud Messaging HTTP v1]
        Target_URL[External Target Website]
    end

    UI --> Repo
    Repo --> PostgREST
    Repo --> Auth
    Repo --> Realtime
    Repo --> Edge_Functions

    FN_Submit -->|Safe Ingestion & SSRF Check| Target_URL
    FN_Submit --> DB
    FN_Join --> DB
    FN_Member --> DB

    Cron -->|Minute Trigger| FN_Notify
    FN_Notify --> DB
    FN_Notify -->|Send Push Notifications| FCM_API
    FCM_API --> FCMService
```

### URL Processing & Safety Engine
When a member submits a URL:
1. **Client-Side Validation:** Immediate syntax check on Android.
2. **Edge Processing:** The URL is dispatched to the `submit-content-url` Edge Function.
3. **Anti-SSRF Screening:** 
   - Prohibits `localhost`, loopback addresses, private IP ranges (RFC 1918), and cloud metadata endpoints (`169.254.169.254`).
   - Enforces HTTPS and limits response sizes and redirects.
   - Unshortens shortened URLs (`bit.ly`, `tinyurl`) to record canonical endpoints.
4. **Classification & Extraction:**
   - Detects whether the link is a temporary event or a permanent resource.
   - Extracts title, description, organizers, dates, and relevant security tags.
   - Assigns initial risk classification: `LOW_RISK`, `NEEDS_REVIEW`, or `BLOCKED`.
5. **Persistence & Broadcast:** The record is created in PostgreSQL and broadcast to active community members via Realtime.

---

## 6. Database Schema Overview

The primary tables in the public schema include:
- `profiles`: User profiles mapped to internal Supabase Auth users.
- `communities`: Communities, descriptions, created timestamp, status (`ACTIVE`, `SUSPENDED`).
- `community_members`: Membership table linking users to communities with roles (`MEMBER`, `COMMUNITY_HEAD`), status (`ACTIVE`, `REMOVED`), and departure flags.
- `invite_links`: Hashed invite tokens, max uses, current uses count, expiration date, and revocation tracking.
- `content`: Primary content repository for both events and resources, tracking deadlines, categories, source URLs, and risk assessments.
- `head_applications`: Applications for community head roles with applicant details, organization, status (`PENDING`, `APPROVED`, `REJECTED`), and reviewer feedback.
- `audit_logs`: Durable administrative audit trail capturing moderation events, actor IDs, community IDs, action enums, and JSONB metadata.
- `notifications` & `notification_outbox`: In-app notification records and durable per-device FCM queue with delivery lease locks and retry backoffs.
- `device_tokens`: Registered FCM device tokens for push delivery.

---

## 7. Directory Structure

```text
VulnSpace/
├── app/
│   ├── src/main/java/com/vulnspace/app/
│   │   ├── data/
│   │   │   ├── local/            # Encrypted token storage & local preferences
│   │   │   ├── remote/           # Network clients & remote endpoints
│   │   │   ├── repository/       # Repository implementations
│   │   │   └── supabase/         # Supabase client singleton & configuration
│   │   ├── domain/
│   │   │   ├── model/            # Domain models (Community, Content, Member, AuditLog)
│   │   │   └── repository/       # Repository interfaces
│   │   ├── notifications/        # FCM service, PushNotification helpers, WorkManager jobs
│   │   ├── presentation/
│   │   │   ├── navigation/       # Navigation graph & destinations
│   │   │   └── viewmodel/        # ViewModels (Admin, Feed, Head, Members, Submit)
│   │   ├── ui/
│   │   │   ├── components/       # Reusable Compose components (CyberCard, CyberButtons, TopBar)
│   │   │   ├── screens/          # Screen composables (Admin, Feeds, Head Console, Welcome)
│   │   │   └── theme/            # Color tokens, typography, shapes
│   │   └── util/                 # Utility extensions & helpers
├── supabase/
│   ├── functions/                # Deno Edge Functions (join, submit, manage, deliver)
│   ├── migrations/               # SQL migrations defining tables, RLS policies, and triggers
│   └── templates/                # SQL utility templates (cron notification schedule)
├── apk/                          # Compiled test builds (VulnSpace-v1.0.apk)
└── build.gradle.kts              # Root Gradle configuration
```

---

## 8. Collaborator Setup & Quickstart

### Prerequisites
- Android Studio Ladybug or newer
- JDK 21 (configured as Gradle JDK)
- Android SDK 34 (API 34)
- Node.js (v18+) for local Supabase workflow verification scripts

### Step-by-Step Setup
1. **Clone the Repository:**
   ```bash
   git clone https://github.com/Shadow-Protectors/VulnSpace.git
   cd VulnSpace
   ```
2. **Local Properties Configuration:**
   Ensure `local.properties` contains your Android SDK path:
   ```properties
   sdk.dir=C:\\Users\\<YourUsername>\\AppData\\Local\\Android\\Sdk
   ```
3. **Build the Android Application:**
   Run Gradle assemble in PowerShell or Command Prompt:
   ```powershell
   .\gradlew assembleDebug
   ```
4. **Execute Test Suites:**
   Verify unit tests:
   ```powershell
   .\gradlew testDebugUnitTest
   ```
   Verify database workflow tests:
   ```bash
   node supabase/tests/community-workflows.mjs
   ```

---

## 9. Recent Milestones Completed
- **Full RLS & Database Security Audit:** Zero leaks across 18 PostgreSQL tables; write permissions restricted to atomic stored procedures.
- **Firebase Admin SDK & FCM Cloud Messaging:** Secure deployment of notification workers with encrypted secrets.
- **Realtime Multi-Table Subscriptions:** Automatic UI synchronization across member additions/removals, audit logs, and community status changes.
- **Admin Audit Trail Modernization:** Semantic action categorization, humanized metadata display, actor name resolution, and category filtering.
- **UI Polishing:** Non-wrapping FlowRow pills on the Welcome screen and optimized Invite Code management cards.

