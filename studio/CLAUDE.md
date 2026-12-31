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
  Razorpay or PhonePe. `docs/PAYMENTS_PLAN.md` has the design and go-live runbook (section 8). Razorpay
  UPI Autopay subscriptions, paid trials, Day-1 / early-upgrade (`skip_trial`), one-time coin top-ups,
  signed webhooks, and worker reconciliation are live in production; PhonePe remains non-production.
  - `studio/endusers/payments.py` does checkout (including `skip_trial` for Day-1 full plan or early upgrade
    from an active paid trial, cancelling/revoking the old trial mandate only after the new mandate reaches
    `ACTIVE`), order status, cancel, `POST /v1/webhooks/autorev` (routes in `api/payments.py`, tables
    `payment_orders` / `payment_events`), and `reconcile` (also `studio payments reconcile`).
  - `studio/endusers/topups.py` (`CreditTopUps`) handles one-time coin top-ups (`topup_step`, `topup_max`,
    `topup_credit_price_minor`).
  - `studio/endusers/billing.py` manages plans, subscriptions, and trial anti-abuse (`trial_claims` table,
    Alembic head `0019_trial_claims.py`, storing one-way per-app SHA-256 hashes of `google_sub`, normalized
    `email`, and canonical E.164 `phone` so account deletion + re-signup cannot claim a second trial).
  - Tests mock autorev with `respx` (`tests/test_payments.py`); never call a running autorev or a gateway
    from tests. Locally, the order-status poll activates a checkout when autorev's webhooks can't reach you.
  - `studio/endusers/unlimited.py` runs an unlimited plan's limits (rolling hours and a day in India time, per plan,
    set in the console). Runs it covers cost 0 credits and are marked `jobs.unlimited`; failed ones don't count.
  - Android can also sell plans through Google Play Billing (`studio/endusers/google_play.py`, `payments.play`,
    section 9 of PAYMENTS_PLAN): purchase tokens are always re-read from the Play Developer API, never trusted,
    and Razorpay payments made through Play's choice screen are reported to Google (`play_external_transactions`).
    Tests mock Google with `respx` (`tests/test_google_play.py`).
  - Webhooks are applied once per `delivery_id` and may arrive late or twice: check the subscription's
    current state before changing it, and keep credit grants on the ledger's idempotent keys.
