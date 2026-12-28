# Rangpix Android — International Launch Plan

Concrete architecture, product, and compliance plan for launching **Rangpix (`com.appjs.restyle`)** on Google Play outside India using a single Android `.aab` and the existing **AppJs Studio (`studio/`)** backend.

> **Scope:** Android only (`restyle/` + `studio/`). iOS (`restyle-ios/`) is tracked separately on `feat/rangpix-ios`.

---

## Current Readiness vs. Gaps

A large portion of international Android support is already implemented in the codebase. The table below maps what is ready today against what still assumes India / INR / UPI.

| Area | Already Built | Gaps to Close for International | Key Files |
|---|---|---|---|
| **Subscriptions (Billing)** | Full Google Play Billing v2 flow (`BillingClient`, User Choice Billing, localized `formattedPrice`, server-side verification, acknowledgment, RTDN Pub/Sub webhook, reconciliation) | Production Play builds currently ship with `-PupiDirect=true -PupiDirectBundle=true` (Razorpay UPI Autopay only). Need Play Console subscription/intro-offer setup, RTDN webhook wired, and Play release built without `-PupiDirect=true`. | [`PlayBilling.kt`](../restyle/app/src/main/java/com/appjs/restyle/data/PlayBilling.kt), [`google_play.py`](../studio/studio/endusers/google_play.py), [`build.gradle.kts`](../restyle/app/build.gradle.kts) |
| **Subscription UI & Currency** | `PlayOffer` fetches localized `formattedPrice` (`$`, `£`, `€`) directly from Play | Audit `SubscribeScreen.kt` so trial CTA, Day-1 (`skip_trial`) CTA, and renewal copy always prefer `PlayOffer` prices when Play Billing is active and never fall back to Studio `INR` (`₹`) strings. | [`SubscribeScreen.kt`](../restyle/app/src/main/java/com/appjs/restyle/ui/screens/SubscribeScreen.kt), [`Models.kt`](../restyle/app/src/main/java/com/appjs/restyle/data/Models.kt) |
| **Coin Top-Ups** | Custom/variable INR top-ups (`₹100`–`₹5,000`) via Razorpay | No Google Play one-time consumable (`ProductType.INAPP`) flow yet. MVP: hide top-ups for `google_play` subscribers. Phase 2: fixed Play coin packs + verify/consume endpoint. | [`TopUpScreen.kt`](../restyle/app/src/main/java/com/appjs/restyle/ui/screens/TopUpScreen.kt), [`AppViewModel.kt`](../restyle/app/src/main/java/com/appjs/restyle/AppViewModel.kt) |
| **Authentication** | Google Sign-In works globally; Studio `normalize_phone` supports E.164 | `AppViewModel.kt` hardcodes `countryCode = "+91"` and 10-digit Indian formatting. International SMS OTP is costly and attracts SMS pumping. MVP: hide Phone OTP outside `IN` (Google Sign-In only). | [`AppViewModel.kt`](../restyle/app/src/main/java/com/appjs/restyle/AppViewModel.kt), [`AuthScreens.kt`](../restyle/app/src/main/java/com/appjs/restyle/ui/screens/AuthScreens.kt), [`service.py`](../studio/studio/endusers/service.py) |
| **Templates & Covers** | Travel / AI Passport (`Travel Anywhere`, Paris, Tokyo, Dubai) and universal Editorial styles work globally | Top feed and covers are currently India-centric (`If It Snowed in Delhi`, `90s Chiffon & Retro Cinema`, Indian festive/wedding themes). Add lightweight `X-App-Country` region filtering/ordering. | [`HomeScreen.kt`](../restyle/app/src/main/java/com/appjs/restyle/ui/screens/HomeScreen.kt), [`client.py`](../studio/studio/api/client.py) |
| **Meta Ads Attribution** | `MetaEvents.kt` uses dynamic `order.currency`; Meta SDK auto-logs Google Play Billing purchases in local currency | Run separate campaigns/ad sets by geo tier (never mix Tier-1 and India in one ad set); lead with `Travel Anywhere` and universal portrait hooks. | [`MetaEvents.kt`](../restyle/app/src/main/java/com/appjs/restyle/data/MetaEvents.kt) |
| **Play AI Policy & Privacy** | In-app account deletion (`DELETE /v1/app/me`) and privacy/terms pages on `appjs.tech` | Add in-app **Report / Flag AI image** button on generated results (Play AI-Generated Content policy), update Privacy Policy for GDPR/UK/US, verify Data Safety form, and add Google UMP consent if running personalized ads in EEA/UK. | [`CreateScreens.kt`](../restyle/app/src/main/java/com/appjs/restyle/ui/screens/CreateScreens.kt), [`website/`](../website/) |
| **Global Media Latency** | Studio serves covers/assets via storage URLs | Ensure covers and generated assets are served over Cloudflare R2 public/CDN URLs so US/EU browsing doesn't bottleneck on the single VPS. | [`studio/storage/`](../studio/studio/storage/) |

---

## Section 1 — Payments (Google Play Billing & Top-Ups)

### Why UPI Direct Cannot Be Used Internationally
- Live Play release `0.1.12` was built with `-PupiDirect=true -PupiDirectBundle=true` (Razorpay UPI Autopay only).
- Outside India, UPI apps do not exist, [`payments.py`](../studio/studio/endusers/payments.py) validates 10-digit Indian mobile numbers (`indian_mobile`), and Google Play strictly enforces Google Play Billing for digital subscriptions outside markets with an approved alternative billing program.

### Switching to Google Play Billing (Single APK)
- Build Play Store bundles normally (`./gradlew bundleRelease` **without** `-PupiDirect=true`).
- [`PlayBilling.kt`](../restyle/app/src/main/java/com/appjs/restyle/data/PlayBilling.kt) already enables **User Choice Billing**:
  - **In India:** Play shows its billing choice screen so users can pick either Google Play or Razorpay UPI Autopay (with Studio reporting external transactions via `play_external_transactions`).
  - **Outside India:** Play bills directly using the user's local payment methods (cards, PayPal, carrier billing, Google Pay) in local currency.
- **Play Console & Studio Configuration:**
  1. Create/verify the Play subscription product, base plan (monthly — and optionally weekly for Tier-1 conversion tests), and introductory offer (paid trial, e.g., `$0.99`–`$1.99` for 3–7 days) in Play Console.
  2. Set **country-by-country pricing** in Play Console (e.g., `$9.99`–`$19.99/mo` or `$4.99`–`$7.99/wk` in Tier-1 markets while keeping `₹499/mo` in India). Play automatically handles currency conversion, VAT, and sales tax.
  3. Set `google_play_product_id` and `google_play_base_plan_id` on the active Studio plan(s).
  4. Configure the Google Play Developer API service account and Pub/Sub push subscription pointing to Studio's `POST /v1/webhooks/google-play?token=...` endpoint ([`google_play.py`](../studio/studio/endusers/google_play.py)).
- **Android UI Audit (`SubscribeScreen.kt`):**
  - Confirm that when `vm.playEnabled` is true, **every** user-facing price (trial CTA, Day-1 `skip_trial` CTA, renewal fine print, plan card) renders `PlayOffer.price` and `PlayOffer.trialPrice` rather than falling back to Studio's `INR` (`₹`) strings.
  - Ensure `skip_trial` on Google Play purchases the base plan `offerToken` directly without the intro `trialToken`.

### Coin Top-Ups Strategy
- **Phase 1 (MVP International Launch):** Hide the custom Razorpay top-up flow for `google_play` subscribers (or show only for `razorpay` subscribers) so international users never hit an INR/UPI checkout.
- **Phase 2 (Full Top-Up Parity):**
  - Create fixed consumable one-time products (`ProductType.INAPP`) in Play Console (e.g., `rangpix_coins_100`, `rangpix_coins_250`, `rangpix_coins_500`) with localized pricing per country.
  - Query `ProductType.INAPP` product details in [`PlayBilling.kt`](../restyle/app/src/main/java/com/appjs/restyle/data/PlayBilling.kt), launch billing flow, and verify + consume on Studio via a new `POST /v1/app/topups/google-play` endpoint (idempotent on `purchaseToken`).

---

## Section 2 — Authentication

- **Google Sign-In** already works worldwide via Android Credential Manager with no changes required.
- **Phone OTP (`+91` hardcoded):**
  - [`AppViewModel.kt`](../restyle/app/src/main/java/com/appjs/restyle/AppViewModel.kt) hardcodes `val countryCode = "+91"` and 10-digit Indian phone formatting.
  - Firebase international SMS OTP costs `$0.05`–`$0.20` per SMS in many markets and is a frequent target for SMS-pumping fraud.
- **MVP International Approach (Recommended):**
  - Detect country via `Locale.getDefault().country` (or Play Billing country when available) and **hide Phone OTP outside `IN`**, presenting **Continue with Google** as the clean, single sign-in path for international Android users.
- **Optional Future Expansion:**
  - If phone login is ever needed abroad, add a country-code picker in [`AuthScreens.kt`](../restyle/app/src/main/java/com/appjs/restyle/ui/screens/AuthScreens.kt) that passes full E.164 numbers to Firebase (Studio's `normalize_phone` in [`service.py`](../studio/studio/endusers/service.py) already accepts E.164) and enable strict allow-lists in **Firebase Authentication → Settings → SMS Region Policy**.

---

## Section 3 — Templates & Catalog Localization (Single APK)

- **What already converts globally:** The **Travel / AI Passport** tab (`Travel Anywhere`, Paris, Tokyo, Dubai, etc.) and universal styles (Editorial, Old Money, Studio Headshots, Cyberpunk, 90s Yearbook, Couple/Pet, New Year).
- **What is India-specific:** Templates with Indian regional hooks (`If It Snowed in Delhi`, `90s Chiffon & Retro Cinema`, Indian festive/wedding themes) and India-only cover aesthetics.
- **Backward-Compatible Region Filtering Design:**
  - **Android client:** Send an `X-App-Country: <ISO-2>` header (e.g., `US`, `GB`, `IN`) on `/v1/app/*` requests derived from `Locale.getDefault().country` (uppercase 2-letter code).
  - **Studio backend (`GET /v1/app/templates` in [`client.py`](../studio/studio/api/client.py)):**
    - Support lightweight region tags on templates (e.g. `region:in` for India-only templates; untagged templates are global).
    - When `X-App-Country` is present and not `IN`, exclude `region:in` templates (and optionally prioritize `region:global` or Travel/Editorial templates).
    - When `X-App-Country` is absent (older live Android builds `<= 0.1.12`), preserve existing behavior so older clients remain 100% compatible.

---

## Section 4 — Google Play Console, Policy, Legal & Tax

### Rollout Waves
Do not enable all 175+ countries on Day 1. Start with high-ARPU English-speaking markets where existing English UI/copy works immediately:
- **Wave 1 (MVP):** United States (`US`), United Kingdom (`GB`), Canada (`CA`), Australia (`AU`), United Arab Emirates (`AE`), Singapore (`SG`).
- **Wave 2 (Scale):** Western Europe (`DE`, `FR`, `NL`, `ES`, `IT`, `SE`), rest of GCC (`SA`, `QA`), and Southeast Asia (`MY`, `PH`).

### Play Store Economics & Listing
- **15% Reduced Service Fee:** Enroll in Google Play's **15% service fee tier** (applies to the first `$1M/year` in Play revenue — cuts Play's fee in half from 30% to 15%). Because AI image generation costs stay flat (`~$0.03`–`$0.06`/image) while Tier-1 ARPU is 3x–5x India, unit economics improve significantly.
- **Localized Store Listing:** Add a dedicated `en-US` Play Store listing (separate from `en-IN` / `en-GB` in [`listing.md`](../restyle/play-store/listing.md)) with globally appealing screenshots leading with **AI Travel Passport** and universal portrait styles.

### Play Policies, Privacy & Tax
- **Play AI-Generated Content Policy:** Google Play requires an in-app **Report / Flag offensive AI content** mechanism for generative AI apps. Add a lightweight "Report" action on generated results in [`CreateScreens.kt`](../restyle/app/src/main/java/com/appjs/restyle/ui/screens/CreateScreens.kt) posting to a minimal Studio endpoint (e.g., `POST /v1/app/generations/{id}/report`) that logs the report for review.
- **Privacy Policy & GDPR / UK / US:**
  - Update the Privacy Policy in [`website/`](../website/) to explicitly state how uploaded selfies are processed by third-party AI model providers, the retention window for uploaded inputs and generated outputs, and how users delete their account/data (already supported via `DELETE /v1/app/me`).
  - Re-verify the Play Console **Data Safety** form (uploaded photos, auth identifiers, Meta SDK app events).
  - If running personalized ads in the EEA/UK, integrate Google's **User Messaging Platform (UMP)** consent dialog before initializing ad tracking for EU/UK users.
- **Tax & Payouts (India-based Entity):**
  - Complete **W-8BEN-E** (or W-8BEN) in Google Payments Center so US withholding tax is minimized under the India–US DTAA.
  - Confirm an active **GST LUT (Letter of Undertaking)** and FIRC process with your CA so foreign inward remittances from Google Ireland / Google LLC qualify as zero-rated export of services (0% GST).

---

## Section 5 — Infrastructure, Performance & Paid Acquisition

- **Global Media CDN:** Serve template cover images and thumbnails through Cloudflare R2 public/CDN URLs so US/UK/EU users get low-latency browsing instead of pulling media from the single VPS (`143.110.178.170`). API latency for generation jobs (15–30s AI inference) is negligible by comparison.
- **Meta Ads:**
  - [`MetaEvents.kt`](../restyle/app/src/main/java/com/appjs/restyle/data/MetaEvents.kt) already uses dynamic currency and lets the Meta SDK auto-log Google Play Billing purchases — no rewrite is required.
  - Keep **India** and **Tier-1** in separate campaigns/ad sets (Tier-1 CPMs are significantly higher; mixing geos causes Meta to spend 95%+ of the budget in India).
  - Lead international creatives with **Travel Anywhere (AI Passport)** and universal portrait/editorial Reels hooks.

---

## Section 6 — Phased Implementation Checklist & Open Decisions

### MVP Launch Checklist (When Ready to Execute)
1. **Play Console & Studio Setup:**
   - Enroll in the 15% service fee tier and complete tax forms.
   - Configure Play subscription product + base plan + intro offer with Wave 1 country pricing.
   - Link `google_play_product_id` / `google_play_base_plan_id` in Studio and verify RTDN webhook delivery (`POST /v1/webhooks/google-play`).
2. **Android Code Changes (`restyle/`):**
   - Audit `SubscribeScreen.kt` so all trial/full-plan/renewal prices read from `PlayOffer` when `playEnabled` is true.
   - Hide Razorpay Top-Up UI when `subscriptionProvider == "google_play"` (until Phase 2 Play `INAPP` packs are added).
   - Hide `+91` Phone OTP outside `IN` (Google Sign-In only abroad).
   - Send `X-App-Country` header on `/v1/app/*` requests.
   - Add a lightweight "Report image" action on generated results.
3. **Studio Backend Changes (`studio/`):**
   - Add `X-App-Country` filtering for `region:in`-tagged templates in `GET /v1/app/templates` (backward-compatible when header is omitted).
   - Add `POST /v1/app/generations/{id}/report` endpoint to log user reports.
   - Tag India-only templates with `region:in` and add 6–10 globally appealing universal/travel covers.
4. **QA & Verification:**
   - Build Play `.aab` **without** `-PupiDirect=true`.
   - Test subscription purchase, intro trial, renewal, cancellation, and account deletion end-to-end using **Google Play License Testers** on an Internal Testing track.
   - Verify non-`IN` locale behavior (Google-only auth, global template feed, localized `$`/`£` prices, no `₹` leaks).
5. **Rollout:**
   - Publish `en-US` Play Store listing & updated Privacy Policy / Data Safety form.
   - Enable Wave 1 countries (`US`, `GB`, `CA`, `AU`, `AE`, `SG`) in Play Console and launch a small Wave 1 Meta test campaign.

### Decisions to Lock Before Starting
1. **India billing mode:** Keep **User Choice Billing** (Play + Razorpay choice screen in India, Play-only abroad) or switch India to pure Play Billing too?
2. **Tier-1 pricing & cadence:** Monthly only (e.g., `$12.99`–`$14.99/mo` with `$0.99` 3-day trial) or add a **Weekly** base plan (e.g., `$4.99`–`$6.99/wk`, which often converts higher on Tier-1 Meta traffic)?
3. **Top-ups at launch:** Hide top-ups for Play subscribers in Wave 1 MVP, or build Play `ProductType.INAPP` coin packs upfront?
4. **Wave 1 countries:** Start with `US + GB + CA + AU + AE + SG`, or test `US` alone first?
