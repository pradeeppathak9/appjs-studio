# restyle-ios (Rangpix iOS)

Native SwiftUI (iOS 17+) client for AppJs Studio app `restyle-ai-ios`, matching Rangpix Android `0.1.12` (Styles, Travel / "Your AI Passport", My Creations, Profile, 2-state Upload, Result with before/after split + Report, StoreKit 2 Subscriptions & Coin Packs).

## Layout

- `Package.swift` + `Sources/RangpixCore/`: Pure-Swift models, `TemplateCatalog`, `StudioApiClient`, and `KeychainStore`. Compiles and runs `swift test` natively on macOS without Xcode.
- `Sources/RangpixApp/`: SwiftUI iOS app (`RangpixApp.swift`, `State/AppStore.swift`, `Theme/Theme.swift`, `Services/{AppleAuthManager,GoogleAuthManager,StoreKitManager}.swift`, `Views/*`).
- `Config/Rangpix.storekit`: Local StoreKit 2 configuration (`com.appjs.restyle.monthly` ₹9 2-day intro → ₹499/mo + 4 consumable coin packs) for testing in Xcode Simulator **without** an Apple Developer account.
- `project.yml`: XcodeGen specification (`xcodegen generate` creates `Rangpix.xcodeproj` with `Rangpix.storekit` attached to the Run scheme).

## Testing Without an Apple Developer Account

1. Install free **Xcode** from the Mac App Store and `brew install xcodegen`.
2. Copy `Config/Config.xcconfig.example` → `Config/Local.xcconfig` (gitignored) and set `APPJS_BASE_URL` + `APPJS_APP_KEY` (for `restyle-ai-ios` or local Studio on `:8010`).
3. Run `cd restyle-ios && xcodegen generate && open Rangpix.xcodeproj`.
4. Select any iPhone Simulator and press **Run (⌘R)**.
   - **Phone OTP** works immediately in Simulator (use `OTP_TEST_NUMBERS` or local `SMS_PROVIDER=log`).
   - **StoreKit 2** purchases (trial, monthly renewal, coin packs) work locally in Simulator via `Config/Rangpix.storekit` — set `APPLE_IAP_ALLOW_UNVERIFIED_DEV=true` on local Studio to test end-to-end coin grants.
   - **Physical iPhone sideload** works with a free Apple ID (remove `com.apple.developer.applesignin` entitlement until you have the paid $99 Apple Developer account).
5. Once you have your Apple Developer account: set `DEVELOPMENT_TEAM`, enable **Sign in with Apple** & **In-App Purchase** on App ID `com.appjs.restyle`, create the products in App Store Connect matching `Config/Rangpix.storekit`, and point App Store Server Notifications v2 to `https://studio.appjs.tech/api/v1/webhooks/apple`.

## Rules

- Always display **coins** (`creditsLabel`), never "credits".
- Keep `RangpixCore` free of UIKit/SwiftUI imports so `swift test` always passes from the CLI.
- Never commit `Config/Local.xcconfig` or signing certificates.
