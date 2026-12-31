# restyle (Android)

Kotlin + Jetpack Compose + Material 3 client for the AppJs Studio app `restyle-ai` (shown to people as Rangpix; Restyle AI until 0.1.7, which Google rejected for its name): Login → OTP →
Templates → Add photo → Result, plus credits and subscribe. Lives in the appjs monorepo (`appjs/restyle/`).

**The readme's "Phase 1, fake backend" table is out of date.** `data/Api.kt` is a real client for
AppJs Studio's `/v1/app/*` (contract: `../studio/docs/APPS_API.md`). Check `Services.kt` for
which pieces still use fakes before assuming either way.

## Layout (`app/src/main/java/com/appjs/restyle/`)

- `MainActivity.kt` (navigation) · `AppViewModel.kt` (session, credits, draft, result)
- `data/`: `Api.kt` (HTTP client), `Services.kt` (`AuthService` / `ImageGenerator` interfaces + fakes),
  `GoogleAuth.kt` (Credential Manager), `FirebasePhoneAuth.kt` (phone codes through Firebase Auth when
  Studio's `sign_in.phone_provider` is `firebase`; otherwise Studio's own `/auth/otp/*`), `RazorpayCheckout.kt` (Razorpay Checkout SDK; MainActivity is
  its result listener), `PlayBilling.kt` (Google Play Billing with user choice billing: when Studio's
  `payments.google_play` is on, plans are bought through Play and a Razorpay pick on Play's choice screen
  runs Razorpay Checkout with Play's token; with it off the app sells nothing and shows "coming soon",
  because Play's payments policy forbids an in-app checkout of its own), `MetaEvents.kt` (Meta app events for ads: install, sign-up, checkout, StartTrial / Subscribe; needs `meta.appId`), `LocalStore.kt`, `Models.kt` (plans, placeholder prices)
- `ui/screens/`: `SplashScreen`, `AuthScreens`, `HomeScreen` (3 bottom tabs: **Styles**, **Travel** / "Your AI Passport" with `TravelAnywhereCard` hero + `Travel` category destinations, **My creations** synced from `GET /v1/app/generations`; top-right avatar opens **Profile**), `CreateScreens` (2-state `UploadScreen` with `StyleHeaderRow` + `StylePickerSheet` and adaptive `OptionPicker`, no ratio picker; `ResultScreen`), `SubscribeScreen` (dominant cold-traffic trial CTA + secondary Day-1 full-plan option + early upgrade from trial), `TopUpScreen` (presets + custom ₹100–₹5,000), `UpiPicker` (includes `PayingOverlay` progress UI), `QrSheet` · `ui/components/`, `ui/theme/`

A new photo style needs no app release: its name, price, category, photo slots, options and tags come from Studio
(`Templates.fromApi`). Don't add per-style code or slugs. A style with `gif` on gets "Make it a GIF" on its results (Studio draws it, free), one with a
`cover_gif_url` moves on Home, and a video style
plays, saves and shares as a video (`ui/components/MovingPictures.kt`; no video style is live yet). The app sends `X-App-Features: inputs,video_output,unlimited_plans` and acts on the tags
`before-after-split`, `new` and `trending`; a new kind of behaviour means a new tag or feature in `../studio/docs/APPS_API.md` first.

## Config: `local.properties` (not in VCS, holds secrets)

```properties
appjs.baseUrl=http://10.0.2.2:8010     # debug builds; default is the emulator's route to Studio on the host
appjs.appKey=cak_...                   # blank → Api throws "no_app_key"
# release builds (Play): checkReleaseConfig fails the build unless these are set
appjs.release.baseUrl=https://<studio domain>/api
appjs.release.appKey=cak_...           # blank = appjs.appKey
release.storeFile=/path/to/upload-keystore.jks
release.storePassword=...
release.keyAlias=upload
release.keyPassword=...
# Firebase phone sign-in (only used when Studio's phone provider is Firebase): the Android app in the
# Firebase project Studio names; google-services.json's mobilesdk_app_id and current_key
firebase.appId=1:1234567890:android:abc123
firebase.apiKey=AIza...
# Meta app events, release builds only (blank = off; developers.facebook.com, the Rangpix app)
meta.appId=1234567890
meta.clientToken=...
```

With Meta events on, Play Console must say the app uses an advertising ID (for advertising) and the Data safety form must
list device IDs, app interactions and purchase history as shared with Meta; `../website/privacy.html` section 5 says what Meta gets.

Google sign-in has no build setting: the Web client id comes from Studio (`GET /v1/app`). Firebase is
set up in code (no google-services.json or its Gradle plugin): app id and API key from the build, project
id from Studio. Firebase needs the SHA-1 and SHA-256 of every signing key (debug, upload, Play app
signing) on its Android app, or phone sign-in falls back to a reCAPTCHA page or fails. Release
builds are minified with R8 (`app/proguard-rules.pro` keeps Razorpay's classes); try a release build
on a device after adding a library.

## Commands

```bash
export JAVA_HOME="/Applications/Android Studio.app/Contents/jbr/Contents/Home"
./gradlew assembleDebug                                    # the only check; there are no unit tests
./gradlew bundleRelease                                    # Play upload: app/build/outputs/bundle/release/
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

For a copy installed outside Play, `./gradlew assembleRelease -PupiDirect=true` (version suffix `-upi`) sells plans
with UPI Autopay through Razorpay only: no card, no Play Billing, whatever Studio's `google_play` says. It breaks Play's
payments policy, so the bundle tasks refuse it unless `-PupiDirectBundle=true` is added too: only when the owner asks.
The Subscribe and TopUp screens pre-warm Razorpay's WebView (`RazorpayCheckout.warmUpUpi`), show one installed UPI app
above the pay button ("Change" lists the others, `ui/screens/UpiPicker.kt`), and display `PayingOverlay` during UPI
handoff and confirmation. Razorpay's custom UI SDK opens the UPI app on the autopay request; if it can't, the same order
opens in Razorpay Checkout. "Show QR code" (`ui/screens/QrSheet.kt`) draws the same `upi://` link for a UPI app on
another phone, and the app polls Studio until it's paid.

To run against a real backend, start `../studio` on :8010 first.

Play Billing only works in a build Play knows: the same package (`com.appjs.restyle`) uploaded to a
testing track, installed by a license tester. Elsewhere Subscribe says the plan isn't available on Google Play.

## Rules

- People see **coins**; the API and the code say `credits`. Anything shown on screen says coins
  (`creditsLabel(n)` does). Coin top-ups (`vm.topUpOffer`, one-time Razorpay payment, UPI build only) are
  gated strictly to active, non-trial, non-cancelled subscribers who have run out of coins (`canTopUp`,
  `canTopUpForTemplate`). Paid-trial users who run out of coins get the early-upgrade flow to the full
  monthly plan (`canUpgradeFromTrial`); everyone else gets the subscription screen. Profile `BalanceCard`
  shows `"No active plan"` when there is no subscription or it is cancelled.
- On an unlimited plan (`vm.unlimited`) what `vm.covers(t)` says costs no coins and shows no coin price; the server
  enforces the plan's limits, the app only shows them. A subscriber on a coins plan can move up (`canUpgradeToUnlimited`).
- `SubscribeScreen` opens by itself after sign-in and on launch or return only when Studio's `subscribe_prompt` says so
  (console: App settings → Plans → Subscribe screen), over Home only, for people with no plan (`settleOpening`).
- Keep `topup_step` in Studio compatible with older live builds (e.g. `0.1.11` uses `step` as its minimum
  amount, so keep `topup_step = 100` until older versions phase out).
- Keep the UI behind the `data/` interfaces. Backend changes shouldn't touch screens.
- If the API shape has to change, change appjs-studio (routes + `APPS_API.md`) first, then this client.
- Toolchain: minSdk 29, compile/target 37, AGP 9.4.1, Gradle 9.8.2, Kotlin 2.4.21. Don't bump these
  as a side effect.
