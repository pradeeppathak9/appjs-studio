# Payment Workflows — Razorpay & Cashfree Multi-Gateway

End-to-end documentation of how recurring UPI Autopay subscriptions and one-time coin top-ups flow across **Rangpix (`restyle/`)**, **Drapix (`mirra-android/`)**, **AppJs Studio (`studio/`)**, and **autorev (`autorev/`)**, with zero-downtime backend switching between **Razorpay** and **Cashfree**.

---

## Part 1 — Live Razorpay UPI Autopay & Top-Up Workflow

`autorev` does **not** use Razorpay's "Subscriptions" product. Instead, it uses Razorpay's **Recurring Payments / Charge-at-Will Token API**: create customer → create authorization order → save `razorpay_token_id` → `autorev`'s Celery workers own the billing schedule, trial conversion, retries, grace period, and renewal collection.

> **Razorpay Account Prerequisites (Mandatory before go-live):**
> - **Enable Charge-at-Will (On-Demand Recurring Payments API) on the MID:** Razorpay does **not** allow **Subscriptions** and **Charge-at-Will** to be active on the same MID simultaneously — request Razorpay Support to enable Charge-at-Will and disable Subscriptions. Without Charge-at-Will enabled, authorization orders (`POST /v1/orders` with `token`) still succeed, **but** subsequent charges (`POST /v1/payments/create/recurring`) fail with an opaque `HTTP 400` (`"Something went wrong, please try again after sometime."`, `source: "NA"`).
> - **Coupled Flow (default):** Razorpay's default Charge-at-Will configuration uses the **Coupled flow**: `POST /v1/orders` (`payment_capture: true`, no `notification` block) followed by `POST /v1/payments/create/recurring`, which returns `{"razorpay_payment_id", "razorpay_order_id", "razorpay_signature"}` (`HTTP 200`). Razorpay automatically dispatches the mandatory 24-hour NPCI Pre-Debit Notification (PDN) and executes the auto-debit ~24–25 hours later (while the payment remains `status: "created"` at Razorpay and `INITIATED` in `autorev`).
> - **Pre-switch tokens:** Tokens authorized before Charge-at-Will activation (or under the Subscriptions product) may not be chargeable via `/v1/payments/create/recurring` and require fresh authorization after Charge-at-Will is enabled.

### End-to-End Sequence (Mandate Setup → Activation → Renewal)

```mermaid
sequenceDiagram
    participant App as Rangpix (Android)
    participant Studio as Studio API / Worker
    participant AutoRev as autorev API / Celery
    participant Rzp as Razorpay

    Note over App: User taps "Try 2 images for ₹9" (or ₹499/mo Day-1)
    App->>Studio: POST /v1/app/subscriptions {plan_id, method:"upi", skip_trial}
    Studio->>Studio: Check trial_claims (SHA-256 hashes), insert pending PaymentOrder
    Studio->>AutoRev: POST /api/v1/{app_id}/razorpay/setup (amount, first_amount, trial_days)
    AutoRev->>Rzp: POST /v1/customers + POST /v1/orders (token: max_amount, frequency)
    Rzp-->>AutoRev: customer_id, order_id
    AutoRev-->>Studio: subscription_id, key_id, customer_id, order_id
    Studio-->>App: PaymentOrder (status: pending, razorpay: {...})

    Note over App: Hidden WebView + Razorpay Custom UI SDK (UpiBridge)
    App->>App: Intercept upi://mandate link -> launch PhonePe / GPay / Paytm
    Note over App,Rzp: User enters UPI PIN to approve mandate + first payment

    par Instant Webhook Path
        Rzp->>AutoRev: POST /razorpay/webhook (payment.captured / token.confirmed)
        AutoRev->>AutoRev: Save token_id, state=ACTIVE, compute next_payment_date
        AutoRev->>Studio: POST /v1/webhooks/autorev (subscription.activated)
        Studio->>Studio: Activate subscription/trial, grant coins (idempotent)
    and Client Poll Path (every 2-3s for 60s)
        App->>Studio: GET /v1/app/subscriptions/orders/{id}
        Studio->>AutoRev: GET /razorpay/status/{sub_id} (if still pending)
        AutoRev->>Rzp: GET /v1/orders/{order_id}
    end

    Note over AutoRev,Rzp: Hourly :20 — razorpay-collect-due (22h before trial end / 1d before renewal)
    AutoRev->>Rzp: Create recurring order + charge saved token_id (NPCI PDN sent)
    Rzp->>AutoRev: payment.captured (~24-25h later)
    AutoRev->>Studio: subscription.next_payment_updated
    Studio->>Studio: Convert trial or extend period + grant monthly coins
```

### 1. Mandate Setup & Android UPI Launch
- **Studio** ([`studio/studio/endusers/payments.py`](../studio/studio/endusers/payments.py)):
  - Checks `trial_claims` (one-way per-app SHA-256 hashes of `google_sub`, normalized `email`, and canonical E.164 `phone` — migration `0019_trial_claims.py`) to decide trial eligibility.
  - Supports `skip_trial: true` for Day-1 full-plan purchases or early upgrades while on an active paid trial.
  - Inserts a `pending` `PaymentOrder` and calls `autorev` `POST /api/v1/{app_id}/razorpay/setup`.
- **`autorev`** ([`autorev/backend/app/router/razorpay_router.py`](../autorev/backend/app/router/razorpay_router.py)):
  - Creates a Razorpay Customer and Authorization Order with `token: { max_amount, frequency, expire_at: +10y }`, stores `RazorpaySubscription` in `AUTHORIZATION_PENDING`, and returns `{ subscription_id, razorpay_key_id, razorpay_customer_id, razorpay_order_id, amount, currency }`.
  - **UPI Paid-Trial `as_presented` rule:** When `method == "upi"` and `trial_days > 0`, `autorev` registers the Razorpay UPI token with **`token.frequency = "as_presented"`** while keeping `RazorpaySubscription.frequency` (`MONTHLY` / `YEARLY`) in Postgres so `autorev` still drives the monthly schedule. Why: NPCI enforces **at most 1 debit per fixed frequency cycle** — registering a paid trial with `token.frequency = "monthly"` causes the post-trial ₹499 conversion charge (days after the ₹9 trial debit in the same cycle) to fail with `BAD_REQUEST_ERROR` / `duplicate_request` (`"This payment has already been processed for the current cycle. No further executions are permitted."`). Non-trial checkouts (`trial_days == 0`) continue using the mapped fixed frequency (`monthly`, `yearly`, etc.).
- **Rangpix Android** ([`restyle/app/src/main/java/com/appjs/restyle/data/RazorpayCheckout.kt`](../restyle/app/src/main/java/com/appjs/restyle/data/RazorpayCheckout.kt)):
  - **Direct UPI app (`openUpiApp`):** Mounts an invisible `WebView` behind the screen (`addView(page, 0)`), initializes Razorpay's Custom UI SDK (`com.razorpay:customui`), and intercepts `CheckoutBridge.callNativeIntent(url)` via `UpiBridge` to launch the user's selected UPI app (`UpiApps.payIntent`) directly with no Razorpay screen. `RazorpayCheckout.warmUpUpi()` pre-warms the Chromium WebView on `SubscribeScreen` / `TopUpScreen` entry, and `PayingOverlay` (`UpiPicker.kt`) displays live progress status.
  - **QR code (`upiLink` + `QrSheet.kt`):** Uses the same hidden WebView bridge to extract the `upi://` string and renders it with ZXing so another phone can scan and approve.
  - **Fallback (`open`):** If the chosen UPI app cannot be opened (`NotStarted`), falls back to Razorpay's Standard Checkout SDK (`com.razorpay:checkout`).

### 2. Confirmation, Expiry & Reconciliation (Background Jobs)
| Service | Job / Mechanism | Schedule / Trigger | Responsibility |
|---|---|---|---|
| **Razorpay → `autorev`** | `POST /razorpay/webhook` | Real-time | Activates mandates (`payment.captured`, `order.paid`, `token.confirmed`), settles recurring charges, handles `token.rejected` (`FAILED`), `token.cancelled` (`CANCELLED`) and `token.paused` (listed as paused in the console). |
| **Rangpix → Studio** | `GET /v1/app/subscriptions/orders/{id}` | Every 2–3s (~60s) | While `pending`, Studio live-queries `autorev` `GET /razorpay/status/{sub_id}` (which queries Razorpay `GET /orders/{id}`). |
| **Studio worker** | `payments.reconcile()` | Every **10 min** (`600s`) | Reconciles pending orders > 2 min old (`payments_reconcile_grace_s = 120s`) and renewing subscriptions near/past period end. |
| **`autorev` Beat** | `razorpay-expire-unpaid` | Every **15 min** (`*/15`) | Reconciles both unpaid subscription checkouts (`expire_unpaid`) and unpaid one-time top-ups (`expire_unpaid_payments`) ≥ 15 min old ([`razorpay_billing.py`](../autorev/backend/app/razorpay_billing.py)): marks `attempted` orders with all-`failed` payments (no in-flight payment) **`FAILED`** after **15 min** (`FAILED_CHECKOUT_AFTER`), expires remaining unattempted checkouts to **`EXPIRED`** after **1 hour** (`CHECKOUT_TTL`), and activates/marks **`PAID`** if Razorpay reports the order paid. Late payments on `EXPIRED` or `FAILED` still settle. |
| **`autorev` Beat** | `razorpay-collect-due` | Hourly at **`:20`** | Starts due recurring charges via Coupled flow (`POST /v1/orders` + `POST /v1/payments/create/recurring`) 1 day before `next_payment_date` (22h before trial end so NPCI's ~25h PDN window settles cleanly). Retries up to **3 times** (24h apart) with a **6-day grace period** (`VALIDITY_GRACE_DAYS`), then marks `HALTED`. Failed attempts persist full Razorpay error payloads (`code`, `status_code`, `response`) in `RazorpayTransaction.response_payload`. |
| **`autorev` Beat** | `razorpay-reconcile` | Hourly at **`:40`** | Settles unsettled recurring charges (`NOTIFIED` > 1h, `INITIATED` > 6h) whose webhook was missed, and backfills missing first-payment records (90-day lookback). |

### 3. One-Time Coin Top-Ups, Cancellation & Early Upgrades
- **Coin Top-Ups** ([`studio/studio/endusers/topups.py`](../studio/studio/endusers/topups.py)): Same setup/poll/webhook flow via `POST /razorpay/payments`, except Razorpay creates a plain one-time order (no `customer_id`, no `token`, no `recurring: "1"`). `autorev` emits `payment.succeeded` → Studio adds non-expiring coins. On Android, top-ups are gated to active, non-trial, non-cancelled subscribers who are short on coins (`canTopUp`, `canTopUpForTemplate`).
- **Cancel Subscription / Delete Account:** Studio calls `autorev` `POST /razorpay/revoke/{sub_id}` → `autorev` deletes the token at Razorpay and sets `state = "CANCELLED"`. On cancel, `cancel_at_period_end = true` preserves access/coins until `current_period_end`. On `DELETE /v1/app/me`, Studio revokes active subscriptions/checkouts first and persists `trial_claims` hashes before deleting PII.
- **Early Upgrade from Paid Trial (`skip_trial: true`):** Studio keeps the active paid trial untouched until the new full-plan mandate reaches `ACTIVE`, then cancels the old trial subscription and revokes its old mandate at `autorev`.
- **`autorev` Console Observability:** Razorpay apps land on the **Summary** tab (`GET /api/apps/{app_id}/razorpay-summary`), the **Payments** tab combines recurring charges (`RazorpayTransaction`) and one-time top-ups (`RazorpayPayment`), and both **Subscriptions** and **Payments** include live state pill counts (`*/state-counts`) and IST `DateRangeFilter` controls.

---

## Part 2 — Cashfree UPI Autopay & Multi-Gateway Architecture *(Implemented)*

Design goal: allow switching an app's gateway between **Razorpay** and **Cashfree** from Studio's backend settings without breaking existing Razorpay subscribers or older live Android builds.

### Core Invariants for Zero-Downtime Switching
1. **Per-record gateway routing:** `apps.payment_provider` (`"razorpay"` | `"cashfree"`) only selects the gateway for **new** checkouts and top-ups. Existing `Subscription`, `PaymentOrder`, and `CreditTopUp` rows always route renewals, cancellations, revocations, reconciliations, and webhooks by their own stored `provider` / `gateway`.
2. **Unified `autorev` outbound webhooks:** Cashfree emits the exact same webhook events (`subscription.activated`, `subscription.next_payment_updated`, `subscription.halted`, `subscription.revoked`, `subscription.payment_failed`, `payment.succeeded`) with `"gateway": "cashfree"`.
3. **Version-safe mobile rollout (`X-App-Features`):** Rangpix `0.1.11` / `0.1.12` only recognize `paymentProvider == "razorpay"`. Starting in `0.1.13`, Rangpix sends `X-App-Features: inputs,video_output,cashfree`. When an app switches to Cashfree, Studio serves Cashfree to `0.1.13+` clients and can automatically fall back to Razorpay for older clients while Razorpay remains connected.

### Layer-by-Layer Plan

#### 1. `autorev/` — Cashfree On-Demand Subscriptions & One-Time Orders
Use **Cashfree `ON_DEMAND` Subscriptions** (API version `2025-01-01` / `2026-01-01`) so `autorev` keeps ownership of trial days, renewal dates, 3-attempt retries, 6-day grace period, and webhooks:
- **SQL Migration (`autorev/backend/migrations/012_cashfree.sql`) & Models (`models/cashfree.py`):**
  - Add `apps.cashfree_enabled` (`Boolean`, default `false`).
  - Add `CashfreeApp` (client id, client secret, webhook secret, `SANDBOX` / `PRODUCTION`), `CashfreeSubscription` (`cf_subscription_id`, `subscription_session_id`, `state`, `trail_days`, `next_payment_date`, first-payment fields), `CashfreeTransaction` (per-cycle charges), and `CashfreePayment` (one-time top-ups: `cf_order_id`, `payment_session_id`, `cf_payment_id`).
- **Client (`api_handler/cashfree.py`):**
  - Auth headers: `x-client-id`, `x-client-secret`, `x-api-version`.
  - Endpoints: `POST /pg/subscriptions` (`plan_type: "ON_DEMAND"`, `authorization_details.payment_methods = ["upi"]`), `POST /pg/subscriptions/pay` (`payment_type: "CHARGE"` for renewals, optional `AUTH` for S2S seamless UPI if enabled later), `GET /pg/subscriptions/{id}`, `POST /pg/subscriptions/{id}/manage` (`action: "CANCEL"`), `POST /pg/orders` + `GET /pg/orders/{id}` (one-time top-ups).
  - Webhook HMAC verification: base64 HMAC-SHA256 of `x-webhook-timestamp + raw_body` compared against `x-webhook-signature`.
- **Billing, Router & Workers:**
  - `cashfree_billing.py` mirroring `razorpay_billing.py` (`CHECKOUT_TTL = 1h`, `FAILED_CHECKOUT_AFTER = 15m`, `COLLECT_AHEAD_DAYS = 1`, `TRIAL_CHARGE_LEAD = 22h`, `MAX_ATTEMPTS_PER_CYCLE = 3`), plus `compute_schedule_dt()` enforcing Cashfree's 21:00 IST cut-off for `T+1` UPI Autopay charges (15-min buffer → `T+2 09:00` IST) and NPCI non-peak windows (before 10:00, 13:00–17:00, or after 21:30 IST).
  - `cashfree_router.py` at `/api/v1/{app_id}/cashfree/{setup,status/{id},revoke/{id},payments,payments/{id},webhook}`.
  - Celery Beat tasks: `cashfree-collect-due` (`minute=25`), `cashfree-reconcile` (`minute=45`), `cashfree-expire-unpaid` (`minute="*/15"`).
  - Update `AUTOREV_GATEWAYS` preflight in `fabfile.py` and add Cashfree tabs in `autorev/frontend/`.

#### 2. `studio/` — Gateway-Agnostic Routing
- **Alembic Migration (`0020_cashfree_gateway.py`):**
  - Expand `apps.payment_provider` check constraint to `IN ('none','razorpay','phonepe','cashfree')`.
  - Add `credit_topups.gateway` (`String(32)`, server default `"razorpay"`) so existing Razorpay top-ups keep reconciling after switching to Cashfree.
- **Generalized `AutorevClient` & Services:**
  - Parameterize `AutorevClient` methods by `gateway` (`/{gateway}/setup`, `/{gateway}/status/{id}`, `/{gateway}/revoke/{id}`, `/{gateway}/payments`, `/{gateway}/payments/{id}`).
  - Replace hardcoded `"razorpay"` checks with `AUTOREV_GATEWAYS = ("razorpay", "cashfree")` across `payments.py`, `topups.py`, and `google_play.py`, dispatching every status/revoke/reconcile call by the record's stored `gateway`/`provider`.
  - Add `CashfreeCheckout` (`environment`, `subscription_id`, `subscription_session_id`, optional `upi_links`) and `CashfreePayment` (`environment`, `order_id`, `payment_session_id`, optional `upi_links`) to `PaymentOrderOut` / `TopUpOut` and `studio/docs/APPS_API.md`.

#### 3. Android (`mirra-android/` implemented; `restyle/` ready to port)
- **Non-S2S Standard SDK Flow (works on any Cashfree account):**
  - Cashfree Android SDK (`com.cashfree.pg:api:2.8.1`), `<meta-data android:name="cashfree_subscription_flow_enable" android:value="true" />` in `AndroidManifest.xml`, and ProGuard keep rules.
  - `CashfreeCheckout.kt` using `CFSubscriptionPayment` (`doSubscriptionPayment` for plans) and `CFWebCheckoutPayment` (`doPayment` for one-time top-ups) — opens Cashfree's UPI sheet directly (hiding the Razorpay `UpiPicker` row when Cashfree is active so users don't pick their UPI app twice), launches PhonePe/GPay/Paytm via Android UPI Intent in Production, and returns to `PayingOverlay` + Studio polling loop.
- **ViewModel & API:**
  - Sends `X-App-Features: inputs,video_output,cashfree` in `Api.kt`.
  - Accepts `setOf("razorpay", "cashfree")` for `upiDirect` and `setOf("razorpay", "cashfree", "google_play")` for `PAID` in `AppViewModel.kt`.

### Rollout & Go-Live Sequence
1. **Deploy `autorev`:** Apply `autorev/backend/migrations/012_cashfree.sql`, set `AUTOREV_GATEWAYS=razorpay,cashfree` in `autorev/.env`, and deploy via `fab autorev`.
2. **Deploy `studio`:** Deploy via `fab studio` (runs Alembic migration `0020_cashfree_gateway.py`).
3. **Register & Configure App:** Create/enable Cashfree on the app in `autorev` Console (enter Cashfree Client ID, Client Secret, optional Webhook Secret, Environment `SANDBOX`/`PRODUCTION`; map `/api/v1/{app_id}/cashfree/webhook` under Cashfree Dashboard → Webhooks → Subscriptions & PG Orders), then select **Cashfree** in Studio → App Settings → Payments and click **Test Connection**. Rollback to Razorpay is a single toggle in Studio Console.
