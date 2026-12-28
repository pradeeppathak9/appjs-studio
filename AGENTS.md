# AGENTS.md — AppJs Platform Monorepo

Cross-agent navigation and rules for the **AppJs** monorepo (`appjs-studio`). Read this first, then open the service-specific `CLAUDE.md` and the deep-dive guides in `docs/`.

## Monorepo Overview

| Folder | Component | Purpose | Stack | Local Port(s) | Prod / URL | Local Guide |
|---|---|---|---|---|---|---|
| `infra/` | Shared Infrastructure | Postgres 17 (`appjs` DB, schema + role per app), Redis 7, Caddy 2 HTTPS | Docker Compose | Postgres `:5432`, Redis `:6379` | Edge HTTPS (`appjs` network) | [`infra/CLAUDE.md`](infra/CLAUDE.md) |
| `studio/` | AppJs Studio | Template-driven AI image/video generation, end-user auth, credits, plans, top-ups, admin console, `/v1/app/*` mobile API | Python 3.12 (`uv`, FastAPI, SQLAlchemy, Alembic) + `web/` React 19 / Mantine / Vite | API `:8010`, Web `:5173` / `:8080` | `https://studio.appjs.tech` | [`studio/CLAUDE.md`](studio/CLAUDE.md) |
| `restyle/` | **Rangpix** (Android) | Consumer AI photo & travel app (`com.appjs.restyle`, Studio slug `restyle-ai`) talking to Studio `/v1/app/*` | Kotlin, Jetpack Compose, Material 3, Gradle | Device / Emulator | Google Play (`com.appjs.restyle`) | [`restyle/CLAUDE.md`](restyle/CLAUDE.md) |
| `autorev/` | autorev Payments | Recurring subscription billing (UPI Autopay / Razorpay, PhonePe), one-time orders, signed outbound webhooks | FastAPI (`requirements*.txt`), Celery + Redis, `frontend/` React 19 / Mantine | API `:8000`, Web `:3000`, Flower `:5555` | Internal / `AUTOREV_DOMAIN` | [`autorev/CLAUDE.md`](autorev/CLAUDE.md) |
| `website/` | Company Site | APPJS Technologies landing, privacy, terms, account deletion pages | Static HTML / CSS | — | `https://appjs.tech` | [`website/CLAUDE.md`](website/CLAUDE.md) |
| `restyle-web/` | Restyle Web *(retired)* | Legacy web client (not deployed since 2026-12-25; domain redirects to Play Store) | React 19 / Vite / nginx | `:5180` | Retired | [`restyle-web/CLAUDE.md`](restyle-web/CLAUDE.md) |
| `fabfile.py` | Ops & Deployment | SSH + Docker Compose deploy, DB backups, logs, container status | Fabric (`uvx --from fabric fab`) | — | `143.110.178.170` (`~/appjs`) | [`docs/TESTING_AND_DEPLOY.md`](docs/TESTING_AND_DEPLOY.md) |

## Read Next

- **System architecture & "How to Modify X" playbooks:** [`docs/ARCHITECTURE.md`](docs/ARCHITECTURE.md)
- **Payment workflows (live Razorpay + planned Cashfree multi-gateway):** [`docs/PAYMENT_FLOWS.md`](docs/PAYMENT_FLOWS.md)
- **International Android launch plan (Play Billing, auth, templates, compliance):** [`docs/INTERNATIONAL_ANDROID_PLAN.md`](docs/INTERNATIONAL_ANDROID_PLAN.md)
- **Local dev, test commands, verification & deploy runbook:** [`docs/TESTING_AND_DEPLOY.md`](docs/TESTING_AND_DEPLOY.md)
- **Mobile client API contract (`/v1/app/*`):** [`studio/docs/APPS_API.md`](studio/docs/APPS_API.md)
- **Payments design & go-live runbook:** [`studio/docs/PAYMENTS_PLAN.md`](studio/docs/PAYMENTS_PLAN.md) and [`autorev/backend/readme.md`](autorev/backend/readme.md)

## Fast Codebase Navigation Map

### Studio (`studio/`)
- **API routes:** `studio/studio/api/` (`client.py` & `client_auth.py` for `/v1/app/*`, `payments.py` for subscriptions/top-ups/webhooks, `admin.py` & `admin_endusers.py` for `/v1/admin/*`, `templates.py` for `/manage/templates`, `generations.py`, `assets.py`, `schemas.py`)
- **Database schema & migrations:** `studio/studio/db/tables.py` (source of truth) · `studio/migrations/versions/` (Alembic; head `0019_trial_claims.py`)
- **End-user auth, credits & billing:** `studio/studio/endusers/` (`service.py`, `google.py`, `firebase.py`, `sms.py`, `credits.py`, `billing.py`, `payments.py`, `topups.py`, `google_play.py`, `reports.py`)
- **Templates, jobs & providers:** `studio/studio/templates/`, `studio/studio/jobs/`, `studio/studio/providers/` (`gemini`, `openai`, `fal`, `openrouter`, `fake`), `studio/studio/media/`, `studio/studio/storage/`
- **Web console:** `studio/web/` (React 19 + Mantine + TanStack Query; OpenAPI types from `studio/web/openapi.json`)
- **Deploy compose:** `studio/deploy/docker-compose.prod.yaml`

### Rangpix Android (`restyle/`)
- **Build & signing config:** `restyle/app/build.gradle.kts`, `restyle/gradle/libs.versions.toml`, `restyle/local.properties` *(gitignored)*
- **App state & navigation:** `restyle/app/src/main/java/com/appjs/restyle/MainActivity.kt`, `AppViewModel.kt`
- **Data layer:** `restyle/app/src/main/java/com/appjs/restyle/data/` (`Api.kt`, `Models.kt`, `LocalStore.kt`, `GoogleAuth.kt`, `FirebasePhoneAuth.kt`, `RazorpayCheckout.kt`, `PlayBilling.kt`, `MetaEvents.kt`, `Services.kt`)
- **Screens:** `restyle/app/src/main/java/com/appjs/restyle/ui/screens/` (`SplashScreen.kt`, `AuthScreens.kt`, `HomeScreen.kt`, `CreateScreens.kt`, `SubscribeScreen.kt`, `TopUpScreen.kt`, `UpiPicker.kt`, `QrSheet.kt`)
- **Play Store copy:** `restyle/play-store/listing.md`

### autorev (`autorev/`)
- **API & billing core:** `autorev/backend/app/router/`, `api_handler/`, `models/`, `razorpay_billing.py`, `webhooks.py`
- **SQL migrations (no Alembic):** `autorev/backend/migrations/` (applied with `python migrations/apply.py migrations/NNN_name.sql`)
- **Workers:** `autorev/workers/` (`docker-compose.worker.yaml`)
- **Console:** `autorev/frontend/` (React 19 + Mantine)

### Infra & Deploy (`infra/`, `fabfile.py`)
- **Compose & edge routing:** `infra/docker-compose.yaml`, `infra/caddy/Caddyfile`, `infra/postgres/scripts/add-app.sh`
- **Deployment tasks:** `fabfile.py` (`fab check`, `fab backup`, `fab studio`, `fab autorev`, `fab deploy`, `fab ps`, `fab logs`)

## Non-Negotiable Rules & Invariants

1. **Service isolation:** Run commands inside each service folder (`cd studio`, `cd autorev`, `cd restyle`). Never add a shared root package; services communicate strictly over HTTP and webhooks.
2. **Money movement safety:** Never call live Razorpay or PhonePe endpoints in tests or local dev. Never modify idempotency keys, webhook signature verification, or retry logic in `autorev` or `studio/studio/endusers/{payments,topups,billing}.py` without tests proving before/after behavior.
3. **Database isolation:** Each service connects to Postgres database `appjs` using its own schema and login role (`studio`, `autorev`) — never the `postgres` superuser. Never point tests at `appjs` (`studio` tests use throwaway DBs; `autorev` tests drop/recreate `autorev_test`).
4. **No paid AI calls in local dev/tests:** Always set `ENABLE_FAKE_PROVIDER=true` when running Studio locally. Only `pytest -m smoke` calls real AI providers.
5. **Backwards-compatible mobile API:** Change `studio/docs/APPS_API.md` together with `/v1/app/*` routes, then update `restyle/`. Keep backend changes compatible with older live Rangpix builds on Play Store (e.g., `X-App-Features` gating, `topup_step` behavior on `0.1.11` vs `0.1.12`).
6. **Android UI & release rules:**
   - Always show **coins** to users (`creditsLabel`), never "credits".
   - Keep UI behind `data/` interfaces; don't hardcode template slugs in screens.
   - Never bump Android toolchain versions (`minSdk 29`, `compileSdk`/`targetSdk 37`, AGP `9.4.1`, Gradle `9.8.2`, Kotlin `2.4.21`) as a side effect.
   - Never pass `-PupiDirectBundle=true` unless explicitly requested by the owner.
7. **Secrets hygiene:** Never commit `.env` files, `restyle/local.properties`, keystores, or tokens. When `fab studio` deploys via `_rsync_repo`, remove `~/appjs/restyle/local.properties` on the server if copied.
8. **Commit prefixes:** Prefix commits with the area touched: `studio: ...`, `restyle: ...`, `autorev: ...`, `infra: ...`, `website: ...`, `docs: ...`.
