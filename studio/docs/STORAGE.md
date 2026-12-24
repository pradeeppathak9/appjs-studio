# Asset storage: local disk or an S3-compatible bucket

Studio keeps three kinds of files, under the same keys in either store:

| Key | What | Written by |
|---|---|---|
| `assets/<job_id>/<attempt>-<idx>.<ext>` | generated images and videos | worker |
| `inputs/<job_id>/<slot>.<ext>` | photos users send with a template call (often faces) | API |
| `uploads/<upload_id>.<ext>` | creators' reference images and template covers | API |
| `tmp/` | downloads still in progress, a job's input copies for providers | always local, `DATA_DIR/tmp` |

`ASSET_STORE=local` (the default) keeps everything under `DATA_DIR`. `ASSET_STORE=s3` puts the first
three in a bucket (Cloudflare R2, Backblaze B2, AWS S3, MinIO, ...) and keeps only `tmp/` on disk.
Code: `studio/storage/` (`local.py`, `s3.py`, `make_store` in `__init__.py`; `tools.py` is the
`studio storage` commands).

## How files are served

The API routes do not change: `GET /v1/app/assets/{id}`, `/v1/app/inputs/{id}`,
`/v1/app/templates/{slug}/cover`, `/v1/assets/{id}`, `/v1/inputs/{id}`, `/v1/apps/{id}/uploads/{id}`
check access exactly as before. Then:

- local: the API streams the file (`200`).
- s3: the API answers `307` to a **presigned GET URL** on the private bucket, valid
  `S3_URL_EXPIRY_S` (default 3600 s), carrying the file's content type and `inline; filename=...`.
  The redirect itself may be cached for 5 minutes (`Cache-Control: private, max-age=300`).
- s3 with `S3_PUBLIC_BASE_URL`: assets and uploads redirect to `<base>/<key>` (a public custom domain
  or CDN in front of the bucket; stable URLs that browsers and the CDN cache). **Input photos always
  get presigned URLs**, so a user's photo is never on a permanent public URL. Keys contain random UUIDs,
  but anyone who has an asset URL can open it while it exists: only set this if that's acceptable.

Clients:
- Android (`../restyle`, OkHttp) follows redirects by default and drops `Authorization` when the host
  changes. Nothing to change.
- The console (`web/`) shows files with `<img>` / `<video>` tags, which follow redirects. Nothing to change.
- restyle-web fetches images with `fetch()` and its headers (`X-App-Key`, `X-Device-Id`,
  `Authorization`). The browser follows the redirect cross-origin, drops `Authorization`, and sends a
  CORS preflight to the bucket for the other headers. **The bucket needs a CORS rule** (below), or the
  images fail to load in the web app. Check this on staging before switching production.

## Setting up Cloudflare R2

Done by hand in the Cloudflare dashboard (Studio never creates buckets or keys):

1. Storage & databases → R2 → Overview. The first time, complete the R2 checkout.
2. Create bucket: name `appjs-studio`, location hint Asia-Pacific, default storage class Standard. Don't
   pick a jurisdiction. Leave the public development URL and custom domains off, so the bucket stays private.
3. Bucket → Settings → CORS policy → Add CORS policy → JSON (for restyle-web; use your real RESTYLE_DOMAIN,
   `https://restyle.appjs.tech` in production, without a slash at the end):

   ```json
   [
     {
       "AllowedOrigins": ["https://<RESTYLE_DOMAIN>"],
       "AllowedMethods": ["GET", "HEAD"],
       "AllowedHeaders": ["x-app-key", "x-device-id", "accept", "authorization"],
       "MaxAgeSeconds": 3600
     }
   ]
   ```

   Add `http://localhost:5180` while testing restyle-web locally against the bucket.
4. Bucket → Settings → Object lifecycle rules: the rule under "Lifecycle" below.
5. R2 → Overview → Account Details → API Tokens → Manage → Create Account API token: **Object Read &
   Write**, applied to that bucket only. The next page shows the Access Key ID, the Secret Access Key (only
   this once) and the S3 endpoint.
6. In Studio's `.env` (on the server: `studio/deploy/.env`; never commit it):

   ```bash
   ASSET_STORE=local            # s3 when you switch, see below
   S3_BUCKET=appjs-studio
   S3_ENDPOINT_URL=https://<account id>.r2.cloudflarestorage.com   # without the bucket name
   S3_REGION=auto
   S3_ACCESS_KEY_ID=...
   S3_SECRET_ACCESS_KEY=...
   # S3_PUBLIC_BASE_URL=https://img.<your domain>
   # S3_URL_EXPIRY_S=3600
   ```

   Both the api and the worker need these (in prod they share `.env`). Keep the `./data` volume: `tmp/`
   is still there.
7. Optional CDN, later: bucket → Settings → Custom domains → connect e.g. `img.<your domain>`, then set
   `S3_PUBLIC_BASE_URL=https://img.<your domain>`. **A custom domain opens the whole bucket**, input photos
   included, to anyone who has or guesses a key (keys contain random UUIDs); see the trade-off above.

Downloads from R2 are free. Storage is $0.0185 per GB a month after the first 10 GB, and requests are free
up to 1 million writes and 10 million reads a month (checked December 2026,
[pricing](https://developers.cloudflare.com/r2/pricing/)).

`s3.py` lists with ListObjects and deletes files one by one, instead of ListObjectsV2 and the batch call,
because S3-compatible stores differ on those two.

Other providers: AWS S3 → leave `S3_ENDPOINT_URL` unset and set `S3_REGION=ap-south-1`; Backblaze B2 →
`S3_ENDPOINT_URL=https://s3.<region>.backblazeb2.com`, `S3_REGION=<region>`; MinIO → its URL.

## Moving from `data/` to the bucket

On the server, in `studio/deploy/`, with an image that has the `studio storage` commands. They use the
`S3_*` settings whatever `ASSET_STORE` says, so everything up to step 3 leaves the running site alone.

```bash
alias dc='docker compose -f docker-compose.prod.yaml'

# 1. try the bucket: write, read, presigned URL, privacy, CORS, delete (its own throwaway files only)
dc run --rm --no-deps api studio storage check --origin https://restyle.appjs.tech

# 2. copy the files; ./data is not changed
dc run --rm --no-deps api studio storage upload --dry-run
dc run --rm --no-deps api studio storage upload

# 3. switch: set ASSET_STORE=s3 in .env, then
dc up -d api worker

# 4. copy what was written between steps 2 and 3 (skips what is already there)
dc run --rm --no-deps api studio storage upload
```

5. Open a few old generations and template covers in the console and in restyle-web, and make a new one.
6. Keep `./data` until you're confident, then remove everything in it but `tmp/`. Until then, a photo
   deleted from the bucket (by a person or the lifecycle rule) still has its old copy in `./data`.
   Don't run `upload` again after step 4: it would put such files back.

Database rows store keys (`assets.path`, `job_inputs.path`, `uploads.path`), not full paths, so
nothing in Postgres changes. To go back: copy the bucket into `./data` with [rclone](https://rclone.org)
(a remote of type `s3`, provider `Cloudflare`, with the keys and endpoint above, then
`rclone copy r2:appjs-studio ./data`; files owned by 10001:10001), set `ASSET_STORE=local` and run
`dc up -d api worker`.

## Backups

`fab backup` dumps the database and `./data`; once on a bucket the files are no longer in that backup.
R2 stores files durably, but a delete is final. Copy `assets/` and `uploads/` somewhere else from time to
time, e.g. with `rclone sync`; leave out `inputs/`, or the copy keeps users' photos past the 30 days below.

## Lifecycle: deleting old input photos

Input photos are only needed while a job runs (and for "My creations" to show what was sent). A rule
that deletes `inputs/` after **30 days** (decided 2026-11-26) limits how long users' faces are kept:

R2 → bucket → Settings → Object lifecycle rules → Add rule: name `expire-inputs`, prefix `inputs/`,
action "Delete uploaded objects after **30** days". Or with any S3 API client:

```json
{
  "Rules": [
    {"ID": "expire-inputs", "Status": "Enabled", "Filter": {"Prefix": "inputs/"},
     "Expiration": {"Days": 30}},
    {"ID": "abort-multipart", "Status": "Enabled", "Filter": {"Prefix": ""},
     "AbortIncompleteMultipartUpload": {"DaysAfterInitiation": 1}}
  ]
}
```

Files copied from `./data` count as new on the day they are copied.

Never put `assets/` or `uploads/` in it: uploads are template covers and reference images that live
until a template stops using them. After 30 days, `inputs[].url` of older jobs returns `404` from the
bucket; clients should show a placeholder. The privacy policy should say input photos are kept for
30 days.

## Tests

`uv run pytest` runs on the local store, plus `tests/test_s3_store.py` against moto's S3 server on
localhost (no network, no keys). `STUDIO_TEST_ASSET_STORE=s3 uv run pytest` runs the whole suite with
the S3 store, following the API's redirects to moto.
