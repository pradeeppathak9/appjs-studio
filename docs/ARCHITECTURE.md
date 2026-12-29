# Architecture & Modification Guide

This document explains how the AppJs platform services fit together and provides step-by-step playbooks for making changes safely across the stack.

## System Topology

```mermaid
flowchart LR
    User["Android Users<br/>Rangpix (com.appjs.restyle)<br/>Mirra AI (com.appjs.mirra)"]
    Play["Google Play<br/>(Optional Billing / Console)"]
    Rzp["Razorpay / Cashfree / PhonePe<br/>(UPI Autopay & One-Time)"]
    AI["AI Providers<br/>(Gemini / OpenAI / fal / OpenRouter)"]

    subgraph VPS["Production Server (Docker Compose, network: appjs)"]
        Caddy["infra: Caddy 2<br/>HTTPS Edge"]
        Site["website/<br/>appjs.tech"]
        StudioWeb["studio: web<br/>Console + /api proxy"]
        StudioAPI["studio: api<br/>FastAPI (/v1/*)"]
        StudioWorker["studio: worker<br/>Jobs + Reconciliation"]
        AutorevAPI["autorev: backend<br/>FastAPI (:8000)"]
        AutorevWorker["autorev: Celery<br/>worker + beat + flower"]
        PG["infra: Postgres 17<br/>DB: appjs<br/>schemas: studio, autorev"]
        Redis["infra: Redis 7<br/>Celery broker + tokens"]
        Media["studio/deploy/data<br/>Uploads & Results"]
    end

    User -->|"HTTPS /api/v1/app/*"| Caddy
    User -->|"UPI Intent / Checkout"| Rzp
    User -.->|"Optional Play Billing"| Play
    Caddy -->|"appjs.tech"| Site
    Caddy -->|"studio.appjs.tech"| StudioWeb
    StudioWeb -->|"/v1/*"| StudioAPI
    StudioAPI --> PG
    StudioAPI --> Media
    StudioWorker --> PG
    StudioWorker --> Media
    StudioWorker -->|"Generate image/video"| AI
    StudioAPI -->|"Create mandate / top-up / revoke"| AutorevAPI
    StudioWorker -->|"Reconcile pending orders"| AutorevAPI
    AutorevAPI -->|"Signed webhooks<br/>POST /v1/webhooks/autorev"| StudioAPI
    AutorevAPI --> PG
    AutorevAPI --> Redis
    AutorevWorker --> PG
    AutorevWorker --> Redis
    AutorevAPI --> Rzp
    AutorevWorker --> Rzp
```

## Component Breakdown

### 1. `infra/` — Shared Infrastructure
- **Postgres 17** (`appjs` database): Each app has an isolated schema and login role (`studio`, `autorev`) whose `search_path` is restricted to its own schema. New apps are provisioned idempotently via `infra/postgres/scripts/add-app.sh`.
- **Redis 7**: Used as `autorev`'s Celery broker (`redis://redis:6379/1`) and startup setup-token store. RabbitMQ is disabled.
- **Caddy 2**: Terminates TLS and routes `APPJS_DOMAIN` (`appjs.tech` → `website/`), `STUDIO_DOMAIN` (`studio.appjs.tech` → `studio-web`), `AUTOREV_DOMAIN`, and redirects `RESTYLE_DOMAIN` to the Rangpix Play Store listing.
- **Docker network `appjs`**: External bridge network shared by `infra`, `studio`, and `autorev` containers.

### 2. `studio/` — AppJs Studio
Backend + admin console powering mobile apps (**Rangpix** `restyle-ai` and **Mirra AI** `mirra-ai`).

- **Auth & End Users (`studio/studio/endusers/`)**:
  - `service.py`, `google.py`, `firebase.py`, `sms.py`: Per-app end-user accounts supporting Google Credential Manager (`POST /v1/app/auth/google`), Firebase phone auth (`POST /v1/app/auth/firebase`), and MSG91 OTP (`POST /v1/app/auth/otp/{send,verify}`).
  - Sessions (`cas_...`) last 90 days (sliding extension). `DELETE /v1/app/me` revokes active subscriptions/checkouts in `autorev` first, records trial claim hashes, and deletes PII.
- **Templates, Jobs & Media (`templates/`, `jobs/`, `providers/`, `media/`, `storage/`)**:
  - Every template edit creates a new immutable version; jobs record the exact version they ran.
  - `X-App-Features` (`inputs`, `video_output`) filters templates so older app builds only see templates they can execute.
  - Template `tags` (`before-after-split`, `new`, `trending`) and `category` (e.g., `Travel`) drive UI presentation without requiring an app release.
  - Credits are deducted atomically when a generation job is accepted (`202`) and refunded automatically on job failure (`credits.py`).
  - Supported templates can generate animated GIF overlays (`GET /v1/app/generations/{id}/gif`) and moving covers (`cover_gif_url`).
- **Billing, Paid Trials, Anti-Abuse & Top-Ups (`billing.py`, `payments.py`, `topups.py`, `google_play.py`)**:
  - Studio never calls Razorpay or PhonePe directly; it delegates to `autorev` over HTTP and receives signed webhooks at `POST /v1/webhooks/autorev` (deduplicated per `delivery_id`), backed by periodic worker reconciliation (`reconcile`).
  - **Paid trials & `skip_trial`**: First-time users get a paid trial (`trial_price_minor`, `trial_days`, `trial_credits`). Passing `skip_trial: true` on `POST /v1/app/subscriptions` buys the full monthly plan on Day 1, or allows an active paid-trial user to upgrade early — keeping the old trial alive until the new mandate reaches `ACTIVE`, then cancelling the old trial and revoking its old mandate in `autorev`.
  - **Trial anti-abuse (`trial_claims`, Alembic migration `0019`)**: Stores one-way per-app SHA-256 hashes of `google_sub`, normalized `email`, and canonical E.164 `phone` (no PII stored). Recorded on `start_paid_trial` and `delete_account` so deleting and re-signing up with the same account/email/phone cannot claim a second trial, while a brand-new email/account can.
  - **One-time coin top-ups (`topups.py`)**: Configured per app (`topup_step`, `topup_max`, `topup_credit_price_minor`). Credits bought via top-up do not expire.
  - **Google Play Billing (`google_play.py`)**: Verifies Play purchase tokens via Play Developer API and reports User Choice Razorpay external transactions when enabled.
- **Database Migrations**: SQLAlchemy models in `studio/studio/db/tables.py`; Alembic migrations in `studio/migrations/versions/` (current head: `0019_trial_claims.py`). In production, `studio/deploy/docker-compose.prod.yaml` runs the `migrate` service to completion before starting `api` and `worker`.

### 3. `restyle/` — Rangpix Android Client
Kotlin + Jetpack Compose + Material 3 client (`com.appjs.restyle`).

- **Architecture**: Single `AppViewModel` holds session, config, templates, draft photo/options, active generation, creations, and billing state; `data/Api.kt` talks to Studio `/v1/app/*`; `data/LocalStore.kt` caches session & local state.
- **Navigation (`MainActivity.kt`, `ui/screens/`)**:
  - `SplashScreen` → `AuthScreens` (Google + Phone) → Main shell with 3 bottom tabs:
    1. **Styles** (`HomeScreen.kt`): Trending carousel + non-Travel style categories (`Templates.styles`, `Templates.categories`).
    2. **Travel** ("Your AI Passport"): `TravelAnywhereCard` hero + Travel destination grid (`Travel` category).
    3. **My creations**: Synced from `GET /v1/app/generations` (merged with local cache).
  - Top-right avatar opens **Profile** (`BalanceCard` showing active plan / `"No active plan"`, manage/cancel subscription, logout, delete account).
  - **2-state `UploadScreen` (`CreateScreens.kt`)**: Picked-photo state vs empty state, `StyleHeaderRow` + `StylePickerSheet` for switching styles, adaptive `OptionPicker` + `OptionChoicesSheet`, no aspect-ratio picker. Selecting a new style from Home clears the previously picked photo.
  - **`ResultScreen`**: Before/after split preview, `"Make it a GIF"` toggle when enabled, save/share, and mandatory Play AI content report dialog.
- **Billing & Build Modes (`build.gradle.kts`, `SubscribeScreen.kt`, `TopUpScreen.kt`, `UpiPicker.kt`, `RazorpayCheckout.kt`, `PlayBilling.kt`)**:
  - **UPI Direct (`-PupiDirect=true`)**: Uses Razorpay custom UI UPI app picker + QR code fallback (`QrSheet.kt`), pre-warms the Razorpay WebView via `RazorpayCheckout.warmUpUpi(context)`, and displays `PayingOverlay` with live progress status during UPI handoff and bank confirmation.
  - **Play Store bundle guard**: `./gradlew bundleRelease -PupiDirect=true` is refused by default unless `-PupiDirectBundle=true` is explicitly passed by the owner. Standard `./gradlew bundleRelease` builds with `UPI_DIRECT = false` (Play Billing + User Choice Razorpay).
  - **Subscription & top-up UX**: Cold-traffic Subscribe screen leads with one dominant trial CTA plus a secondary Day-1 full-plan link underneath (`skip_trial = true`). Paid-trial users who run out of coins see an early-upgrade flow (`canUpgradeFromTrial`). Coin top-ups (`TopUpScreen.kt`, presets + custom ₹100–₹5,000) are gated strictly to active, non-trial, non-cancelled subscribers who are short on coins (`canTopUp`, `canTopUpForTemplate`).

### 4. `autorev/` — Payments & Mandate Orchestrator
- **Backend (`autorev/backend/app/`)**: FastAPI routers (`razorpay_router`, `phonepe_router`, `webhooks_router`, `apps`, `admin`, `auth`, `dashboard`), provider HTTP clients (`api_handler/`), per-cycle collection (`razorpay_billing.py`), and signed outbound webhook delivery (`webhooks.py`). See [`docs/PAYMENT_FLOWS.md`](PAYMENT_FLOWS.md) for the full Razorpay UPI Autopay sequence diagram and the planned Cashfree multi-gateway design.
- **Workers (`autorev/workers/`)**: Celery worker, beat scheduler, and Flower monitor (`docker-compose.worker.yaml`) handling hourly recurring charge collection (`:20`), hourly charge reconciliation (`:40`), and 15-minute unpaid checkout expiry/failure sweeps (`*/15`: `FAILED` after 15m for all-failed attempts, `EXPIRED` after 1h for unattempted checkouts).
- **Migrations**: No Alembic — schema comes from `Base.metadata.create_all()` plus numbered idempotent SQL files in `autorev/backend/migrations/` applied manually with `python migrations/apply.py migrations/NNN_name.sql`.
- **Console (`autorev/frontend/`)**: React 19 + Mantine + TanStack Query.

---

## Modification Playbooks

### Playbook A: Add or Edit a Photo / Travel Template
No Android app release is needed — templates load dynamically from `GET /v1/app/templates`.
1. Edit via the Studio web console (`https://studio.appjs.tech`) or the manage API (`POST /manage/templates`, `PUT /manage/templates/{id}`).
2. When updating via API, always pass `base_version` (optimistic concurrency), `provider` + `model` separately (e.g., `"provider": "gemini"`, `"model": "gemini-nano-banana-3"`), and `cover_upload` / `before_upload` (returned nested under `current` on `GET /manage/templates/{id}`).
3. For Travel tab templates, set `category = "Travel"`; use tag `"trending"` to also surface a template in the main Styles hero carousel, and `"new"` for flagship badges.

### Playbook B: Add or Change a Mobile API Endpoint (`/v1/app/*`)
1. **Update the contract first:** Edit `studio/docs/APPS_API.md`.
2. **Implement in Studio:** Update schemas in `studio/studio/api/schemas.py`, routes in `studio/studio/api/client.py`, `client_auth.py`, or `payments.py`, and business logic in `studio/studio/endusers/`.
3. **Preserve backwards compatibility:** Live Play Store builds cannot be force-upgraded simultaneously. Keep new request fields optional with safe defaults, gate new template capabilities behind `X-App-Features`, and be mindful of shared config fields like `topup_step` (older `0.1.11` uses `step` as its minimum amount, so `topup_step = 1` would show ₹1 on `0.1.11`).
4. **Update Rangpix Android:** Update `restyle/app/src/main/java/com/appjs/restyle/data/Models.kt`, `Api.kt`, `AppViewModel.kt`, and UI screens.
5. **Test both sides** before deploying Studio ahead of the Android release.

### Playbook C: Change Studio Database Schema
1. Edit SQLAlchemy models in `studio/studio/db/tables.py`.
2. Generate migration: `cd studio && uv run alembic revision --autogenerate -m "short_description"`.
3. Inspect the generated file in `studio/migrations/versions/` carefully (verify indexes, constraints, server defaults, and downgrade path).
4. Verify with `uv run alembic heads` (must be a single head) and `uv run pytest tests/test_webhooks_and_migrations.py`.
5. Before deploying to prod, always run `uvx --from fabric fab backup --no-download` before `fab studio`.

### Playbook D: Change Billing, Subscriptions, or Webhooks (`studio` / `autorev`)
1. Read `studio/docs/PAYMENTS_PLAN.md` and `autorev/backend/readme.md` first.
2. Never call live Razorpay/PhonePe APIs in tests: Studio mocks `autorev` with `respx` (`studio/tests/test_payments.py`), and `autorev` replaces Razorpay HTTP with a recorder against `autorev_test` (`autorev/backend/tests/`).
3. Verify idempotency (duplicate webhooks, out-of-order deliveries, retries) and signature verification with automated tests.
4. For `autorev` schema changes, write a numbered idempotent SQL file in `autorev/backend/migrations/` and apply with `migrations/apply.py`.

### Playbook E: Update Studio or `autorev` Frontend Types After Backend Schema Changes
- **Studio (`studio/web/`)**: Dump updated OpenAPI spec to `studio/web/openapi.json`, then run `cd studio/web && npm run gen:api && npm run typecheck && npm run lint && npm test && npm run build`.
- **autorev (`autorev/frontend/`)**: Dump `app.openapi()` to `autorev/frontend/openapi.json` (see `autorev/frontend/readme.md`), then run `cd autorev/frontend && npm run gen:api && npm run typecheck && npm run lint && npm test && npm run build`.

### Playbook F: Modify Rangpix Android & Ship a Production Release
1. Keep UI changes behind `data/` interfaces and show **coins** everywhere (`creditsLabel`).
2. Verify debug and release builds locally (`./gradlew assembleDebug` and `./gradlew assembleRelease -PupiDirect=true`), then smoke-test on a connected device via `adb`.
3. For a Play Store release: bump `versionCode` and `versionName` in `restyle/app/build.gradle.kts`, update `restyle/play-store/listing.md`, build & verify the signed `.aab` (see `docs/TESTING_AND_DEPLOY.md`), and upload in Google Play Console.
