# Testing, Local Dev & Deployment Runbook

Copy-pasteable commands for running the stack locally, running every test/lint suite, and deploying safely to production.

## 1. Local Development Setup

### Prerequisites
- Docker Desktop (for `infra/` Postgres 17 + Redis 7)
- `uv` (Python 3.12 toolchain for `studio/`, `autorev/`, and Fabric)
- Node.js 22+ (for `studio/web/` and `autorev/frontend/`)
- Android Studio (provides bundled JDK at `/Applications/Android Studio.app/Contents/jbr/Contents/Home` and Android SDK at `$HOME/Library/Android/sdk`)

### Start Shared Infrastructure First
```bash
cd infra
cp -n .env.example .env
docker compose up -d          # Postgres :5432 (DB appjs), Redis :6379
```

### Run Studio Locally (Fake AI Provider — Zero Cost)
```bash
cd studio
uv sync
uv run studio db upgrade
ENABLE_FAKE_PROVIDER=true SETUP_TOKEN=dev uv run studio serve --port 8010

# In a second terminal (web console on :5173):
cd studio/web && npm ci && npm run dev
```

### Run `autorev` Locally
> **Port check:** `:8000` may be used by other local projects. Check `lsof -i :8000` before starting `autorev`, and do not stop unrelated containers without asking.
```bash
cd autorev
docker compose up -d                                 # backend :8000, frontend :3000
docker compose -f docker-compose.worker.yaml up -d   # Celery worker, beat, flower :5555
```

### Configure & Run Rangpix Android (`restyle/`)
1. Ensure `restyle/local.properties` exists (gitignored; see `restyle/CLAUDE.md` for keys: `appjs.baseUrl`, `appjs.appKey`, `appjs.release.baseUrl`, `release.storeFile`/`storePassword`/`keyAlias`/`keyPassword`, `firebase.*`, `meta.*`).
2. Emulator reaches host Studio at `http://10.0.2.2:8010`; physical device testing can target live `https://studio.appjs.tech/api` or `adb reverse tcp:8010 tcp:8010`.

### Configure & Run Mirra AI Android (`mirra-android/`)
1. Ensure `mirra-android/local.properties` exists (gitignored; see `mirra-android/CLAUDE.md` for Studio app key, release upload keystore, and Firebase config).
2. Build debug APK with `cd mirra-android && JAVA_HOME="/Applications/Android Studio.app/Contents/jbr/Contents/Home" ./gradlew assembleDebug` (or `./gradlew bundleRelease` for Play Store).

---

## 2. Test & Verification Matrix

### Studio Backend (`studio/`)
Requires `infra/` Postgres running (`cd infra && docker compose up -d postgres`). Tests automatically create throwaway databases and never touch `appjs`.
```bash
cd studio
uv run ruff check .
uv run ruff format --check .
uv run alembic heads                                 # must report a single head (e.g. 0020)
uv run pytest                                        # full suite (fake provider + respx mocks)
uv run pytest tests/test_payments.py                 # targeted billing/trial/top-up tests
uv run pytest tests/test_webhooks_and_migrations.py  # Alembic + webhook tests
```
*(Only run `uv run pytest -m smoke` when explicitly asked — it calls live paid AI providers.)*

### Studio Web Console (`studio/web/`)
```bash
cd studio/web
npm run typecheck && npm run lint && npm test && npm run build
```

### `autorev` Backend (`autorev/backend/`)
Runs real FastAPI routes against `autorev_test` (dropped and recreated each run; **never** point `AUTOREV_TEST_DATABASE_URL` at a real database). Razorpay HTTP calls are replaced by a recorder.
```bash
cd autorev/backend
uv run --python 3.12 --no-project --with-requirements requirements-dev.txt python -m pytest tests
```

### `autorev` Frontend (`autorev/frontend/`)
```bash
cd autorev/frontend
npm run typecheck && npm run lint && npm test && npm run build
```

### Rangpix Android (`restyle/`)
There are no Android unit tests; Gradle compilation, R8 minification, bundle signing verification, and device smoke testing are the verification gates.
```bash
cd restyle
export JAVA_HOME="/Applications/Android Studio.app/Contents/jbr/Contents/Home"
export ANDROID_HOME="$HOME/Library/Android/sdk"

# Fast debug check
./gradlew assembleDebug

# Sideloadable UPI Direct release APK (version suffix -upi)
./gradlew assembleRelease -PupiDirect=true

# Standard Google Play bundle (Play Billing + User Choice Razorpay)
./gradlew bundleRelease

# UPI Direct Play bundle (ONLY when owner explicitly approves Play policy risk)
./gradlew bundleRelease -PupiDirect=true -PupiDirectBundle=true
```

Verify the signed `.aab` and `BuildConfig` before uploading to Play Console:
```bash
"$JAVA_HOME/bin/jarsigner" -verify restyle/app/build/outputs/bundle/release/app-release.aab
grep -E "UPI_DIRECT|VERSION_CODE|VERSION_NAME" \
  restyle/app/build/generated/source/buildConfig/release/com/appjs/restyle/BuildConfig.java
```

Install on a connected phone via `adb`:
```bash
adb devices
adb install -r restyle/app/build/outputs/apk/release/app-release.apk
# Note: if a Play Store copy is installed, adb fails with INSTALL_FAILED_UPDATE_INCOMPATIBLE.
# Uninstall the Play copy first: adb uninstall com.appjs.restyle
```

---

## 3. Production Deployment Runbook (`fabfile.py`)

Production runs on `ppathak@143.110.178.170` (`~/appjs`, Docker Compose).

### Health & Inspection Commands
```bash
uvx --from fabric fab check                               # verify SSH, Docker, disk space
uvx --from fabric fab ps                                  # status of infra, studio, autorev, workers
uvx --from fabric fab logs studio --service api --lines 50
uvx --from fabric fab logs studio --service migrate --lines 40
```

> **Important (`_rsync_repo` fallback):** The prod server has no GitHub SSH deploy key, so `fabfile.py`'s `_update_code()` falls back to `rsync --delete` from your **local working copy**. Always check out and pull clean `main` locally before deploying, and remove `~/appjs/restyle/local.properties` on the server after `fab studio` so local keystore secrets do not sit on the VPS.

### Deploy Studio (with DB Backup & Migration Verification)
```bash
# 1. Sync local main cleanly
git status --short && git checkout main && git pull --ff-only origin main && git log -1 --oneline

# 2. Take a server-side Postgres backup before running migrations
uvx --from fabric fab backup --no-download
ssh -o BatchMode=yes ppathak@143.110.178.170 "ls -lht ~/appjs-backups/appjs-*.dump | head -3"

# 3. Build images, run Alembic migrate service, and restart api/worker/web
uvx --from fabric fab studio
ssh -o BatchMode=yes ppathak@143.110.178.170 "rm -f ~/appjs/restyle/local.properties"

# 4. Verify migration, containers, and live API
uvx --from fabric fab logs studio --service migrate --lines 40
uvx --from fabric fab ps
ssh -o BatchMode=yes ppathak@143.110.178.170 \
  "cd ~/appjs/infra && docker compose exec -T postgres psql -U postgres -d appjs -c 'SELECT version_num FROM studio.alembic_version;'"

APP_KEY=$(grep '^appjs.appKey=' restyle/local.properties | cut -d= -f2-)
curl -fsS -H "X-App-Key: $APP_KEY" https://studio.appjs.tech/api/v1/app | head -c 400
```

### Deploy `autorev`
1. If new SQL migrations exist in `autorev/backend/migrations/`, take a backup (`fab backup --no-download`) and apply them via `migrations/apply.py` inside the container.
2. Run `uvx --from fabric fab autorev` (runs `.env` preflight checks before restarting backend, frontend, and Celery workers).
3. Verify `fab ps` and `fab logs autorev --service backend --lines 40`.

### Ship a Rangpix Android Production Release
1. Confirm backend changes are already deployed and backwards-compatible (check `topup_step` in live `GET /v1/app` so older live builds do not show unexpected minimums).
2. Bump `versionCode` and `versionName` in `restyle/app/build.gradle.kts` and commit/push on `main`.
3. Build the release `.aab` (confirming with the owner whether standard `bundleRelease` or `-PupiDirect=true -PupiDirectBundle=true` is required) and verify with `jarsigner -verify` and `BuildConfig.java`.
4. Sync any listing / release notes changes in `restyle/play-store/listing.md` (no hardcoded prices, coin amounts, trial lengths, or third-party brand names).
5. Upload the signed `.aab` in Google Play Console (**Rangpix: AI Styles → Test and release → Production → Create new release**), check **Preview and confirm** for zero errors, and submit via **Publishing overview**.
