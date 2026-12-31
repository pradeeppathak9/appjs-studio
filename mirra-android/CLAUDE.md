# Drapix (`mirra-android/`) — Android Virtual Try-On & Fashion Lookbook App

Consumer AI fashion mirror & virtual try-on Android app (`com.appjs.mirra`) talking to AppJs Studio (`slug: mirra-ai`).

## Architecture
- **Package:** `com.appjs.mirra` (`minSdk 29`, `compileSdk`/`targetSdk 37`, AGP `9.4.1`, Gradle `9.8.2`, Kotlin `2.4.21`)
- **Theme:** Warm ivory editorial light mode (`MirraTheme` / `MColors`: `#FAF8F5` canvas, `#171614` espresso ink, `#B85D43` rose-terracotta accent, Serif display typography + `Inter` UI)
- **Launcher Icon:** Cut-paper geometric vector `M` adaptive icon (`ic_launcher_background.xml` `#F6DFD2`, `ic_launcher_foreground.xml`, `ic_launcher_monochrome.xml`) matching Rangpix's vector design system.
- **Key features:**
  - **My Model:** Users save 1 portrait photo once (`LocalStore.myModelPath`); auto-attached to slot 0 across all try-ons and lookbooks.
  - **Try Any Outfit:** 2-slot Studio template (`try-on` tag) accepting `Your photo` + any outfit screenshot; also wired to Android `ACTION_SEND` (`image/*`) so users can tap **Share → Drapix** directly from shopping apps or gallery.
  - **Women / Men / All Lookbooks:** Filtered dynamically by Studio tags (`women`, `men`) and occasion category (`Wedding`, `Ethnic`, `Office`, `Party`, `Casual`).
  - **Wardrobe & A vs B Compare:** Pick any 2 saved try-ons in Wardrobe to export & share a side-by-side `"Which look? A or B · Drapix"` poll card.
  - **Auth & Billing:** Google-only sign-in (`GoogleAuth.kt` via Credential Manager), AppJs Studio `/v1/app/*` session auth (`X-App-Features: inputs,video_output,unlimited_plans,cashfree`), coins wallet (`creditsLabel`), **Cashfree PG SDK `2.8.1`** (`CashfreeCheckout.kt` for `ON_DEMAND` UPI Autopay subscriptions & one-time coin top-ups), and Google Play Billing.
  - **Unlimited plans & Subscribe screen:** same as `restyle/` (its `CLAUDE.md` says how): `vm.unlimited`, `vm.covers(t)`, `canUpgradeToUnlimited`, and `settleOpening`, which opens `SubscribeScreen` over Home when Studio's `subscribe_prompt` says so. Change both apps together.
- **Play Store listing & assets:** `mirra-android/play-store/listing.md` and `mirra-android/play-store/assets/` (`icon-512.png`, `feature-graphic-1024x500.png`).

## Local Build & Release Commands
```bash
cd mirra-android
export JAVA_HOME="/Applications/Android Studio.app/Contents/jbr/Contents/Home"

# Debug build
./gradlew assembleDebug

# Signed Play Store AAB (standard Play Billing)
./gradlew bundleRelease

# Signed UPI-direct AAB + APK (only when explicitly requested by owner)
./gradlew bundleRelease assembleRelease -PupiDirect=true -PupiDirectBundle=true
```
*(Config and upload signing keys live in gitignored `mirra-android/local.properties`: `sdk.dir`, `appjs.baseUrl`, `appjs.appKey`, `appjs.release.baseUrl`, `appjs.release.appKey`, `release.storeFile`/`storePassword`/`keyAlias`/`keyPassword`, `firebase.appId`, `firebase.apiKey`.)*
