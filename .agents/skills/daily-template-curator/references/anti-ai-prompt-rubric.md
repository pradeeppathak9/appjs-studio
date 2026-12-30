# Anti-AI-Slop Photorealism Rubric & Template Publishing Reference

Distilled from live Rangpix (`restyle-ai`) cover audits. Use this rubric whenever reviewing contact sheets or authoring new prompts.

---

## 1. The 6 Visual "AI Tell" Red Flags

Reject or rewrite any template whose cover exhibits these tells:

1. **Porcelain / Airbrushed Skin:** Zero visible pores, overly uniform matte glow, softened facial structure, or "beauty filter" look (seen in `double-exposure-2027`, `haridwar-ganga-morning`, `day-1-of-365`).
2. **Studio-Lit Foreground over Scenic Backdrop (Greenscreen Look):** Bright, even front lighting on the subject that contradicts dark night, moonlight, dusk, or warm lantern lighting behind them (seen in `rann-of-kutch-moonlight`, `vietnam-lantern-night`).
3. **Oversized Pasted Props or Cheesy Floating Sky Text / Sparkles:** Giant full moon parked right behind the head, floating fairy-dust `"2027"` text, levitating Polaroids, or generic translucent `"Welcome 2027"` sky overlays (seen in `rann-of-kutch-moonlight`, `polaroid-memories-2027`, `sunset-yacht-2027`, `double-exposure-2027`).
4. **Close-Up Mugshot Framing (`waist up, close to camera, facing it`):** Forces the model to paste a large stiff portrait onto a stock-photo backdrop instead of integrating the person naturally into the scene.
5. **Reflection-Free Glass / Visors:** Telling the model `"NO reflection"` on helmets/windows makes faces look cut-and-pasted (`mars-explorer-base`, `moon-surface-walk`). Always ask for *subtle faint edge reflections* while keeping the face sharp and clear.
6. **Duplicate Multi-Panel Frames:** In 3-panel strips/triptychs (`snowfall-strip`), failing to specify 3 *distinct* camera angles/poses causes two panels to look nearly identical.

---

## 2. Two Proven Photorealistic Prompt Formulas

### Formula A — Environmental 35mm Candid (Travel, Lifestyle, Festive)
*Proven on `kashmir-gulmarg-snow`, `london-rainy-street`, `maldives-overwater-villa`, `cappadocia-balloons-sunrise`, `varanasi-ganga-aarti`, `iceland-northern-lights`.*

```text
CRITICAL IDENTITY LOCK: Preserve the exact face, facial bone structure, eyes, nose, lips, skin tone, natural skin texture, hair, glasses/facial hair, and natural expression of the person in the input photo. Retain real skin texture, visible pores, and natural minor imperfections; do NOT beautify, smooth skin, airbrush, alter age, lighten skin, or change facial proportions. Zero pasted-on look. No text, no logos, no watermark.
FRAMING: Wide environmental candid photograph taken by a friend from 2.5 to 3 meters away on a 28mm or 35mm lens, showing the person from the mid-thighs up standing slightly off-center (occupying ~45-50% of frame height) with generous real-world environment around and above them.
SCENE & LIGHTING: <Describe exact location, natural slightly wrinkled clothing, candid relaxed posture, and how ambient light from the environment falls realistically on the face and clothes — overcast daylight / warm lantern spill / golden hour rim light. Subtle natural film grain, authentic candid 35mm photography.>
```

### Formula B — Direct-Flash / Disposable Film Candid (Nightlife, Party, Street, Retro)
*Ideal for NYE parties, urban night scenes, and Gen-Z / 18–34 Instagram feeds.*

```text
CRITICAL IDENTITY LOCK: Preserve the exact face, facial bone structure, eyes, nose, lips, skin tone, natural skin texture, hair, glasses/facial hair, and expression of the person in the input photo. Retain real skin texture, visible pores, and minor imperfections; do NOT smooth skin or apply any beauty filter. No text, no logos, no watermark.
FRAMING & CAMERA: Candid night snapshot shot on a 90s compact 35mm point-and-shoot film camera with direct on-camera flash, taken from 2 meters away, mid-thighs up, slightly off-center and unposed.
SCENE & LIGHTING: <Describe authentic environment, casual movement, slight background motion blur, hard natural flash shadow behind the subject, warm ambient background lights, subtle 35mm film grain, raw unpolished social-media photo feel.>
```

### Standard `negative_prompt` (Always Include!)
```text
different face, altered facial features, airbrushed skin, beauty filter, plastic skin, studio lighting mismatch, greenscreen composite, pasted-on look, floating text, sparkles, distorted hands, extra limbs, watermark, logo
```

---

## 3. Studio API Publishing Checklist

- **Base URL:** `https://studio.appjs.tech/api`
- **Key Endpoints:**
  - `GET /v1/admin/apps` — resolve `app_id` by `slug` (`restyle-ai` or `mirra-ai`)
  - `GET /v1/apps/{app_id}/manage/templates` — list all templates (active + draft)
  - `GET /v1/apps/{app_id}/manage/templates/usage?days=7` — 7-day generation counts
  - `POST /v1/apps/{app_id}/manage/templates` — create new template (response wraps object in `{"template": {...}}`)
  - `PUT /v1/apps/{app_id}/manage/templates/{template_id}` — create a new version (templates are versioned; never mutate in place)
  - `PUT /v1/apps/{app_id}/manage/templates/order` — reorder feed positions (`{"template_ids": [...]}`)
- **Mandatory Fields Before Activating:**
  - `category` set (never leave `"Uncategorized"`)
  - `tags` include `"new"` (and `"trending"` only for proven winners)
  - `negative_prompt` populated
  - `credit_cost`: `10` for standard Rangpix templates (check current app convention)
  - `params`: `{"aspect_ratio": "4:5", "n": 1}` (4:5 maximizes feed real estate on Instagram & mobile)
  - Cover generated from a real reference portrait and visually verified via `read_file` with 0 AI tells

---

## 4. India + Global Seasonal Calendar (10–14 Day Lead Time)

| Window | Event / Theme | Action |
|---|---|---|
| Dec 20 – Jan 2 | New Year's Eve & Jan 1 | Launch NYE flash party, first sunrise, year-transition split; sunset by Jan 4 |
| Jan 3 – Jan 15 | Lohri (Jan 13), Makar Sankranti / Pongal (Jan 14–15) | Bonfire candid, rooftop kite festival in crisp winter sun, traditional Pongal courtyard |
| Jan 15 – Jan 27 | Republic Day (Jan 26) | Authentic golden-hour patriotic editorial (avoid cheesy tricolor smoke composites) |
| Feb 1 – Feb 15 | Valentine's Day & Couples | Candid couple flash polaroid, sunset café date, pre-wedding film |
| Late Feb – Mar | Mahashivratri & Holi | Real color-powder sunlight candid (no CGI dust clouds) |
| Apr – Jun | Summer Travel & European / Hill-Station Escapes | Airport gate candid, road trip film, Amalfi/Swiss/Spiti/Ladakh |
| Jul – Aug | Monsoon & Independence Day / Rakhi | Rainy café window, Mumbai Marine Drive rain, ethnic family portraits |
| Sep – Nov | Ganesh Chaturthi, Navratri, Durga Puja, Diwali | Festive ethnic candid portraits with natural warm diya/pandal lighting |
| Nov – Feb | Indian Wedding Season & Winter | Sangeet/Mehendi/Reception candid, Kashmir/Manali/Delhi winter |
| Dec 15 – Dec 26 | Christmas | Archive by Dec 27–28 so the feed stays fresh |
