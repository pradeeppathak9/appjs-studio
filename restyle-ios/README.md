# Rangpix for iOS (`restyle-ios`)

Native SwiftUI iOS client for **Rangpix** backed by AppJs Studio (`restyle-ai-ios`).

## Quickstart (No Apple Developer Account Needed)

### 1. Run Pure-Swift Core Tests Right Now
```bash
cd restyle-ios
swift test
```

### 2. Run the Full iOS App in Xcode Simulator
```bash
brew install xcodegen
cd restyle-ios
cp Config/Config.xcconfig.example Config/Local.xcconfig   # fill APPJS_APP_KEY
xcodegen generate
open Rangpix.xcodeproj
```
Press **⌘R** on an iPhone 16 Simulator. `Config/Rangpix.storekit` is pre-wired so you can test the ₹9 trial → ₹499/mo subscription and coin packs locally without an Apple Developer account.

### 3. Clone Templates from `restyle-ai` → `restyle-ai-ios`
```bash
cd studio
STUDIO_URL=https://studio.appjs.tech/api STUDIO_TOKEN=crt_... \
  uv run python scripts/clone_app_templates.py --source restyle-ai --target restyle-ai-ios --apply
```
