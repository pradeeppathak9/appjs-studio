# Plan: subscriptions through autorev

Status: P1 and P2 built for Razorpay (2026-11-26): autorev's events and `external_ref`, Studio's checkout,
webhook receiver and console settings, and restyle-web's checkout. Android's Razorpay checkout (P3) added
2026-11-28 (not yet tried on a device). P4 started (2026-11-28): Studio's reconciliation with autorev, and
the go-live runbook in section 8. PhonePe (P3), admin payment views, refunds and the switch to live keys
are still to do. This replaces the
2026-11-03 plan, which had Studio call Razorpay and PhonePe directly.

## Context

Each app in AppJs Studio (e.g. Restyle, slug `restyle-ai`) has end users who sign in, pay credits per
generation and get credits from **subscription plans** (see [PLAN.md](PLAN.md), "App users, credits and
subscriptions"). Today an admin gives a plan by hand (`subscriptions.provider = "manual"`). The apps show
prices but can't take payment.

Already in Studio before P2:
- **App settings → Payments** stored, per app, the gateway (`none | razorpay | phonepe`), the mode
  (`test | live`) and the gateway's public id (`razorpay_key_id`, `phonepe_merchant_id`; migration 0006).
  P2 dropped the mode and the public ids (migration 0010): autorev holds them now.
- `GET /v1/app` told the app `payments: {provider, mode, razorpay_key_id}`; since P2 it is `{provider}`.
- Plans (price in paise, billing period, credits per month, optional trial), subscriptions, and the
  credit ledger with idempotent grants (`BillingService.grant_subscription`, `grant_due_credits`).
- A placeholder `PaymentProvider` protocol in `studio/endusers/billing.py` (replaced by `AutorevClient` in P2).
- Encrypted per-app secrets (the `box` used for provider keys, migration 0008).

## The decision: autorev is the payment engine

`../autorev` (same repo, separate service) already does the hard part for both gateways:

| | PhonePe | Razorpay |
|---|---|---|
| Mandate setup | `POST /api/v1/{app_id}/phonepay/setup` (UPI Autopay) | `POST /api/v1/{app_id}/razorpay/setup` (customer + token order: UPI, e-mandate or card) |
| Status | `GET …/phonepay/status/{subscription_id}` | `GET …/razorpay/status/{subscription_id}` |
| Cancel | `POST …/phonepay/revoke/{subscription_id}` | `POST …/razorpay/revoke/{subscription_id}` |
| Each cycle | Celery workers send the pre-debit notice and charge | Celery `razorpay-collect-due` charges the saved token; Razorpay sends the notice |
| Tells us | signed outbound webhooks with retries | **nothing yet** (gap, below) |

Calls authenticate with `Authorization: Bearer <autorev app api_key>`. Webhooks carry
`X-Autorev-Event`, `X-Autorev-Delivery`, `X-Autorev-Timestamp` and
`X-Autorev-Signature: sha256=<HMAC-SHA256 of the raw body with the signing secret>`. The body is
`{event, delivery_id, app_id, app_name, created_at, data: <subscription>}`.

So Studio never holds gateway secrets, never talks to Razorpay or PhonePe, and runs no renewal job. It
starts a checkout through autorev, and turns autorev's webhooks into subscription and credit changes.
Studio and autorev share no code: HTTP one way, webhooks the other (see `../CLAUDE.md`).

```
app ──POST /v1/app/subscriptions──▶ Studio ──POST /{app}/razorpay|phonepay/setup──▶ autorev ──▶ gateway
app ◀── checkout details ────────── Studio ◀── order / intent ─────────────────────── autorev
app ── opens Razorpay Checkout / PhonePe SDK, user approves the mandate ────────────────────▶ gateway
                                    Studio ◀── webhook subscription.activated ─────── autorev ◀── gateway
                                    (grant month 1)
                every cycle:        Studio ◀── webhook subscription.next_payment_updated ── autorev charges
```

## 0. Before writing code

1. **Google Play billing.** If Restyle ships on the Play Store, subscriptions to digital content must go
   through Play Billing. In India, *user choice billing* and *alternative billing* allow another
   gateway, but need enrollment, the matching Play Billing Library APIs and a reduced service fee to
   Google. This decides whether Razorpay/PhonePe is the only method, an extra option, or for web and
   direct installs only. **Decided 2026-12-16:** Play Billing on Android, with Razorpay offered beside
   it through user choice billing in India (section 9). Razorpay stays the only method on the web.
2. **Gateway accounts.** Razorpay recurring payments (tokens / UPI Autopay) enabled; PhonePe Autopay
   approved by PhonePe's business team. Both are configured in autorev, not Studio.
3. **Products.** Subscriptions only, or one-time **credit packs** too? A pack is a single payment with
   no mandate and could ship first.
4. **Cancellation.** Stop at the end of the paid period (recommended), or immediately with a pro-rata
   refund?

## 1. autorev changes

| Change | Why |
|---|---|
| **Razorpay sends webhooks.** Call the state and next-payment dispatch from the Razorpay paths (`app/razorpay_billing.py`, `app/router/razorpay_router.py`), as `workers/phone_worker_helper.py` does for PhonePe. Add Razorpay's states to `STATE_EVENTS` and its fields to the payload. | Today only PhonePe emits `subscription.*` events, so Studio would never hear that a Razorpay mandate was activated or charged. |
| **External reference.** Accept an optional `external_ref` (string, e.g. `studio:<app_user_id>:<plan_id>:<order_id>`) on both setup endpoints, store it, and return it in every webhook payload and status response. | Subscriptions are keyed by phone number. Studio needs to match an event to its own order without relying on the phone. |
| **Payment failures as events.** `subscription.payment_failed` per failed attempt, and `subscription.halted` when collection gives up. | Studio stops renewal at the paid-up date instead of waiting for a revoke. |
| **Razorpay-only servers.** `AUTOREV_GATEWAYS=razorpay`: no PhonePe routes or tasks. | Production runs Razorpay only for now. |
| **Turn it back on in production.** `fab deploy` (autorev included again, behind a `.env` preflight), live gateway keys in autorev's console, gateway webhooks pointed at `AUTOREV_DOMAIN`. See section 8. | autorev was switched off in production until P4. |

Each change gets autorev tests; this is money movement (`../CLAUDE.md`: never call live gateways from
tests, and don't change idempotency, signatures or retries without a test).

## 2. Studio backend

### Settings and secrets

Per app, next to the existing Payments settings:
- `autorev_app_id` (plain) and `autorev_api_key` + `autorev_webhook_secret` (encrypted with `box`,
  write-only like provider keys). The base URL is one server setting, `AUTOREV_URL`
  (`http://autorev-backend:8000` on the Docker network `appjs`).
- `payment_provider` keeps choosing the gateway; it now selects which autorev setup route to call.
- `payment_mode`, `razorpay_key_id` and `phonepe_merchant_id` are dropped (migration 0010): autorev
  holds the gateway keys and test/live mode, and checkout returns the Key ID that Razorpay Checkout needs
  with each order.

### Data (one migration)

| Table | Purpose |
|---|---|
| `payment_orders` | One row per checkout attempt: app, user, plan, gateway, mode, amount (from the plan), autorev subscription id, the `external_ref` sent, status `pending → active / failed / cancelled`. |
| `payment_events` | Every autorev webhook received: delivery id (unique, so a repeated delivery is applied once), event, payload, signature valid, processed at, error. |
| `subscriptions` (exists) | Statuses unchanged (`active / cancelled / expired`); a stop sets `cancel_at_period_end`. `provider` = the gateway (`razorpay`), `provider_ref` = autorev subscription id. |

### Endpoints

| Endpoint | Who | Does |
|---|---|---|
| `POST /v1/app/subscriptions {plan_id}` | signed-in app user | Create a `payment_orders` row, call autorev setup with the plan's amount, return checkout details |
| `GET /v1/app/subscriptions/orders/{order_id}` | signed-in app user | Status for the app to poll after checkout; asks autorev when still pending |
| `GET /v1/app/subscriptions/orders` | signed-in app user | The user's checkout attempts |
| `POST /v1/app/subscriptions/current/cancel` | signed-in app user | Call autorev revoke; access lasts to the end of the paid period |
| `POST /v1/webhooks/autorev` | autorev | Verify `X-Autorev-Signature` on the raw body with the app's secret, reject stale timestamps, dedupe on delivery id, apply |
| `POST /v1/admin/apps/{app_id}/payments/test` | admin | "Test connection": an authenticated call to autorev |

The setup call sends what the gateway needs: Razorpay requires the user's **name, email and phone**,
PhonePe the **phone**. App users sign in with Google (email, maybe no phone) or phone OTP (phone, no
email), so checkout asks for whichever is missing and stores it on the app user.

Amounts: `amount = max_amount = plan.price` (fixed amount) and `frequency` from the plan's billing
period. A paid trial (section 10) adds `first_amount` (the trial price, the authorisation payment) and
`trial_days`. Amounts and plans come only from the server, never from the app.

### Applying webhooks

| autorev event | Studio does |
|---|---|
| `subscription.activated` | Order `active`; start the subscription and grant month 1 (a trial order: start the trial and grant its credits) |
| `subscription.next_payment_updated` | Extend `current_period_end` to autorev's validity end date (the first one after a trial converts it and grants month 1) |
| `subscription.payment_failed` | Logged only; autorev keeps retrying |
| `subscription.halted` | `cancel_at_period_end`; access until the paid-up date |
| `subscription.revoked` | `cancel_at_period_end`; access until the paid-up date |

Monthly credit grants keep working unchanged, so a yearly plan is charged once and still grants credits
monthly. All grants stay idempotent through the ledger's unique keys. Events can arrive out of order or
twice; each handler checks the subscription's current state first.

The placeholder `PaymentProvider` protocol became a small `AutorevClient` (setup, status, revoke) plus
the webhook handler in `studio/endusers/payments.py`; there is one engine, so no per-gateway classes.

## 3. Clients

`docs/APPS_API.md` changes first, then the clients (`../CLAUDE.md`).

- **restyle-web** (first, fastest to test): Razorpay Checkout JS with the returned order and
  Key ID; PhonePe via redirect. Then poll the order until `active` and show the new credits.
  Its nginx already forwards `/v1/app/*`.
- **restyle (Android)**: `com.razorpay:checkout` and the PhonePe PG SDK, chosen by `payments.provider`
  from `GET /v1/app`. Subscribe screen: create → checkout → poll → new credits. Profile: plan, renewal
  date, **Cancel subscription**. With `provider = none`, keep "Payments are coming soon".

## 4. Console (App settings → Payments)

- autorev connection: app id, write-only API key and webhook secret ("set / not set", Replace), and
  **Test connection**.
- The webhook URL to paste into autorev (`https://<STUDIO_DOMAIN>/api/v1/webhooks/autorev`), with a copy
  button.
- Users drawer: the autorev subscription id, orders and received events.
- A **go-live checklist** before switching to Live: live keys in autorev, live webhook set, one real
  low-value payment end to end.

## 5. Security and correctness

- Never trust the app's checkout callback alone: activation comes from autorev's webhook or status.
- Webhooks: verify the HMAC on the raw body, reject old timestamps, dedupe on delivery id.
- autorev API keys and webhook secrets are encrypted at rest and never logged or returned.
- Studio reaches autorev over the private Docker network; only autorev's gateway webhooks need the public
  `AUTOREV_DOMAIN`.
- Refunds and GST invoices: decide before going live (Razorpay can issue invoices).

## 6. Phases

| Phase | Scope |
|---|---|
| **P0** | Play billing decision; gateway products enabled in autorev's accounts |
| **P1** | autorev: Razorpay webhooks, `external_ref`, payment-failed and halted events, Razorpay-only switch (done) |
| **P2** | Studio: settings, migration, subscribe/status/cancel endpoints, webhook receiver; **Razorpay end to end in test mode** with restyle-web (done) |
| **P3** | Android checkout; PhonePe Autopay (once approved) |
| **P4** | Operations: reconciliation (done, below), admin payment views, refunds, going live (section 8) |

## 7. Testing

- **Studio:** replay signed autorev webhooks; mock autorev with `respx`; duplicate and out-of-order
  deliveries, failed and halted renewals, cancel at period end. No real gateway calls.
- **autorev:** its own tests for the new events and `external_ref`, against mocked gateways.
- **End to end in test mode:** Razorpay test cards and `success@razorpay` / `failure@razorpay`; PhonePe
  UAT sandbox. Studio and autorev both on the local Docker network; gateway webhooks into autorev
  through a tunnel (cloudflared or ngrok).

## 8. Operations and going live (P4)

### Reconciliation (built)

autorev's webhooks are the fast path; `PaymentService.reconcile` (studio/endusers/payments.py) is the
safety net for a webhook that never arrived (autorev down, Studio down past autorev's retries, a wrong
secret). The worker runs it every `PAYMENTS_RECONCILE_INTERVAL_S` (600 s; 0 turns it off); admins can run
it with `POST /v1/admin/payments/reconcile`, or `studio payments reconcile` on the server. One pass at a
time (Postgres advisory lock); every step is idempotent, so a webhook and a pass can race safely.

| What | When it's checked | Outcome |
|---|---|---|
| Pending order | older than `PAYMENTS_RECONCILE_GRACE_S` (120 s) | autorev's state applied: `active` (subscription + month 1), `failed`, or still pending |
| Pending order, never authorised | older than `PAYMENT_ORDER_TTL_H` (24 h) | `cancelled` ("checkout wasn't completed"). A late activation still applies (to a `failed` order too), since autorev has charged |
| Order with no autorev id (setup call died) | older than 1 h | `failed` |
| Renewing subscription | paid-up date within `PAYMENTS_RECONCILE_LOOKAHEAD_H` (24 h) | extended if autorev collected; renewal stopped (access to the paid date) if HALTED or CANCELLED |
| Lapsed subscription (`expired`) | within `PAYMENTS_RECONCILE_LOOKBACK_D` (7 d) | re-activated if a late collection went through |
| Paid trial replaced by an early upgrade, or a checkout paid when it could start nothing | its revoke at autorev failed | revoked again on every pass until it works, so the old autopay can't charge |

If autorev can't be reached, nothing changes (no order is abandoned on a guess) and the pass counts an
error in its result and log.

### Go-live runbook

Code (in the repo):
1. autorev runs in production again: `fab deploy` includes it by default (`--no-with-autorev` skips),
   after a preflight that refuses to deploy with an unsafe `autorev/.env` (see below).

On the server, `~/appjs/autorev/.env` (the preflight checks every line here):
2. `AUTOREV_SECRET_KEY`: a long random string (`openssl rand -hex 32`). It signs console logins; the
   default `change-me-in-production` would let anyone mint an admin token.
3. `AUTOREV_GATEWAYS=razorpay` (Razorpay only until PhonePe Autopay is approved).
4. No `AUTOREV_WEBHOOK_ALLOW_PRIVATE=true`. Studio's webhook URL is its public
   `https://<STUDIO_DOMAIN>/api/v1/webhooks/autorev`.
5. `VITE_API_URL=https://<AUTOREV_DOMAIN>` and `CORS_ORIGINS=https://<AUTOREV_DOMAIN>` for the console.
6. `AUTOREV_SETUP_TOKEN` removed once the first admin exists.

In infra: `AUTOREV_DOMAIN` set in `infra/.env` and DNS pointing at the server (Caddy gets the certificate).

Gateway and apps, by hand:
7. Razorpay account: recurring payments (tokens, UPI Autopay, e-mandate) enabled on the **live** account.
8. autorev console → the app → Razorpay: **live** key id and secret; Razorpay dashboard → Webhooks:
   `https://<AUTOREV_DOMAIN>/api/v1/<autorev app id>/razorpay/webhook` (one URL serves every app on the account)
   with the payment and token events, and its secret in autorev.
9. autorev → Settings → Webhooks: Studio's URL above and a signing secret; the same secret, the autorev
   app id and its API key in Studio → App settings → Payments. **Test connection** shows `LIVE`.
10. Studio → App settings → Payments: mode `live`, `razorpay_key_id` = the live key id.
11. One real low-value payment end to end (a ₹1-₹10 plan, archived afterwards): order `active`, credits
    granted, the payment visible in Razorpay; then cancel it and check `cancel_at_period_end`.
12. Watch the first renewal cycle: `studio payments reconcile` should report nothing renewed or stopped
    that the webhooks hadn't already applied.

Still to decide before live: refunds (manual from the Razorpay dashboard for now) and GST invoices.

## 9. Google Play Billing (Android)

Built 2026-12-16 (`studio/endusers/google_play.py`, part of `PaymentService` as `payments.play`). The
contract is APPS_API.md "Buying a plan (Google Play)".

| Piece | What it does |
|---|---|
| Plans | `google_play_product_id` + `google_play_base_plan_id`: the Play subscription and base plan a plan is sold as |
| `POST /v1/app/subscriptions/google-play` | The app's purchase token → Studio reads `purchases.subscriptionsv2` as the app's service account, checks `obfuscatedExternalAccountId` is the user, starts the plan (`provider` `google_play`, `provider_ref` = purchase token, period end = Play's `expiryTime`) and acknowledges it. One `payment_orders` row per token |
| `POST /v1/webhooks/google-play?token=…` | Play's real-time developer notifications through a Pub/Sub push subscription. The token in the URL is checked, then the purchase is read again from Google and applied: renewed (period extended), cancelled (`cancel_at_period_end`), on hold or paused (access cut, restored by a recovery), expired or refunded (ended now). An upgrade or resubscribe (`linkedPurchaseToken`) replaces the old Studio subscription |
| Reconcile | The same pass as autorev's: pending Play orders and Play subscriptions near or just past their period end are read again from Google |
| User choice billing | A Razorpay checkout with `play_external_transaction_token` queues a `play_external_transactions` row when it activates, and one per renewal. `externalTransactions.create` reports them (tax split out of the tax-inclusive price at `GOOGLE_PLAY_TAX_PERCENT`, region `GOOGLE_PLAY_TAX_REGION`); a failure stays pending and reconcile retries (20 attempts) |
| Account deletion, cancel | Cancel the Play subscription at Google (`purchases.subscriptions.cancel`) |

Setup, by hand (once per app):
1. Play Console → Monetise → Subscriptions: one product per plan family (e.g. `restyle_pro`) with a base
   plan per billing period (`monthly`, `yearly`), priced like the Studio plans. Put the ids on each plan
   in Studio (App settings → Plans).
2. Google Cloud: a service account with a JSON key; Play Console → Users and permissions → invite its
   email with **View financial data** and **Manage orders and subscriptions** for the app. Paste the JSON
   in Studio → App settings → Google Play, with the package name, and **Test connection**.
3. Real-time notifications: a Pub/Sub topic, `google-play-developer-notifications@system.gserviceaccount.com`
   as its publisher, the topic in Play Console → Monetisation setup, and a **push** subscription to
   `https://<STUDIO_DOMAIN>/api/v1/webhooks/google-play?token=<the app's notifications token>`.
4. User choice billing (India): enrol in Play Console → Alternative billing, accept its terms, and switch
   the app on. Until then Play shows its own billing only and Razorpay isn't offered in the app.
5. Testers: license testers in Play Console buy with test cards and renew in minutes.

Still open: Play prices must be kept equal to Studio's by hand; refunds of reported Razorpay payments
(`externalTransactions.refund`) aren't sent yet.

## 10. Paid trials (₹49 for 5 days, then the plan)

Built 2026-12-20. PAT's model: a user subscribes to ₹499/month by paying ₹49 for a trial (7 days at
first, 5 since 2026-12-27, set on the plan; trials already bought keep the days they were sold with); after
it the ₹499 is charged monthly unless they cancelled during the trial. Free trials are withdrawn (new
users get the app's signup credits instead); `POST /v1/app/me/trial` answers 410.

- **Plan settings** (console → Plans): `trial_enabled` with `trial_price_minor` (required, at least ₹1,
  less than the plan's price), `trial_days`, `trial_credits`. Migration 0013 switched off the trial on
  plans that had a free one.
- **Razorpay** (web, and Android through Play's choice screen): the user's first checkout (one trial per
  user per app, `subscriptions.is_trial`) sends autorev `first_amount` = trial price and `trial_days`.
  autorev's authorisation order charges `first_amount` with the mandate's `max_amount` at the plan's
  price, and schedules the first collection of the plan's price `trial_days` after setup (its
  `trail_days`). Razorpay's UPI authorisation order may be any amount from ₹1 up to the token's
  `max_amount`. Studio starts a trial subscription to now + `trial_days` (`trial_ends_at`), grants
  `trial_credits`, and no monthly grants; the first `subscription.next_payment_updated` converts it:
  `current_period_start` = trial end, month 1's credits, monthly grants from there. Cancelling in the
  trial revokes the mandate; access runs to the trial's end and nothing more is charged. Collection
  starts 22 hours before the trial's end (Razorpay's pre-debit notice), so cancelling on the last day may
  be too late. The money lands a few hours after the end; Studio keeps the trial active until then
  (`_hold_trial`) and grants month 1 only once autorev reports the payment.
- **Google Play**: a single-payment introductory offer on the base plan (₹49) in Play Console. The
  offer made there, `trial-7d`, is 1 week and inactive: make one that matches the plan before turning Play on.
  The app picks it while `me.trial_used` is false. Studio reads the purchase's `offerPhase`:
  `introductoryPrice` (or `freeTrial`) starts the trial like above; the first renewal at `basePrice`
  converts it. Play enforces its own offer eligibility too (per Google account).
- **PhonePe**: its Autopay is merchant-collected too (setup, then notify/execute per charge), so the
  same shape fits, but Studio has no PhonePe checkout yet.

## 11. Coin top-ups (one-time payments)

Decided 2026-12-25: any signed-in user can buy more coins (credits) at 1 coin = ₹1, in steps of 500 up to
5,000, from their profile. When someone without a plan is short of coins for a style, the app still offers the
subscription first.

- autorev: `POST /razorpay/payments` makes an auto-captured order with no mandate (`razorpay_payments`),
  and sends `payment.succeeded` once. See `autorev/backend/readme.md`.
- Studio: `studio/endusers/topups.py`, tables `credit_topups` and `apps.topup_*`, ledger reason `topup` (key
  `topup:<id>`). The webhook, the app's poll and `reconcile` can all report the payment; the coins are added once.
- Turning it on, after both are deployed: autorev first, then Studio (migration 0017); in autorev → the app →
  Settings → Webhooks, tick `payment.succeeded` if events are picked one by one; in Studio → App settings →
  Payments → Coin top-ups set 500, 5000 and ₹1. Older app versions ignore the offer.
- Refunds are made in the Razorpay dashboard and don't take coins back: adjust the user's credits by hand.
- Google Play Billing has no top-ups yet (they would be consumable in-app products), so the app shows them only
  in the UPI build.
