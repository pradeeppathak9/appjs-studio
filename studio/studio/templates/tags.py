"""How an app should show a template: hints an editor picks, sent to apps as `tags`.

An app acts on the tags it was built to know and ignores the rest, so a tag must never be something a
template can't do without: what a template needs in order to run is worked out from its inputs and output in
features.py, and apps without that feature never see it.

To add a tag: name it here, describe it in docs/APPS_API.md, and handle it in the apps."""

import re

BEFORE_AFTER_SPLIT = "before-after-split"  # the before photo and cover line up: one picture, a line to drag
NEW = "new"  # a "New" badge on the template's tile
TRENDING = "trending"  # in the big cards at the top of the app's Home, in the dashboard's order

KNOWN_TAGS = frozenset({BEFORE_AFTER_SPLIT, NEW, TRENDING})
TAG_RE = re.compile(r"^[a-z0-9](?:[a-z0-9-]{0,38}[a-z0-9])?$")


def clean_tags(tags: list[str]) -> list[str]:
    out = list(dict.fromkeys(t.strip().lower() for t in tags))
    if any(not TAG_RE.match(t) for t in out):
        raise ValueError("tags use lower-case letters, digits and dashes (max 40); no dash at the ends")
    return out


def tag_warnings(tags: list[str], *, has_pair: bool) -> list[str]:
    warnings = [f"no app handles the tag '{t}' yet: it changes nothing" for t in tags if t not in KNOWN_TAGS]
    if BEFORE_AFTER_SPLIT in tags and not has_pair:
        warnings.append(f"the tag '{BEFORE_AFTER_SPLIT}' needs both a cover image and a before photo")
    return warnings
