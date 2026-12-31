# App API (Android and other client apps)

An **app** is a workspace in the console. An admin creates it and its **app keys** (Admin → Apps →
the app → Keys) and sets optional usage limits; the app's editors build its templates and their order
in the app's dashboard. The client app uses the key to list
its templates, run one with the user's photo, and download the result.

Base URL: `http://<server>:8010` (put it behind HTTPS before release; see "Security").

## Headers on every call

| Header | Required | Value |
|---|---|---|
| `X-App-Key` | yes | `cak_...`, created in the console (shown once) |
| `X-Device-Id` | strongly recommended | a random id generated once per install and kept (1–128 chars: letters, digits, `. _ : -`). Used for per-device limits and to keep each device's jobs private. Not a hardware id. |
| `X-App-Features` | when the app can do more than the basics | comma-separated: what this version of the app supports, e.g. `inputs`. See "Kinds of template" below. |
| `Authorization` | after sign-in | `Bearer cas_...`, the user's session from a sign-in call below. Required for templates, runs and results when the app has **Require sign-in** on, and always to run a template that costs credits. |

## Sign-in (apps with users)

Users sign in **per app**: a Restyle account is separate from any other app's. An admin turns the
methods on (one or both) in the console (Admin → Apps → the app → App settings → Sign-in).

### App config: `GET /v1/app`

Call on start, before sign-in, to decide which buttons to show:

```json
{
  "app": {"slug": "reelify", "name": "Reelify", "description": "", "platform": "android"},
  "sign_in": {
    "google": true, "phone": true, "google_client_id": "1234-abc.apps.googleusercontent.com",
    "phone_provider": "msg91", "firebase_project_id": null
  },
  "require_login": true,
  "subscribe_prompt": {"after_login": true, "on_open": true, "reopen_minutes": 0},
  "payments": {"provider": "razorpay", "google_play": true,
               "topup": {"step": 500, "max": 5000, "credit_price_minor": 100, "currency": "INR"}}
}
```

`payments.provider` is `none`, `razorpay`, `cashfree` or `phonepe`: the gateway set in the console (Admin → Apps → the
app → App settings → Payments), once the app is connected to autorev, which runs the gateway. When an app
uses `cashfree`, clients must include `cashfree` in `X-App-Features` (e.g. `inputs,video_output,cashfree`);
older clients that do not advertise `cashfree` receive `provider: "none"` and `topup: null` so they never
attempt an unsupported checkout. `none` means purchases aren't possible yet: show plans without a buy action.
Checkout details (`razorpay` or `cashfree` object) come with each checkout, not here; see "Buying a plan" below.

`payments.google_play` (Android only): the app sells plans through Google Play Billing, the plans with a
`google_play_product_id`. A Play-installed Android app must then buy through Play (see "Buying a plan
(Google Play)"), and uses Razorpay only when the user picks it on Play's billing choice screen. When it is
false the Android app sells nothing (Play forbids its own checkout) and shows paid plans as coming soon. The
web app ignores it.

`payments.topup`: the one-time coin top-ups on sale, or `null` for none; see "Buying coins" below.

`subscribe_prompt` (console: App settings → Plans → Subscribe screen) says when the app opens its Subscribe screen by
itself, to signed-in people without a plan or trial: `after_login` right after sign-in; `on_open` each time the app
is started, and each time it is returned to after `reopen_minutes` or more away (0 = every time). The person can
always close it. Never open it over a photo being picked or a payment. Read the config again on every return, so a switch
turned off in the console works without a restart.

`sign_in.phone_provider` (set per app in the console; `null` when phone sign-in is off) picks the phone flow:

- `msg91`: our server texts the code and checks it, with the two calls below.
- `firebase`: the app verifies the number with Firebase Authentication, then exchanges Firebase's ID token
  with `POST /v1/app/auth/firebase`. `sign_in.firebase_project_id` is the project the app's
  `google-services.json` must be from.

Each app accepts only its own flow: the other one is 403 `sign_in_method_disabled`. Accounts are keyed by
phone number either way, so moving an app from one to the other keeps its users' accounts.

### Phone number (`msg91`): `POST /v1/app/auth/otp/send`, then `POST /v1/app/auth/otp/verify`

```
POST /v1/app/auth/otp/send     {"phone": "9876543210"}        (10 digits = India; or +<country><number>)
-> 200 {"challenge_id": "…", "phone": "+919876543210", "expires_in_s": 300, "resend_after_s": 30}

POST /v1/app/auth/otp/verify   {"challenge_id": "…", "code": "123456"}
-> 200 {"token": "cas_…", "expires_at": "…", "is_new": true, "user": {…}}
```

- A code is valid for 5 minutes and for 5 tries. A wrong code is 400 `otp_invalid` with
  `details: [{"attempts_left": n}]`; an expired, used or exhausted one is 400 `otp_expired` (ask for a new one).
- Asking again within `resend_after_s` is 429 `rate_limited` with `details: [{"retry_after_s": n}]`. There are also
  hourly limits per number, per device and per network.
- For store review and testing, the server can have fixed test numbers (`OTP_TEST_NUMBERS`, per app or for
  every app): no SMS is sent and the number signs in with its fixed code. Nothing changes for the client: the
  calls, responses, errors and rate limits are the same as for any number, and nothing in a response says
  a number is a test number. Firebase apps use Firebase's own test numbers instead.

### Phone number (`firebase`): `POST /v1/app/auth/firebase`

Sign the number in with the Firebase Auth SDK (`PhoneAuthProvider.verifyPhoneNumber`, then
`signInWithCredential`; Firebase sends the SMS and can read it automatically), then send the signed-in
user's ID token:

```
val idToken = Firebase.auth.currentUser!!.getIdToken(false).await().token
POST /v1/app/auth/firebase   {"id_token": "eyJ…"}
-> 200 {"token": "cas_…", "expires_at": "…", "is_new": true, "user": {…}}
```

The session is ours from here on: sign out of Firebase after the exchange if the app doesn't use it
otherwise. A token from another Firebase project, expired, or from a sign-in other than phone is 401
`invalid_token`. Test numbers for Play review are set in the Firebase console (Authentication → Sign-in
method → Phone → Phone numbers for testing).

### Google: `POST /v1/app/auth/google`

Get an ID token with Credential Manager (`GetSignInWithGoogleOption` or `GetGoogleIdOption`) for
**`sign_in.google_client_id`** (the OAuth *Web* client id, not the Android one), and send it:

```
POST /v1/app/auth/google   {"id_token": "eyJ…"}
-> 200 {"token": "cas_…", "expires_at": "…", "is_new": false, "user": {…}}
```

A token for another client id, expired, or for an unverified email is 401 `invalid_token`.

### The session

- Keep `token` in encrypted storage and send it as `Authorization: Bearer <token>` on every call.
- It lasts 90 days and is extended each day it is used. A 401 `unauthenticated` with a token means it ended
  (signed out elsewhere, blocked, account deleted): clear it and show sign-in.
- `POST /v1/app/auth/logout` ends it. `DELETE /v1/app/me` deletes the account (required by Play): personal data
  is removed, every session ends, remaining credits are lost. A paid subscription and any open checkout are
  revoked first, so nothing more is charged; if the payment service can't be reached it answers 502
  `payment_gateway_error` and the account stays (try again). If the user had claimed a trial, one-way
  per-app SHA-256 hashes of their `google_sub`, normalized `email`, and canonical E.164 `phone` are kept in
  `trial_claims` (no PII stored) so re-signing up with the same account/email/phone still sees `trial_used: true`.

### The user: `GET /v1/app/me`

```json
{
  "id": "…", "name": "Priya", "email": null, "phone": "+919876543210", "photo_url": null,
  "sign_in": "phone", "credits": 38,
  "subscription": {"id": "…", "plan": {"id": "…", "slug": "monthly", "name": "Monthly"}, "status": "active", "trial": false,
                   "provider": "manual", "current_period_start": "…", "current_period_end": "…",
                   "next_credit_grant_at": null, "cancel_at_period_end": false, "trial_ends_at": null,
                   "created_at": "…"},
  "trial_used": false,
  "created_at": "…"
}
```

`PATCH /v1/app/me {"name": "…"}` renames. `GET /v1/app/me/credits` is the credit history, newest first
(`reason`: `signup`, `subscription_grant`, `generation`, `refund`, `admin_adjust`, `topup`).

## Credits and plans

Rangpix shows credits to its users as **coins** (since 0.1.7). The API keeps the word `credits`.

- Credits belong to the user **in this app**: a balance and a history (`GET /v1/app/me/credits`) per app account.
- Each template has a `credit_cost` (in the template list). The server checks the balance and charges it
  when the run is accepted (202), in the same transaction as the job, so parallel runs can't overspend.
  The 202 response carries `credits`, the balance after the charge: show it at once. If the job
  **fails**, the credits come back automatically (a `refund` entry); refresh `GET /v1/app/me` after a
  failure to show it. Short on credits: 402 `insufficient_credits` with
  `details: [{"credits": 1, "required": 2}]` → show the Subscribe screen, or, to a user with an active
  subscription, the top-ups ("Buying coins").
- A template that costs credits always needs a signed-in user, even when the app doesn't require sign-in
  (the app key alone can be pulled out of an APK). Without a session it is 401 `unauthenticated`:
  show sign-in. Free templates (`credit_cost` 0) run without one.
- `GET /v1/app/plans` lists the plans to show on the Subscribe screen, in order:
  `{"id", "slug", "name", "description", "price_minor", "currency", "billing_period", "credits_per_month", "badge",
  "unlimited", "unlimited_videos", "window_hours", "window_limit", "daily_limit", "trial_enabled", "trial_days", "trial_credits", "trial_price_minor", "google_play_product_id",
  "google_play_base_plan_id"}`.
  The last two name the Play subscription and base plan the Android app buys the plan as (both null: not
  on Play). On Android, show Play's price for the plan (`ProductDetails`), which can differ from `price_minor`.
  `price_minor` is in paise (19900 = ₹199). `billing_period` is `week`, `month` or `year`. Every
  plan grants `credits_per_month` each month, yearly ones too; a weekly plan grants them each week, once that week is paid.
- **Unlimited plans** (`unlimited`). Runs cost no credits, up to the plan's limits: `window_limit` runs in any
  `window_hours` hours, and `daily_limit` a day (midnight to midnight in India). A null limit doesn't apply. Failed runs
  don't count. Videos still cost credits unless `unlimited_videos` is true. While the user is on one, `GET /v1/app/me` has
  `"unlimited": {"videos": false, "window_hours": 3, "window_limit": 5, "daily_limit": 10, "left": 4, "resets_at": null}`
  (null otherwise, and during a paid trial, which spends its trial credits). `left` is what can be made right now;
  when it is 0, `resets_at` says when the next run is possible. At a limit a run is 429 `plan_limit_reached`, with
  `details: [{"resets_at": "…"}]` and a message that can be shown as it is. Show the limits wherever the plan is sold.
- Send `unlimited_plans` in `X-App-Features` once the app handles both weekly and unlimited plans. Without it
  `GET /v1/app/plans` leaves them out.
- **Moving up.** A user on a paid plan that isn't unlimited can buy an unlimited one straight away: send
  `"replace_plan": true` with the checkout (below). It is charged at the full price, no trial. The old plan runs until the
  new one is paid, then ends and its autopay is revoked; credits left stay. Not for plans bought through Google Play.
- **Paid trial.** An admin can give a plan a trial (`trial_enabled`, `trial_price_minor`, `trial_days`,
  `trial_credits`), e.g. ₹49 for 7 days with 50 credits, then ₹499 a month. There is no free trial: new
  users get the app's signup credits instead (`POST /v1/app/me/trial` answers 410 `gone`). The trial is
  bought like the plan (below): the user's first checkout of a plan with `trial_enabled` charges
  `trial_price_minor` now and sets up the mandate for the plan's price, which is first charged
  `trial_days` later. While it runs, `subscription` has `"trial": true` and `trial_ends_at` (= its
  `current_period_end`), and the user has `trial_credits` (note "<plan>: trial"); no monthly grants yet.
  When the first full payment lands, `trial` turns false, `trial_ends_at` null, and month 1's credits are
  granted. Cancelling during the trial (`POST /v1/app/subscriptions/current/cancel`) keeps access to the
  trial's end and the plan's price is never charged. autorev starts collecting 22 hours before the
  trial ends (Razorpay sends the payer a pre-debit notice), so say "cancel at least a day before the trial ends".
  The payment lands a few hours after the end; until then the subscription stays active, still `trial`, with
  no new credits, and `current_period_end` moves past `trial_ends_at`.
  One trial per user per app: `me.trial_used` true means their checkout is at the full price. Trial
  eligibility persists across account deletion and re-signup for the same Google account, email, or sign-in
  phone via one-way per-app SHA-256 hashes (`trial_claims`; no PII retained). A brand-new email/account can
  still start a trial.
- **After sign-in:** the Subscribe screen opens by itself only when `subscribe_prompt` in `GET /v1/app` says so (above).
  With a trial on offer (`trial_used` false and a plan with `trial_enabled`), lead with the trial and say what
  follows.
- **Without payments** (`payments.provider` is `none`) an admin gives a plan to a user in the console
  (Admin → Apps → the app → Users). Show prices, and a "coming soon"/contact action instead of a purchase.

## Buying a plan (Razorpay)

Payments run through autorev, which holds the gateway's keys, sets up the payer's mandate (UPI Autopay
or a card) and charges every cycle. The app only opens the gateway's checkout. All calls are signed in.

1. **Start:** `POST /v1/app/subscriptions {"plan_id": "…", "method": "upi" | "card", "skip_trial": false}` → 201.
   For a paid trial (`skip_trial` omitted/false and `trial_used` false), `amount_minor` and `razorpay.amount`
   are the trial price and `trial_days` is set (null otherwise). Passing `"skip_trial": true` starts the full
   recurring plan immediately on Day 1 — and is also allowed while the user is on an active paid trial
   (early upgrade): Studio keeps the existing trial subscription active until the new full-plan mandate
   becomes `active`, then cancels the old trial and revokes its old mandate in `autorev`.

   ```json
   {"id": "…", "status": "pending", "gateway": "razorpay", "plan": {"id": "…", "slug": "monthly", "name": "Monthly"},
    "amount_minor": 19900, "currency": "INR", "trial_days": null, "error": null, "created_at": "…",
    "razorpay": {"key_id": "rzp_test_…", "order_id": "order_…", "customer_id": "cust_…", "amount": 19900,
                 "currency": "INR", "name": "Priya", "email": "priya@example.com", "phone": "9876543210",
                 "method": "upi"},
    "cashfree": null}
   ```

   When `gateway` is `"cashfree"`, `razorpay` is `null` and `cashfree` carries `{environment, subscription_id, subscription_session_id, amount, currency, name, email, phone}` (open Cashfree Subscription Checkout SDK). One-time coin top-ups (`POST /v1/app/topups`) similarly return `cashfree: {environment, order_id, payment_session_id, amount, currency, name, email, phone}` when `gateway` is `"cashfree"`.

   From the Play-installed Android app, this is reached only through Play's billing choice screen: send
   `"play_external_transaction_token"`, the token Play gave the app with the user's choice. Studio
   reports the payment, and each renewal, to Google with it.

   Razorpay needs the payer's email and 10-digit mobile number. They default to the account's; send
   `"phone"` (and optionally `"name"`) when the account lacks one. An account without an email (phone sign-in)
   pays as `user-<mobile>@appjs.tech`, so don't ask for one; `"email"` is still accepted. Errors: 422
   `validation_error` with `field` `email` or `phone` (ask for it and retry), 409 `conflict` (already
   subscribed), 409 `payments_unavailable` (the app takes no payments yet), 502
   `payment_gateway_error` (try again later).
2. **Pay:** open Razorpay Checkout with `key` = `razorpay.key_id`, `order_id`, `customer_id`,
   `recurring: "1"`, and `prefill` {`name`, `email`, `contact` = `phone`, `method`}. The payer approves the
   mandate and the first payment.
3. **Follow:** when Checkout closes (success or not), poll `GET /v1/app/subscriptions/orders/{id}` every
   2-3 s for up to a minute until `status` is no longer `pending`. `active`: the subscription started
   and its first month of credits is granted; refresh `GET /v1/app/me`. `failed`: nothing was charged,
   `error` says why. Still `pending` after a minute: say the payment is being confirmed and check again
   on the next launch (`GET /v1/app/subscriptions/orders` lists the user's checkouts, newest first).
   Studio also checks pending orders with the gateway on its own every few minutes. `cancelled`: the
   checkout wasn't completed within a day; start a new one. (If the payer does complete it later, it
   still turns `active`.)

A paid subscription has `"provider": "razorpay"`. It renews each period on its own (new credits every
month as usual). **Cancel** with `POST /v1/app/subscriptions/current/cancel` → the updated `me`: the
subscription stays active to `current_period_end`, with `cancel_at_period_end: true`, and isn't
charged again. The same happens if the payer revokes the mandate in their UPI app or renewal payments
keep failing. Show "Ends on <date>" and offer to subscribe again.

## Buying coins (one-time top-ups)

Any signed-in user can buy credits with a single payment, on a plan or not; it doesn't start or change a
plan. The app sells them only while `payments.topup` in `GET /v1/app` isn't `null`: offer
`step`, 2 × `step`, … up to `max` credits, at `credit_price_minor` paise each (100 = ₹1). Set in the console:
App settings → Payments → Coin top-ups. A Play-installed app selling through Google Play Billing has no
top-ups yet: they would need in-app products there.

1. **Start:** `POST /v1/app/topups {"credits": 1500}` → 201. Send `"email"` / `"phone"` when the account lacks
   them, as for a plan:
   ```json
   {"id": "…", "status": "pending", "credits": 1500, "amount_minor": 150000, "currency": "INR", "error": null,
    "created_at": "…",
    "razorpay": {"key_id": "rzp_test_…", "order_id": "order_…", "amount": 150000, "currency": "INR",
                 "name": "Priya", "email": "priya@example.com", "phone": "9876543210"}}
   ```
   Errors: 409 `payments_unavailable`, 422 `validation_error` with `field` `credits`, `email` or `phone`, 502
   `payment_gateway_error`.
2. **Pay:** open Razorpay Checkout with `key` = `razorpay.key_id`, `order_id` and `prefill`. It is not a
   mandate: send **no** `customer_id` and no `recurring`.
3. **Follow:** poll `GET /v1/app/topups/{id}` as for a plan until `status` leaves `pending`. `paid`: the credits
   are in the balance; refresh `GET /v1/app/me`. `failed`: it couldn't be started. `cancelled`: not paid
   within a day (it still turns `paid` if the payment does land). `GET /v1/app/topups` lists them, newest first.

Bought credits don't expire and stay when the plan ends.

## Buying a plan (Google Play)

When `payments.google_play` is true, the Play-installed Android app sells the plans that have a
`google_play_product_id` through Google Play Billing (Play Billing Library 8 or later):

1. **Set up** the `BillingClient` with a `PurchasesUpdatedListener` and `enableUserChoiceBilling(listener)`
   (India: Play shows its billing choice screen; elsewhere Play alone). Query `ProductDetails` for the
   plans' product ids (`ProductType.SUBS`) and pick the offer whose `basePlanId` is the plan's
   `google_play_base_plan_id`. For a plan with `trial_enabled`, when `me.trial_used` is false, pick the
   base plan's introductory offer (Play Console: a single-payment phase, e.g. ₹49 for 1 week; Play also
   checks eligibility itself), else the plain base plan. Studio sees the offer phase on the purchase:
   trial credits during it, month 1's credits at the first renewal at the base price.
2. **Buy:** `launchBillingFlow` with that product and offer token and
   `setObfuscatedAccountId(<me.id>)`. Studio refuses a purchase whose account id isn't the signed-in
   user's.
3. **Paid on Play:** for each purchase in `PURCHASED` state, `POST /v1/app/subscriptions/google-play
   {"purchase_token": "…"}` → 200 with the order (`gateway` `google_play`). `active`: the subscription
   started and its first month of credits is granted (Studio acknowledges the purchase); refresh
   `GET /v1/app/me`. `pending`: Play is still waiting for the money (Play's `PENDING` purchases; send them
   again when they turn `PURCHASED`). On every launch, `queryPurchasesAsync(SUBS)` and send any purchase
   that isn't acknowledged yet; repeats return the same order. Errors: 409 `conflict` (another account
   bought it), 422 `invalid_purchase` (Google doesn't know the token), 422 `validation_error` (no plan is
   sold as that Play subscription), 502 `payment_gateway_error` (try again).
4. **Picked Razorpay on the choice screen:** the user choice listener gets `UserChoiceDetails`. Run the
   Razorpay checkout above with its `externalTransactionToken` as `play_external_transaction_token`.

A Play subscription has `"provider": "google_play"`. Play renews it and tells Studio, which grants the
monthly credits as usual. Cancelling: send the user to Play's subscription page
(`https://play.google.com/store/account/subscriptions?sku=<product id>&package=<package>`), where Play
handles it and tells Studio; `POST /v1/app/subscriptions/current/cancel` also works (Studio cancels at
Google). Either way the plan runs to `current_period_end` with `cancel_at_period_end: true`. If Play
can't collect a renewal, access continues through Play's grace period, then stops while the
subscription is on hold, and comes back if the payment is fixed. A refund ends access at once.

## Endpoints

### List templates — `GET /v1/app/templates`

Needs the user's session when the app has **Require sign-in** on (401 `unauthenticated` otherwise).
Returns the app and its **active** templates, in the order set in the app's dashboard. Draft and
deleted templates are never returned.

```json
{
  "app": {"slug": "pixel-fun", "name": "Pixel Fun", "description": "", "platform": "android"},
  "templates": [
    {
      "id": "7d4c…", "slug": "ghibli-gemini", "title": "Ghibli Image Generation",
      "description": "Turns a photo into a hand-painted anime film still.",
      "media_type": "image", "version": 3,
      "inputs": [{"name": "photo", "label": "Your photo", "required": true}],
      "variables": [{"name": "mood", "label": "Mood", "default": "sunny", "max_length": 60,
                     "choices": ["sunny", "rainy"]}],
      "model": "gemini-nano-banana-2.1", "allowed_models": [],
      "has_reference_images": false,
      "cover_url": "/v1/app/templates/ghibli-gemini/cover?v=3",
      "before_url": "/v1/app/templates/ghibli-gemini/before?v=3",
      "cover_gif_url": null,
      "category": "Anime",
      "tags": ["before-after-split"],
      "gif": false,
      "credit_cost": 2,
      "requires": []
    }
  ]
}
```

How to build the screen from it:
- One card per template: `title`, `description`, cover image from `cover_url` (send the same headers;
  it changes when the template changes, so it is safe to cache by URL), or a placeholder when `null`.
- `before_url`: the photo the cover was made from, for a before/after split. The style may have changed the
  pose or the scene, so the two line up only when `tags` has `before-after-split`. It can be
  `null`: show the cover alone then. Load it the same way as `cover_url`.
- `cover_gif_url`: the cover as a moving GIF (under 1 MB, 2.4 s loop), or `null`. When set, show it in place of the still
  cover on the main list, so people see that the style makes GIFs; keep the still under it while it loads. Cache it by URL.
- `category`: the group to list it under (`""` when none is set).
- `tags`: how to show the template (see "Tags" below).
- `inputs`: one image picker per entry; `label` is the text to show; `name` is the form field name.
- `variables`: a text field per entry (max `max_length`), or a dropdown when `choices` is set;
  prefill with `default`. Users may leave them unchanged.
- `allowed_models`: if not empty, the user may pick one of these instead of `model` (optional).
- `GET /v1/app/templates/{slug}` returns one template in the same shape.

The list can change at any time (editors add, reorder, deactivate or delete templates). Fetch it on app
start / pull-to-refresh; don't hard-code slugs.

### Kinds of template and `X-App-Features`

An installed app can't know about kinds of template added after it was released, so it says what it can do
and only gets templates it can run. Without the header, that is: **one photo, sent as `photo`, and an image
result**. Each other thing a template needs has a feature name, listed in its `requires`:

| Feature | Send it when the app | Templates that need it |
|---|---|---|
| `inputs` | draws one picker per entry of `inputs` and sends each file under its slot's `name` | a required slot not named `photo` (a second photo, for example), or no `photo` slot at all |
| `video_output` | plays a result whose `mime_type` is `video/*` | `media_type` `video` |

- Templates that need a feature the app didn't send are left out of the list. Fetching or running one
  anyway is 409 `app_update_required` with `details: [{"requires": ["video_output"]}]`; nothing is charged.
- An optional extra slot needs no feature: an app that ignores it still works.
- Rangpix for Android sends `inputs` since 0.1.7. It sends `video_output` too since 0.1.11; older ones never see video templates.
- Send a feature only once the app really supports it. Unknown names are ignored.

### Tags

`tags` are hints an editor sets on a template in the console. An app acts on the ones it knows and **ignores the
rest**, so a template always works without them:

| Tag | What the app does | An app that doesn't know it |
|---|---|---|
| `before-after-split` | shows `before_url` and `cover_url` as one picture with a line to drag between them (they have the same pose and framing) | shows `before_url` small over a corner of `cover_url`, or the cover alone |
| `new` | puts a "New" badge on its tile | nothing |
| `trending` | shows it in the swiping cards at the top of Home, in the order of the list; the first 5 only, so tag 3 to 5. With none tagged, the first template is the one card | shows the first template as the one card |

A tag never says what a template needs in order to run, such as a second photo or a video player: that is
worked out from its inputs and output and listed in `requires` (above), so the two can't disagree. For two
photos, name the slots with their labels ("Him", "Her"): the app draws one picker per entry of `inputs`.

### GIFs

`gif` (true or false) on a template says whether its finished pictures can also be had as a short looping GIF. It is
set in the console (the template's **GIF effect**: fireworks, confetti, snow or sparkle) and can change at any time, so
read it from the list, not from the picture. When it is true, offer "Make it a GIF" on a finished picture:

`GET /v1/app/generations/{id}/gif` → the GIF (`image/gif`, about 490 × 612 at 4:5, around 1 MB, 2.4 s loop), or a `307`
to it. It costs no credits. The first request draws it, which takes a few seconds; later ones are quick. 404 `not_found`:
the job isn't finished, isn't this user's, isn't an image, or the template has GIFs off. The effect is drawn over the
picture, which itself doesn't change, so words in the picture stay as they are.

With **Moving cover** on as well, the template also has a `cover_gif_url`: its cover drawn with the same effect.

### Run a template — `POST /v1/app/templates/{slug}/generations`

`multipart/form-data`:
- one **file** per input slot, field name = the slot `name` (e.g. `photo`). PNG, JPEG or WebP,
  at most 10 MB. The order of the files doesn't matter: the model gets them in the order of `inputs`. Downscale large camera photos on the device first (long side ~2048 px is enough);
  the server downscales to 2048 anyway and strips EXIF/GPS.
- `variables` (optional): JSON object as a string, e.g. `{"mood": "rainy"}`.
- `model` (optional): one of `allowed_models`.
- `aspect_ratio` (optional): requested output ratio such as `1:1`, `4:5`, or `9:16` (snapped to the model's nearest supported ratio; lets clients upload the full uncropped photo instead of cropping on-device).

Response `202` with the job (see below), `status: "queued"`, plus `credits`: the signed-in user's
balance after paying for this run (`null` without a signed-in user).

### Poll a job — `GET /v1/app/generations/{id}`

Poll every 2 s (back off to 5 s after 30 s) until `status` is `succeeded` or `failed`. Image jobs
usually take 5–30 s; video can take minutes.

```json
{
  "id": "1f0e…", "status": "succeeded", "media_type": "image",
  "template": {"id": "7d4c…", "slug": "ghibli-gemini", "title": "Ghibli Image Generation", "version": 3},
  "inputs": [{"id": "…", "slot": "photo", "url": "/v1/app/inputs/…", "mime_type": "image/jpeg", "width": 768, "height": 1024}],
  "assets": [{"id": "…", "url": "/v1/app/assets/…", "mime_type": "image/png", "width": 768, "height": 1024,
              "size_bytes": 1234567, "duration_seconds": null}],
  "error": null, "attempt": 1, "max_attempts": 3,
  "created_at": "…", "started_at": "…", "finished_at": "…"
}
```

- `assets[].url`: download with the same headers. Use `mime_type` to choose image vs. video view.
  File URLs (`assets[].url`, `inputs[].url`, `cover_url`, `before_url`) may answer `307` to a short-lived URL on
  the storage bucket or CDN: follow redirects (OkHttp and `fetch()` do by default) and don't store the
  redirect target, only the `/v1/app/...` URL. An input photo can be gone (`404`) after the server's
  retention period; show a placeholder.
- `failed` jobs carry `error.code`: `content_policy` (every model tried refused this photo/prompt; tell the
  user to try another photo), `timeout`, `provider_unavailable`, `worker_lost`, `invalid_request`,
  `internal_error`. A job may show `queued` again with `attempt` > 1 while it is retried; keep polling.
- `GET /v1/app/generations` lists the signed-in user's recent jobs (without a session: this device's,
  needs `X-Device-Id`), newest first. Use it for "My creations".

A job can only be read by the app that created it: a signed-in user's job only by that user (on any
device); a job made without a session only with the same device id.

### Report an image — `POST /v1/app/generations/{id}/report`

Google Play's AI-Generated Content policy asks AI apps to let users report offensive output, so put a
"Report" action on every generated image.

```json
{"reason": "sexual", "note": "optional, up to 1000 characters"}
```

`reason` is one of `sexual`, `violent`, `hateful`, `illegal` (for example someone's likeness misused),
`other`. The answer is `{"id", "job_id", "reason", "status": "open", "created_at"}`. Only the job's
owner can report it (`404` otherwise). Reporting the same job again replaces the reason and note and
reopens the report. The app's admins see reports in the console (app page, "Reports").

## Errors

Every error is JSON: `{"error": {"code": "...", "message": "...", "field": "...", "details": [...]}}`.

| Status | `code` | Meaning / what to do |
|---|---|---|
| 401 | `unauthenticated` | missing, wrong or revoked `X-App-Key` (the build has an old key), or the user's session is missing or has ended (sign in again), or a template that costs credits was run without signing in |
| 401 | `invalid_token` | the Google or Firebase ID token was refused |
| 400 | `otp_invalid` / `otp_expired` | wrong code (`attempts_left` in details) / ask for a new code |
| 402 | `insufficient_credits` | not enough credits for this template; `details` has `credits` and `required` |
| 403 | `app_disabled` | the app was switched off in the console; show a maintenance message |
| 403 | `account_blocked` | the user was blocked by an admin |
| 403 | `sign_in_method_disabled` | this sign-in method is off for the app |
| 404 | `not_found` | template no longer enabled/active, or job not visible; refresh the list |
| 409 | `app_update_required` | this app version can't run the template; ask the user to update the app |
| 413 | `payload_too_large` | photo over 10 MB |
| 422 | `validation_error` | `details[]` has `{field, message}`: `photo` (not an image / missing), `variables.mood`, `model` |
| 429 | `plan_limit_reached` | the user's unlimited plan is at one of its limits; `details[0].resets_at` says until when |
| 429 | `rate_limited` | the app's daily limit or this device's hourly limit is reached; ask the user to try later |
| 503 | `provider_unavailable` | the model behind the template isn't available on the server right now |

## Kotlin (OkHttp) sketch

```kotlin
val client = OkHttpClient.Builder()
    .addInterceptor { chain ->
        val req = chain.request().newBuilder()
            .header("X-App-Key", BuildConfig.STUDIO_APP_KEY)
            .header("X-Device-Id", installId)          // UUID generated once, stored in prefs
        session.token?.let { req.header("Authorization", "Bearer $it") }   // after sign-in
        val res = chain.proceed(req.build())
        if (res.code == 401 && session.token != null) session.clear()       // ended: show sign-in
        res
    }.build()

// sign in with a phone code
val sent = post("$base/v1/app/auth/otp/send", """{"phone":"9876543210"}""")   // -> challenge_id
val signIn = post("$base/v1/app/auth/otp/verify", """{"challenge_id":"$id","code":"$code"}""")
session.token = signIn.token                                                 // EncryptedSharedPreferences

// or with Google: Credential Manager ID token for config.sign_in.google_client_id
val signIn = post("$base/v1/app/auth/google", """{"id_token":"${credential.idToken}"}""")

// list
val catalog = client.newCall(Request.Builder().url("$base/v1/app/templates").build()).execute()

// run
val body = MultipartBody.Builder().setType(MultipartBody.FORM)
    .addFormDataPart("photo", "photo.jpg", jpegBytes.toRequestBody("image/jpeg".toMediaType()))
    .addFormDataPart("variables", """{"mood":"rainy"}""")
    .build()
val job = client.newCall(Request.Builder()
    .url("$base/v1/app/templates/ghibli-gemini/generations").post(body).build()).execute()

// poll GET $base/v1/app/generations/{id} until status is succeeded/failed,
// then load assets[0].url (prefix with $base) through the same client.
```

With Glide/Coil, load `cover_url`, `before_url` and asset URLs through the same OkHttp client so the headers are sent.

## Try it with curl

```bash
KEY=cak_...; DEV=test-device-1; B=http://<server>:8010
curl -H "X-App-Key: $KEY" -H "X-Device-Id: $DEV" $B/v1/app
curl -H "X-App-Key: $KEY" -H "X-Device-Id: $DEV" -H "Content-Type: application/json" \
     -d '{"phone":"9876543210"}' $B/v1/app/auth/otp/send          # dev server: the code is in the api log
curl -H "X-App-Key: $KEY" -H "X-Device-Id: $DEV" -H "Content-Type: application/json" \
     -d '{"challenge_id":"<id>","code":"<code>"}' $B/v1/app/auth/otp/verify
AUTH="Authorization: Bearer cas_..."                                # add -H "$AUTH" below when sign-in is required
curl -H "X-App-Key: $KEY" -H "X-Device-Id: $DEV" -H "$AUTH" $B/v1/app/me
curl -H "X-App-Key: $KEY" -H "X-Device-Id: $DEV" $B/v1/app/templates
curl -H "X-App-Key: $KEY" -H "X-Device-Id: $DEV" -F photo=@me.jpg -F 'variables={"mood":"rainy"}' \
     $B/v1/app/templates/ghibli-gemini/generations
curl -H "X-App-Key: $KEY" -H "X-Device-Id: $DEV" $B/v1/app/generations/<job id>
curl -H "X-App-Key: $KEY" -H "X-Device-Id: $DEV" -o out.png $B/v1/app/assets/<asset id>
```

## Security

- An app key shipped inside an APK **can be extracted**. Treat it as an identifier, not a secret:
  anyone with it can run the app's enabled templates. What limits the damage:
  - per-app **daily job limit** and per-device **hourly limit** (set them in the console);
  - **key rotation**: create a new key, ship it in an update, then revoke the old one;
  - **disable** the app in the console to stop all calls at once.
- Stronger options for later: Google Play Integrity attestation per request, or calling this API from
  your own backend instead of from the device.
- Serve the API over **HTTPS** before release; on plain HTTP the key and users' photos cross the
  network unencrypted. (Android also blocks cleartext HTTP by default.)
- Users' photos are stored on the server with the job and sent to the AI provider behind the
  template. Cover this in the app's privacy policy.
- The session token is the user's identity: keep it in encrypted storage, never log it. Credits are only
  ever changed by the server; the app shows the balance from `/v1/app/me`.
