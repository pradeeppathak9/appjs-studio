# website

Company website for APPJS Technologies Private Limited (Delhi, CIN U62011DL2023PTC423950), the
entity behind Rangpix, Drapix and MarktMakrs.

- `index.html` holds the whole home page: page-only CSS inline, schema.org
  Organization JSON-LD in `<head>`, sections `#apps`, `#drapix`, `#marktmakrs`, `#about`, `#company`, `#contact`. No build, no JS framework.
  `assets/` has the app icons and showcase images: MarktMakrs's from `~/Work/marktmakrs/frontend/public`;
  Rangpix's icon is the Android launcher icon (`../restyle`) and `restyle-screen.webp` is the Play listing's first
  screenshot at 600 px wide; Drapix's icon (`drapix-icon.png`) is the rounded glass mirror portal (`../mirra-android`) with `mirra-before.webp`/`mirra-after.webp`. When an asset changes under the same name, bump its `?v=` in `index.html`.
- `assets/site.css` is shared by all four pages: tokens on `:root` (white, near-black, one red `#dc3318`), Archivo (self-hosted,
  so the site calls no third party), header, footer and the `.legal` layout. After changing it, bump its `?v=` in all four pages.
- Company icon: `assets/icon.svg` (an A with a small app tile). `icon-512.png`, `apple-touch-icon.png`, `/favicon.ico` and the link
  preview `og.png` are renders of it: redo them when it changes. `style-*.webp` are Rangpix's sample portraits.
- The company's offering is "apps" (not "software" or "products") in copy, nav, footer and Company information.
- `privacy.html`, `terms.html` and `delete-account.html` (served at `/privacy`, `/terms` and `/delete-account` by Caddy's `try_files {path}.html`) are the
  company's privacy policy and terms of service. They cover Rangpix and Drapix (whose login pages link to them) and are
  the URLs in the Google OAuth branding and Play Store listings. Keep their facts in step with what `../studio` actually
  stores and does (no automatic photo deletion yet, coins refunded on failed jobs, Delete account in the app).
- Preview: open `index.html` directly, or `python3 -m http.server` from this folder.
- Apps (Rangpix, MarktMakrs) are named only where apps are listed: the `#apps` and `#marktmakrs` sections, the hero screenshots, the
  "Apps" row in Company information, the footer's Apps list and the JSON-LD `owns`. The rest of
  the site, and `privacy.html` / `terms.html`, don't mention MarktMakrs or link to its policies.
- Rangpix is Android only: link it to its Play Store listing
  (`https://play.google.com/store/apps/details?id=com.appjs.restyle`), not `restyle.appjs.tech` (redirects there).
- The company contact email (JSON-LD, Company information, Contact) is `contact@appjs.tech`.
- `<head>` carries the `facebook-domain-verification` meta tag for Meta Business: don't remove it.
- The canonical link is `https://appjs.tech/` (served by Caddy in `../infra`).
- Company details (name, CIN, address, founding year) appear in both the JSON-LD and the page body:
  change both together.
- `delete-account.html` is the account-deletion URL in Rangpix's Google Play listing (Play requires one
  outside the app). Keep it in step with what Studio's `DELETE /v1/app/me` actually removes.
