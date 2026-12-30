#!/usr/bin/env python3
"""Read-only audit helper for AppJs Studio templates.

Fetches all templates and recent usage for an app, flags prompt-hygiene and catalog issues,
downloads the most recent active cover images (stripping Authorization on S3/Spaces redirects),
and stitches labeled 4x3 contact sheets for visual realism inspection.

Usage:
  STUDIO_TOKEN=... python3 audit_templates.py --app restyle-ai --days 7 --recent 16
"""

from __future__ import annotations

import argparse
import json
import os
import sys
import urllib.request
from datetime import date

try:
    from PIL import Image, ImageDraw
except ImportError:
    Image = None
    ImageDraw = None


class NoAuthRedirect(urllib.request.HTTPRedirectHandler):
    """Strip Bearer Authorization when Studio redirects cover/upload URLs to S3/Spaces."""

    def redirect_request(self, req, fp, code, msg, headers, newurl):
        redirected = super().redirect_request(req, fp, code, msg, headers, newurl)
        if redirected is not None:
            redirected.remove_header("Authorization")
        return redirected


def api_get_json(opener, base_url: str, path: str, token: str):
    req = urllib.request.Request(
        f"{base_url.rstrip('/')}{path}",
        headers={"Authorization": f"Bearer {token}"},
    )
    with opener.open(req, timeout=25) as r:
        return json.loads(r.read().decode())


def audit_prompt_flags(full_tpl: dict) -> list[str]:
    v = full_tpl.get("current") or full_tpl
    prompt = (v.get("prompt") or "").lower()
    neg = (v.get("negative_prompt") or "").strip()
    flags: list[str] = []
    if not neg:
        flags.append("missing_negative_prompt")
    if "do not beautify" not in prompt and "natural skin texture" not in prompt and "visible pores" not in prompt:
        flags.append("weak_skin_realism_lock")
    if "close to the camera" in prompt and "waist up" in prompt and "28mm" not in prompt and "35mm" not in prompt:
        flags.append("close_up_composite_risk")
    if not (v.get("category") or "").strip():
        flags.append("uncategorized")
    return flags


def make_contact_sheet(items: list[tuple[int, str, str, str, object]], out_path: str) -> None:
    if Image is None or ImageDraw is None or not items:
        return
    cols, rows = 4, 3
    w, h, lbl = 360, 450, 48
    canvas = Image.new("RGB", (cols * w, rows * (h + lbl)), (20, 20, 24))
    draw = ImageDraw.Draw(canvas)
    for idx, (num, slug, title, dt, im) in enumerate(items):
        r, c = divmod(idx, cols)
        iw, ih = im.size
        target = w / h
        cur = iw / ih
        if cur > target:
            nw = int(ih * target)
            left = (iw - nw) // 2
            cropped = im.crop((left, 0, left + nw, ih))
        else:
            nh = int(iw / target)
            top = (ih - nh) // 2
            cropped = im.crop((0, top, iw, top + nh))
        resized = cropped.resize((w, h), Image.LANCZOS)
        x, y = c * w, r * (h + lbl)
        canvas.paste(resized, (x, y))
        draw.rectangle([x, y + h, x + w, y + h + lbl], fill=(24, 24, 30))
        draw.text((x + 10, y + h + 6), f"#{num:02d} {title[:32]}", fill=(245, 245, 250))
        draw.text((x + 10, y + h + 24), f"{slug} ({dt})", fill=(160, 165, 180))
    canvas.save(out_path, quality=88)


def main() -> int:
    parser = argparse.ArgumentParser(description="Audit AppJs Studio templates and build cover contact sheets.")
    parser.add_argument("--app", default="restyle-ai", help="Studio app slug (e.g. restyle-ai, mirra-ai)")
    parser.add_argument("--days", type=int, default=7, help="Usage lookback window in days")
    parser.add_argument("--recent", type=int, default=16, help="Number of newest active templates to inspect")
    parser.add_argument("--out", default="/tmp/studio_template_audit", help="Output directory for JSON and contact sheets")
    parser.add_argument("--base-url", default="https://studio.appjs.tech/api", help="Studio API base URL")
    parser.add_argument("--token", default=os.environ.get("STUDIO_TOKEN", ""), help="Studio admin bearer token")
    args = parser.parse_args()

    if not args.token:
        print("Error: set STUDIO_TOKEN env var or pass --token", file=sys.stderr)
        return 2

    opener = urllib.request.build_opener(NoAuthRedirect)
    apps = {a["slug"]: a["id"] for a in api_get_json(opener, args.base_url, "/v1/admin/apps", args.token)}
    if args.app not in apps:
        print(f"Error: app slug '{args.app}' not found. Available: {', '.join(sorted(apps))}", file=sys.stderr)
        return 1

    app_id = apps[args.app]
    tpls = api_get_json(opener, args.base_url, f"/v1/apps/{app_id}/manage/templates", args.token)
    pub = api_get_json(opener, args.base_url, f"/v1/apps/{app_id}/templates", args.token)
    usage_raw = api_get_json(
        opener, args.base_url, f"/v1/apps/{app_id}/manage/templates/usage?days={args.days}", args.token
    )
    usage_list = usage_raw if isinstance(usage_raw, list) else usage_raw.get("items", [])
    runs_by_id = {
        (row.get("template_id") or row.get("id") or row.get("slug")): (
            row.get("runs") or row.get("count") or row.get("total") or 0
        )
        for row in usage_list
    }

    active = [t for t in tpls if t.get("status") == "active"]
    drafts = [t for t in tpls if t.get("status") != "active"]
    print(f"App: {args.app} ({app_id}) | Date: {date.today().isoformat()}")
    print(f"Templates: {len(active)} active, {len(drafts)} draft/other")

    by_cat: dict[str, list[str]] = {}
    for t in pub:
        by_cat.setdefault((t.get("category") or "").strip() or "Uncategorized", []).append(t["slug"])
    print("\n--- Categories ---")
    for cat, slugs in sorted(by_cat.items(), key=lambda x: -len(x[1])):
        print(f"  {cat:18s} ({len(slugs):2d})")
    if "Uncategorized" in by_cat:
        print(f"  [!] Uncategorized slugs: {', '.join(by_cat['Uncategorized'])}")

    print("\n--- Top Feed Positions (pos 0..7) ---")
    for t in sorted(active, key=lambda x: x.get("position", 999))[:8]:
        r = runs_by_id.get(t["id"], runs_by_id.get(t["slug"], 0))
        print(f"  pos={t.get('position'):2d} | {t['slug']:28s} | {t['title']:28s} | runs{args.days}d={r}")

    print(f"\n--- Top Used (last {args.days}d) ---")
    top_used = sorted(
        active,
        key=lambda x: runs_by_id.get(x["id"], runs_by_id.get(x["slug"], 0)),
        reverse=True,
    )[:10]
    for t in top_used:
        r = runs_by_id.get(t["id"], runs_by_id.get(t["slug"], 0))
        if r:
            print(f"  runs={r:3d} | pos={t.get('position'):2d} | {t['slug']:28s} | {t['title']}")

    # Inspect newest active templates + top 4 feed positions
    by_created = sorted(active, key=lambda x: x.get("created_at") or "", reverse=True)
    inspect_list = by_created[: args.recent]
    os.makedirs(args.out, exist_ok=True)
    details = []
    loaded_covers = []

    print(f"\n--- Inspecting {len(inspect_list)} Most Recent Active Templates ---")
    for idx, t in enumerate(inspect_list, 1):
        full = api_get_json(opener, args.base_url, f"/v1/apps/{app_id}/manage/templates/{t['id']}", args.token)
        details.append(full)
        flags = audit_prompt_flags(full)
        v = full.get("current") or full
        r = runs_by_id.get(t["id"], runs_by_id.get(t["slug"], 0))
        flag_str = f" FLAGS={','.join(flags)}" if flags else " OK"
        print(
            f"  #{idx:02d} pos={t.get('position'):2d} | {t['created_at'][:10]} | "
            f"{(v.get('category') or 'Uncat'):12s} | {t['slug']:28s} | runs={r:2d} |{flag_str}"
        )
        cov = full.get("cover_url")
        if cov and Image is not None:
            url = cov if cov.startswith("http") else f"{args.base_url.rstrip('/')}{cov}"
            try:
                req = urllib.request.Request(url, headers={"Authorization": f"Bearer {args.token}"})
                with opener.open(req, timeout=20) as resp:
                    raw = resp.read()
                img_path = os.path.join(args.out, f"{idx:02d}_{t['slug']}.img")
                with open(img_path, "wb") as f:
                    f.write(raw)
                im = Image.open(img_path).convert("RGB")
                loaded_covers.append((idx, t["slug"], t["title"], t["created_at"][:10], im))
            except Exception as exc:
                print(f"      [cover download failed: {exc}]")

    details_path = os.path.join(args.out, "recent_full.json")
    with open(details_path, "w") as f:
        json.dump(details, f, indent=2)

    if Image is None:
        print("\nNote: Pillow not installed; skipped contact sheet generation.")
    else:
        sheets = []
        for start in range(0, len(loaded_covers), 12):
            sheet_idx = start // 12 + 1
            sheet_path = os.path.join(args.out, f"sheet_{sheet_idx}.jpg")
            make_contact_sheet(loaded_covers[start : start + 12], sheet_path)
            sheets.append(sheet_path)
        print(f"\nSaved {details_path} and {len(sheets)} contact sheet(s):")
        for sp in sheets:
            print(f"  {sp}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
