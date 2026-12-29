# Mirra AI (`mirra/`) — Android Virtual Try-On & Fashion Lookbook App

Consumer AI fashion mirror & virtual try-on Android app (`com.appjs.mirra`) talking to AppJs Studio (`slug: mirra-ai`).

## Architecture
- **Package:** `com.appjs.mirra` (`minSdk 29`, `compileSdk`/`targetSdk 37`, AGP `9.4.1`, Gradle `9.8.2`, Kotlin `2.4.21`)
- **Theme:** Warm ivory editorial light mode (`MirraTheme` / `MColors`: `#FAF8F5` canvas, `#171614` espresso ink, `#B85D43` rose-terracotta accent, Serif display typography + `Inter` UI)
- **Key features:**
  - **My Model:** Users save 1 portrait photo once (`LocalStore.myModelPath`); auto-attached to slot 0 across all try-ons and lookbooks.
  - **Try Any Outfit:** 2-slot Studio template (`try-on` tag) accepting `Your photo` + any outfit screenshot; also wired to Android `ACTION_SEND` (`image/*`) so users can tap **Share → Mirra AI** directly from Myntra, Ajio, Zara, or Pinterest.
  - **Women / Men / All Lookbooks:** Filtered dynamically by Studio tags (`women`, `men`) and occasion category (`Wedding`, `Ethnic`, `Office`, `Party`, `Casual`).
  - **Wardrobe & A vs B Compare:** Pick any 2 saved try-ons in Wardrobe to export & share a side-by-side `"Which look? A or B · Mirra AI"` poll card.
  - **Auth & Billing:** Reuses AppJs Studio `/v1/app/*` session auth, coins wallet (`creditsLabel`), Razorpay UPI Autopay, and Google Play Billing.

## Local Build & Verification
```bash
cd mirra
export JAVA_HOME="/Applications/Android Studio.app/Contents/jbr/Contents/Home"
./gradlew assembleDebug
```
*(Config lives in gitignored `mirra/local.properties`: `sdk.dir`, `appjs.baseUrl`, `appjs.appKey`, `firebase.appId`, `firebase.apiKey`.)*
