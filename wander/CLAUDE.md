# wander (Android)

Wander AI: one photo in, a travel picture out. The second app on AppJs Studio (slug `wander-ai`, package `com.appjs.wander`).
Kotlin + Jetpack Compose + Material 3; the contract is `../studio/docs/APPS_API.md`.

It started as a copy of `../restyle` at 0.1.6 and shares no code with it, so a fix to sign-in, payments or the API client
usually belongs in both. `../restyle/CLAUDE.md` describes the layout, `local.properties` keys, build commands, Play Billing and
`-PupiDirect`; all of it holds here, with `com.appjs.wander` for the package.

## What differs from Restyle

- **Look:** Indian roadside milestones. Light ground, highway-sign green, orange cap. `StoneShape` (round top, square foot) holds
  pictures; `FootShape` is for buttons and cards; Barlow Condensed (`Display`) for place names. Tokens are in `ui/theme/Theme.kt`.
- **Templates:** `templates.json` has the first 16, with prompts, in three kinds: India and World put the person in a place;
  My trip works on the user's own travel photo. `data/Models.kt` maps slugs to kind, caption and drawing. Studio's copy is the one
  that runs: once a template is in Studio, edit it there.
- **Drawings:** `res/drawable-nodpi/art_*.webp` show for a template with no cover in Studio, and on the sign-in screen.

## Setting up Studio

Make the app `wander-ai` in the console, then add the templates as drafts and publish each after a test run:

```bash
cd ../studio && STUDIO_TOKEN=... uv run python scripts/seed_templates.py --app <app-id> --file ../wander/templates.json
```

Google sign-in also needs an Android OAuth client for `com.appjs.wander` with the SHA-1 of every signing key.
