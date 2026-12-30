---
name: daily-template-curator
description: >-
  Daily workflow for reviewing, auditing, fixing, and adding trending AI photo templates
  for AppJs Studio apps (Rangpix `restyle-ai`, Drapix `mirra-ai`). Use this skill whenever
  the user asks to review existing templates, check if templates look artificial or AI-generated,
  clean up stale seasonal templates, research viral daily template ideas, or create and publish
  new Studio templates.
---

# Daily Template Curator (AppJs Studio)

Use this runbook to keep Rangpix (`restyle-ai`) and Drapix (`mirra-ai`) catalogs photorealistic, fresh, and aligned with current Instagram/Reels trends and the India + global seasonal calendar.

## Prerequisites

- Export a Studio admin bearer token in the environment (`export STUDIO_TOKEN=...`) or pass `--token` at runtime. **Never** commit tokens or secrets into scripts, skills, or git.
- Never run paid AI generations locally unless explicitly creating/testing live template covers in Studio.

## Daily 5-Step Workflow

### Step 1 — Pull Catalog, Usage & Cover Contact Sheets

Run [audit_templates.py](./scripts/audit_templates.py) to fetch the live catalog, 7-day usage counts, prompt-hygiene flags, and 4×3 labeled cover contact sheets:

```bash
python3 .agents/skills/daily-template-curator/scripts/audit_templates.py \
  --app restyle-ai \
  --days 7 \
  --recent 16 \
  --out /tmp/studio_template_audit
```

Review the script output for:
- **Top-of-feed health (`pos=0..5`)**: these cards control first-impression trust and trial conversion.
- **Stale seasonal templates**: holidays >48h past (e.g., Christmas after Dec 27) still marked `active`.
- **Uncategorized templates** or mis-categorized seasonal templates.
- **Prompt hygiene flags**: missing `negative_prompt`, missing identity lock, or close-up foreground framing that causes greenscreen composites.

### Step 2 — Visual Realism Audit

Open the generated contact sheets (`sheet_1.jpg`, `sheet_2.jpg`, ...) with `read_file` (`MediaResolution: "high"`) and grade every recent and top-positioned (`pos=0..5`) cover against [anti-ai-prompt-rubric.md](./references/anti-ai-prompt-rubric.md):

- Flag **porcelain/airbrushed skin**, **studio-lit faces over dark scenic backgrounds**, **cheesy floating sky text / sparkles**, **pasted-in moons/props**, **reflection-free spacesuit visors**, and **duplicate triptych panels**.
- Separate templates into:
  1. **Keep / Promote** (looks like a real camera photo)
  2. **Fix Prompt & Re-shoot Cover** (good concept, artificial execution)
  3. **Demote / Archive** (off-season or weak concept with 0 runs)

### Step 3 — Trend & Calendar Research

1. Run 1–2 targeted web searches for current viral Instagram Reels / AI photo portrait aesthetics in India & globally.
2. Check the seasonal calendar in [anti-ai-prompt-rubric.md](./references/anti-ai-prompt-rubric.md):
   - **Start prepping** major festivals/events **10–14 days in advance**.
   - **Sunset/archive** expired seasonal packs **within 48 hours**.
3. Cross-check every candidate against existing slugs so you never create near-duplicates.

### Step 4 — Propose Daily Action Plan

Unless the user asked you to publish immediately, present a concise daily report and wait for approval:
1. **Realism fixes & cleanup**: specific slugs to rewrite, re-shoot, reorder (`pos=0..5`), categorize, or archive.
2. **3–5 new template proposals**: title, slug, category, visual hook (Environmental 35mm vs. Direct-Flash), and why it converts today.

### Step 5 — Create / Patch, Visually Verify & Publish

When approved:
1. Draft each prompt using the **Environmental 35mm Candid** or **Direct-Flash / Disposable Film** formula in [anti-ai-prompt-rubric.md](./references/anti-ai-prompt-rubric.md) — always include `negative_prompt`, `category`, `tags`, `credit_cost`, and `params`.
2. Create or update the template in **draft** first (or generate a test run on a standard reference photo before activating). **Never activate a template blind.**
3. Download and visually inspect the generated cover via `read_file` against the 6 AI-tell red flags. If it looks synthetic, iterate on the prompt before activating.
4. Set `status: "active"` and update catalog order (`PUT /v1/apps/{app_id}/manage/templates/order`) so the highest-realism trending covers occupy `pos=0..5`.

> **Tip:** Recommend `/schedule` to the user if they want this audit to run automatically every morning.
