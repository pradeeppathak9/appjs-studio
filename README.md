# appjs

The AppJs platform: two independent services and the first client app (Android and web), in one repository.

| Folder | Service | What it does | Stack |
|---|---|---|---|
| [`infra/`](infra/) | Shared infrastructure | Postgres (schema + role per app), Redis, Caddy (HTTPS, servers) | Docker Compose |
| [`website/`](website/) | APPJS Technologies website | Company landing page served at `appjs.tech` by Caddy | Static HTML / CSS |
| [`studio/`](studio/) | AppJs Studio | Template-driven image/video generation, app users, credits and plans, admin console, and the per-app API (`/v1/app/*`) for mobile clients such as Restyle | Python (uv, FastAPI, async SQLAlchemy, Alembic) + `web/` React 19 / Mantine / Vite |
| [`restyle/`](restyle/) | **Rangpix** (Android) | The first app on Studio (package `com.appjs.restyle`, slug `restyle-ai`): pick a style or Travel destination, add a photo, get the restyled image; calls Studio's `/v1/app/*` | Kotlin, Jetpack Compose, Gradle |
| [`restyle-web/`](restyle-web/) | Restyle (web), not deployed since 2026-12-25 | The same app in the browser: sign in, pick a style, upload, download; its nginx proxies `/v1/app/*` to Studio | React 19 / Vite / TanStack Query, nginx |
| [`autorev/`](autorev/) | autorev | Subscription billing over Razorpay and PhonePe (UPI Autopay), with signed webhooks to client apps | `backend/` FastAPI (requirements.txt), `workers/` Celery (Redis broker), `frontend/` React 19 / Mantine / Vite |

They share nothing at build time: each keeps its own toolchain, Dockerfiles, `docker-compose` files,
`.env` (Restyle: `local.properties`), tests and README.

## Documentation

- [`AGENTS.md`](AGENTS.md) — cross-agent quickstart, codebase map, and non-negotiable rules
- [`docs/ARCHITECTURE.md`](docs/ARCHITECTURE.md) — system topology diagram, component breakdown, and modification playbooks
- [`docs/PAYMENT_FLOWS.md`](docs/PAYMENT_FLOWS.md) — end-to-end Razorpay UPI Autopay & top-up workflow + Cashfree multi-gateway architecture plan
- [`docs/INTERNATIONAL_ANDROID_PLAN.md`](docs/INTERNATIONAL_ANDROID_PLAN.md) — checklist and architecture plan for launching Rangpix Android internationally
- [`docs/TESTING_AND_DEPLOY.md`](docs/TESTING_AND_DEPLOY.md) — local dev setup, test commands, and production deploy/release runbook
- [`studio/docs/APPS_API.md`](studio/docs/APPS_API.md) — mobile client `/v1/app/*` contract
- Per-service guides: [`infra/CLAUDE.md`](infra/CLAUDE.md), [`studio/CLAUDE.md`](studio/CLAUDE.md), [`restyle/CLAUDE.md`](restyle/CLAUDE.md), [`autorev/CLAUDE.md`](autorev/CLAUDE.md)

## Run

```bash
cd infra && cp -n .env.example .env && docker compose up -d   # Postgres :5432, Redis :6379
cd studio && docker compose up -d --build        # api :8010, web :8080
cd autorev && docker compose up -d               # backend :8000, frontend :3000
cd autorev && docker compose -f docker-compose.worker.yaml up -d   # workers, beat, flower :5555
```

[`infra/`](infra/) holds the shared services: one Postgres with a database `appjs` and a schema + role
per app (`studio`, `autorev`; each sees only its own), Redis (also autorev's Celery broker), and Caddy for HTTPS on servers. RabbitMQ is disabled for now.
Start it first; the apps join its Docker network `appjs`.

## Deploy

[`fabfile.py`](fabfile.py) deploys to a server over SSH with Fabric. Put the host in `TARGETS` (or set
`APPJS_HOST` / `APPJS_USER`), then:

```bash
uvx --from fabric fab -l                 # list tasks
uvx --from fabric fab check              # SSH works, Docker is there
uvx --from fabric fab bootstrap          # first time: clone, create .env files (edit them on the server)
uvx --from fabric fab deploy             # infra, then studio, then autorev (--no-with-autorev skips autorev)
uvx --from fabric fab logs studio --service api --follow
uvx --from fabric fab backup             # pg_dump of every schema, downloaded to ./backups
```

## How they connect

Studio's paid plans and one-time coin top-ups run through `autorev` (see [`studio/docs/PAYMENTS_PLAN.md`](studio/docs/PAYMENTS_PLAN.md) and [`docs/ARCHITECTURE.md`](docs/ARCHITECTURE.md)): Studio asks `autorev` to start a Razorpay UPI Autopay subscription or one-time payment order, and `autorev`'s signed webhooks (`POST /v1/webhooks/autorev`) plus Studio's periodic worker reconciliation activate plans, grant credits, and handle cancellations/revocations.

## History

This repository started on 2026-11-23 from a snapshot of both projects, and replaced the earlier
single-service contents of github `appjs-studio` (where it now lives). Earlier history: autorev's is
on github `autorev`; both projects' last pre-monorepo state is branch `wip/pre-monorepo`.
