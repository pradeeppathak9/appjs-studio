"""What a template asks of the app that shows it, so an app version that can't run it never offers it.

Installed apps can't be changed, so an app says what it can do in the `X-App-Features` header
(comma-separated). Without the header it is taken to do what the first releases do: send one photo in the
slot `photo` and show an image. A template that needs more is left out of that app's list, and running it
is refused before anything is charged.

To add a kind of template: add its feature here, make `required_features` return it, describe it in
docs/APPS_API.md, and send it from the apps that support it."""

from studio.errors import ServiceError

INPUTS = "inputs"  # draws one picker per entry of `inputs`, whatever their number and names
VIDEO_OUTPUT = "video_output"  # plays a video result

BASIC_SLOT = "photo"


class AppUpdateRequired(ServiceError):
    status, code = 409, "app_update_required"


def required_features(media_type: str, inputs: list[dict]) -> list[str]:
    needs = []
    names = {s["name"] for s in inputs}
    must_send = {s["name"] for s in inputs if s.get("required", True)}
    if BASIC_SLOT not in names or must_send - {BASIC_SLOT}:
        needs.append(INPUTS)
    if media_type != "image":
        needs.append(VIDEO_OUTPUT)
    return needs


def parse_features(header: str | None) -> frozenset[str]:
    """Unknown names are kept and ignored: a newer app may know features this server doesn't."""
    return frozenset(f for f in (p.strip().lower() for p in (header or "").split(",")) if f)


def check_features(needs: list[str], features: frozenset[str]) -> None:
    missing = [n for n in needs if n not in features]
    if missing:
        raise AppUpdateRequired("update the app to use this style", details=[{"requires": missing}])
