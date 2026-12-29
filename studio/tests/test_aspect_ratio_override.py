import pytest

from studio.errors import ValidationFailed
from studio.templates.service import resolve_requested_aspect_ratio

GEMINI_RATIOS = ("1:1", "3:2", "2:3", "3:4", "4:3", "4:5", "5:4", "9:16", "16:9", "21:9")
FAL_RATIOS = ("1:1", "4:3", "3:4", "16:9", "9:16")


def test_omitted_or_auto_preserves_template_default():
    assert resolve_requested_aspect_ratio(None, {"aspect_ratio": "auto"}, GEMINI_RATIOS) is None
    assert resolve_requested_aspect_ratio("auto", {"aspect_ratio": "auto"}, GEMINI_RATIOS) is None
    assert resolve_requested_aspect_ratio(None, {"aspect_ratio": "4:5"}, GEMINI_RATIOS) == "4:5"
    assert resolve_requested_aspect_ratio("AUTO", {"aspect_ratio": "4:5"}, GEMINI_RATIOS) == "4:5"


def test_explicit_ratio_overrides_template_when_supported():
    assert resolve_requested_aspect_ratio("1:1", {"aspect_ratio": "4:5"}, GEMINI_RATIOS) == "1:1"
    assert resolve_requested_aspect_ratio("4:5", {"aspect_ratio": "auto"}, GEMINI_RATIOS) == "4:5"
    assert resolve_requested_aspect_ratio("9:16", {"aspect_ratio": "4:5"}, GEMINI_RATIOS) == "9:16"


def test_unsupported_provider_ratio_snaps_to_nearest():
    # Fal does not support 4:5 natively; should snap cleanly to 3:4 instead of failing validation.
    assert resolve_requested_aspect_ratio("4:5", {"aspect_ratio": "auto"}, FAL_RATIOS) == "3:4"


@pytest.mark.parametrize("bad", ["", "wide", "4x5", "0:5", "4:0", "-1:1", "1:2:3"])
def test_invalid_ratio_raises_validation_failed(bad):
    with pytest.raises(ValidationFailed):
        resolve_requested_aspect_ratio(bad, {"aspect_ratio": "auto"}, GEMINI_RATIOS)
