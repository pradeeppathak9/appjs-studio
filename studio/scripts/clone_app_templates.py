#!/usr/bin/env python3
"""Clone active templates (prompts, variables, options, categories, tags, GIFs, covers & before images)
from one Studio app workspace (default: `restyle-ai`) to another (default: `restyle-ai-ios`).

Idempotent: skips templates whose slug already exists in the target app. Dry-run by default; pass `--apply`
to actually create the target app (if missing) and copy templates.

Usage:
    STUDIO_URL=https://studio.appjs.tech/api STUDIO_TOKEN=crt_... \
      uv run python scripts/clone_app_templates.py --source restyle-ai --target restyle-ai-ios --apply
"""

from __future__ import annotations

import argparse
import os
import sys

import httpx


def main() -> int:
    parser = argparse.ArgumentParser(description="Clone active Studio templates between apps.")
    parser.add_argument("--url", default=os.environ.get("STUDIO_URL", "http://127.0.0.1:8010"))
    parser.add_argument("--token", default=os.environ.get("STUDIO_TOKEN", ""))
    parser.add_argument("--source", default="restyle-ai")
    parser.add_argument("--target", default="restyle-ai-ios")
    parser.add_argument("--target-name", default="Rangpix iOS")
    parser.add_argument("--bundle-id", default="com.appjs.restyle")
    parser.add_argument("--apply", action="store_true", help="Actually create target app and copy templates")
    args = parser.parse_args()

    if not args.token:
        print("Error: set STUDIO_TOKEN or pass --token", file=sys.stderr)
        return 1

    base = args.url.rstrip("/")
    headers = {"Authorization": f"Bearer {args.token}"}
    with httpx.Client(base_url=base, headers=headers, timeout=60) as client:
        apps = client.get("/v1/admin/apps").raise_for_status().json()
        by_slug = {a["slug"]: a for a in apps}
        src = by_slug.get(args.source)
        if not src:
            print(f"Error: source app {args.source!r} not found", file=sys.stderr)
            return 1

        dst = by_slug.get(args.target)
        if dst is None:
            print(f"Target app {args.target!r} does not exist yet.")
            if args.apply:
                dst = (
                    client.post(
                        "/v1/admin/apps",
                        json={
                            "slug": args.target,
                            "name": args.target_name,
                            "platform": "ios",
                            "auth_apple_enabled": True,
                            "auth_google_enabled": True,
                            "auth_phone_enabled": True,
                            "apple_bundle_id": args.bundle_id,
                            "apple_iap_enabled": True,
                            "require_login": True,
                            "apple_iap_topup_packs": [
                                {
                                    "product_id": f"{args.bundle_id}.coins_100",
                                    "credits": 100,
                                    "price_minor": 9900,
                                    "currency": "INR",
                                },
                                {
                                    "product_id": f"{args.bundle_id}.coins_200",
                                    "credits": 200,
                                    "price_minor": 19900,
                                    "currency": "INR",
                                },
                                {
                                    "product_id": f"{args.bundle_id}.coins_500",
                                    "credits": 500,
                                    "price_minor": 49900,
                                    "currency": "INR",
                                },
                                {
                                    "product_id": f"{args.bundle_id}.coins_1000",
                                    "credits": 1000,
                                    "price_minor": 99900,
                                    "currency": "INR",
                                },
                            ],
                        },
                    )
                    .raise_for_status()
                    .json()
                )
                print(f"Created target app {dst['slug']} ({dst['id']})")
            else:
                print("[dry-run] Would create target app:", args.target)

        src_templates = (
            client.get("/manage/templates", params={"app_id": src["id"], "status": "active"})
            .raise_for_status()
            .json()
        )
        dst_slugs: set[str] = set()
        if dst is not None:
            dst_templates = (
                client.get("/manage/templates", params={"app_id": dst["id"]}).raise_for_status().json()
            )
            dst_slugs = {t["slug"] for t in dst_templates}

        to_copy = [t for t in src_templates if t["slug"] not in dst_slugs]
        print(
            f"Source active: {len(src_templates)} | Already in target: {len(dst_slugs)} "
            f"| To copy: {len(to_copy)}"
        )

        for t in to_copy:
            full = client.get(f"/manage/templates/{t['id']}").raise_for_status().json()
            cur = full["current"]
            if not args.apply:
                print(f"  [dry-run] would copy {t['slug']} ({cur.get('category') or 'Uncategorized'})")
                continue
            payload = {
                "app_id": dst["id"],
                "slug": full["slug"],
                "title": full["title"],
                "description": full.get("description", ""),
                "media_type": full["media_type"],
                "category": full.get("category", ""),
                "tags": full.get("tags", []),
                "credit_cost": full.get("credit_cost", 10),
                "provider": cur["provider"],
                "model": cur["model"],
                "allowed_models": cur.get("allowed_models", []),
                "prompt": cur["prompt"],
                "negative_prompt": cur.get("negative_prompt", ""),
                "inputs": cur.get("inputs", []),
                "variables": cur.get("variables", []),
                "params": cur.get("params", {}),
                "gif_effect": cur.get("gif_effect"),
                "moving_cover": cur.get("moving_cover", False),
                "status": "active",
            }
            if cur.get("cover_upload"):
                payload["cover_upload"] = cur["cover_upload"]
            if cur.get("before_upload"):
                payload["before_upload"] = cur["before_upload"]
            created = client.post("/manage/templates", json=payload).raise_for_status().json()
            print(f"  copied {created['slug']} -> {created['id']}")

    return 0


if __name__ == "__main__":
    raise SystemExit(main())
