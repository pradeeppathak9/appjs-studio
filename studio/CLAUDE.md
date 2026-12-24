# appjs-studio

Template-driven image/video generation across hosted providers, with a web console and a per-app
API for mobile clients. The README is the reference; `docs/PLAN.md` explains design decisions.

## Layout

- `studio/` is the Python package (CLI entry `studio`, `cli.py`).
  - `api/` FastAPI routes · `auth/` console users, sessions, tokens · `apps/` app workspaces + app keys
  - `endusers/` app end users (phone OTP / Google sign-in, credits, plans) · `templates/` versioned templates
  - `jobs/` async job queue + worker · `providers/` Gemini / OpenAI / fal / OpenRouter / fake (fal + OpenRouter model lists in `providers/*.yaml`) · `storage/`, `media/`
  - `db/tables.py` is the schema source of truth; `migrations/` holds Alembic
- `web/`: React 19 + TS + Mantine + TanStack Query console. `web/e2e/` holds Playwright tests.
- `tests/`: pytest; `tests/smoke/` calls real providers (marker `smoke`, needs keys).
- `docs/APPS_API.md` is the contract for app clients such as `../restyle` and `../restyle-web`. Change it together with
  the `/v1/app/*` routes, never separately.

## Commands

```bash
uv sync && (cd ../infra && docker compose up -d postgres) && uv run studio db upgrade   # Postgres is in ../infra
ENABLE_FAKE_PROVIDER=true SETUP_TOKEN=dev uv run studio serve --port 8010   # API + in-process worker
cd web && npm ci && npm run dev                                               # :5173

uv run ruff check . && uv run ruff format --check . && uv run pytest         # needs compose db
cd web && npm run typecheck && npm run lint && npm test && npm run build
```

## Rules

- Use `ENABLE_FAKE_PROVIDER=true` for local work and tests. Don't call real providers (they cost money)
  unless asked; `pytest -m smoke` is the only place that does.
- Migrations: edit `studio/db/tables.py` → `uv run alembic revision --autogenerate -m "..."` → read and
  fix the generated file → `uv run pytest tests/test_webhooks_and_migrations.py`.
- Every template save makes a new version, and jobs record the version they used. Never mutate a
  saved version in place.
- Ruff: line length 110, py312, rules E F I B UP ASYNC. pytest runs asyncio in auto mode with a
  session loop.
- After changing API schemas, regenerate the web types: `web/openapi.json` → `npm run gen:api`.
- Payments go through `../autorev`, which holds the gateway keys and test/live mode; Studio never calls
  Razorpay or PhonePe. `docs/PAYMENTS_PLAN.md` has the design and phases: Razorpay works end to end in
  test mode with restyle-web (P1, P2); Android checkout and PhonePe (P3) are open. P4 has begun:
  reconciliation is built and section 8 is the go-live runbook; autorev deploys again with `fab deploy`.
  - `studio/endusers/payments.py` does checkout, order status, cancel and the `POST /v1/webhooks/autorev`
    receiver (routes in `api/payments.py`, tables `payment_orders` / `payment_events`), plus `reconcile`,
    the worker's periodic check with autorev for missed webhooks (also `studio payments reconcile`). Each app stores
    its autorev app id plus an encrypted API key and webhook secret; the server setting is `AUTOREV_URL`.
  - Tests mock autorev with `respx` (`tests/test_payments.py`); never call a running autorev or a gateway
    from tests. Locally, the order-status poll activates a checkout when autorev's webhooks can't reach you.
  - Android sells plans through Google Play Billing (`studio/endusers/google_play.py`, `payments.play`, section 9
    of PAYMENTS_PLAN): purchase tokens are always re-read from the Play Developer API, never trusted, and a
    Razorpay payment made through Play's billing choice screen is reported to Google
    (`play_external_transactions`). Tests mock Google with `respx` (`tests/test_google_play.py`).
  - Webhooks are applied once per `delivery_id` and may arrive late or twice: check the subscription's
    current state before changing it, and keep credit grants on the ledger's idempotent keys.
