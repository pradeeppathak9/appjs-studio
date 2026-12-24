# Deploying AppJs Studio

Three images, built on the server from the repo checkout and run there.

| Image | From | Runs |
|---|---|---|
| `appjs-studio-api` | `studio/Dockerfile` | `migrate` (once per start), `api`, `worker` |
| `appjs-studio-web` | `studio/web/Dockerfile` | the console (nginx), which also proxies `/v1` to the API |
| `restyle-web` | `restyle-web/Dockerfile` | the Restyle web app (nginx), which proxies only `/v1/app` to the API |

The server runs [`../../infra`](../../infra) first (shared Postgres, Redis, and Caddy for
HTTPS on `STUDIO_DOMAIN` and `RESTYLE_DOMAIN`), then [`docker-compose.prod.yaml`](docker-compose.prod.yaml)
(Studio's api, worker and console, and the Restyle web app), which joins infra's `appjs` network. Only
ports 80 and 443 are open.

## 1. Build (the server)

The images have plain local names and never go to a registry, so they must be built on the server that
runs them. `fab studio` does this step and the restart. By hand:

```bash
cd ~/appjs
TAG=$(date +%Y-%m-%d)-$(git rev-parse --short HEAD)

docker build -t appjs-studio-api:$TAG -t appjs-studio-api:latest studio
docker build -t appjs-studio-web:$TAG -t appjs-studio-web:latest studio/web
docker build -t restyle-web:$TAG -t restyle-web:latest restyle-web
```

## 2. First start (the server)

Needs Docker with the compose plugin, and DNS A records for both domains pointing at the server.

```bash
git clone git@github.com:pradeeppathak9/appjs-studio.git ~/appjs

# 1. infra: Postgres (role + schema per app), Redis, Caddy
cd ~/appjs/infra
cp .env.example .env && chmod 600 .env
nano .env           # long random passwords, APP_DB_CREATEDB=false, STUDIO_DOMAIN, RESTYLE_DOMAIN
docker compose --profile edge up -d

# 2. Studio and the Restyle web app
cd ~/appjs/studio/deploy
cp env.example .env && chmod 600 .env
nano .env           # STUDIO_DB_PASSWORD (= infra's), SECRETS_KEY, OTP_SECRET, SETUP_TOKEN, keys
mkdir -p data && sudo chown 10001:10001 data      # the image's app user writes uploads and results here

# build the images (step 1), then:
docker compose -f docker-compose.prod.yaml up -d
docker compose -f docker-compose.prod.yaml ps
```

Open `https://STUDIO_DOMAIN/setup`, enter `SETUP_TOKEN`, create the admin. Then remove `SETUP_TOKEN` from
`.env` and run `up -d` again.

Mobile apps use `https://STUDIO_DOMAIN` as their base URL (Restyle: `appjs.baseUrl` in `local.properties`):
the console's nginx forwards `/v1/app/*` to the API.

The Restyle web app is at `https://RESTYLE_DOMAIN`. Set `RESTYLE_APP_KEY` (the restyle-ai app key) in
`.env`. For "Continue with Google" there, add `https://RESTYLE_DOMAIN` to the Google OAuth Web
client's **Authorized JavaScript origins** (Google Cloud → Credentials).

## 3. Deploy a new version

On the server: `git pull`, step 1 again (a new `TAG`), then:

```bash
cd ~/appjs/studio/deploy
docker compose -f docker-compose.prod.yaml up -d      # migrate runs before api and worker start
```

`fab studio` does all of this. Pin a version by setting `TAG=` in `.env` instead of `latest`; set it
back to roll back (that tag must still be on the server). Migrations only go forward, so rolling back across a migration needs a database restore.

## Operate

```bash
docker compose -f docker-compose.prod.yaml logs -f api worker        # logs
docker compose -f docker-compose.prod.yaml exec api studio users reset-password --email you@example.com
docker compose -f docker-compose.prod.yaml up -d --scale worker=3   # more workers

# backup: the database and ./data (uploads, inputs, generated images) go together
(cd ~/appjs/infra && docker compose exec -T postgres pg_dump -U postgres -n studio appjs) | gzip > db-$(date +%F).sql.gz
tar czf data-$(date +%F).tgz data
```

With `ASSET_STORE=s3` the files are in the bucket, not in `./data`: see "Backups" in
[docs/STORAGE.md](../docs/STORAGE.md).

Keep `SECRETS_KEY` and `OTP_SECRET` stable: a new `SECRETS_KEY` makes every saved credential (apps'
MSG91 and provider keys) unreadable.
