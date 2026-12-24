"""Add an app's templates from a JSON file, as drafts. Slugs the app already has are left alone.

    STUDIO_TOKEN=... uv run python scripts/seed_templates.py --app <app-id> --file ../wander/templates.json
        [--url http://localhost:8010] [--provider gemini] [--model gemini-nano-banana-2.1]

The file is a list of {slug, title, description, prompt, credit_cost}. Every template takes one photo
(input `photo`), which is what the apps send. It makes no provider calls. To publish a template, set its
status to active in the console.
"""

import argparse
import json
import os
import sys
from pathlib import Path

import httpx


def main() -> None:
    p = argparse.ArgumentParser()
    p.add_argument("--app", required=True, help="app id (uuid)")
    p.add_argument("--file", required=True, help="JSON list of templates")
    p.add_argument("--url", default=os.environ.get("STUDIO_URL", "http://localhost:8010"))
    p.add_argument("--provider", default="gemini")
    p.add_argument("--model", default="gemini-nano-banana-2.1")
    args = p.parse_args()
    token = os.environ.get("STUDIO_TOKEN") or sys.exit("set STUDIO_TOKEN")

    c = httpx.Client(base_url=args.url, headers={"Authorization": f"Bearer {token}"}, timeout=60)
    base = f"/v1/apps/{args.app}/manage/templates"
    have = {t["slug"] for t in c.get(base).raise_for_status().json()}
    failed = False
    for t in json.loads(Path(args.file).read_text()):
        if t["slug"] in have:
            print(f"{t['slug']}: already there, skipped")
            continue
        body = {
            **t,
            "provider": args.provider,
            "model": args.model,
            "inputs": [{"name": "photo", "label": "Your photo", "required": True}],
            "note": f"from {Path(args.file).name}",
        }
        r = c.post(base, json=body)
        if r.status_code >= 400:
            failed = True
            print(f"{t['slug']}: failed {r.status_code}: {r.text}")
            continue
        saved = r.json()
        print(f"{t['slug']}: added as {saved['template']['status']}", *saved["warnings"], sep="; ")
    if failed:
        sys.exit(1)


if __name__ == "__main__":
    main()
