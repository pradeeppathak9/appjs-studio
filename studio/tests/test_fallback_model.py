"""A template image its own model refuses gets one try on FALLBACK_IMAGE_MODEL."""

import dataclasses

import pytest

from studio.providers.base import (
    ProviderContentPolicyError,
    ProviderUnavailableError,
    UnsupportedRequestError,
)
from studio.providers.errors import translate
from studio.providers.fake import FakeProvider
from tests.conftest import run_worker_once
from tests.test_billing import credits_of, give, photo, setup_app
from tests.test_queue_and_worker import add_job


class Backup(FakeProvider):
    """Stands in for the fallback provider: makes the image whatever the prompt says, or raises `error`."""

    capabilities = dataclasses.replace(FakeProvider.capabilities, name="backup")

    def __init__(self):
        self.models: list[str] = []
        self.error: Exception | None = None

    async def _behave(self, req):
        self.models.append(req.model)
        if self.error:
            raise self.error


@pytest.fixture
def backup(state, monkeypatch):
    p = Backup()
    monkeypatch.setitem(state.registry.providers, "backup", p)
    monkeypatch.setattr(state.settings, "fallback_image_model", "backup/some/model")
    return p


async def run(app, state, admin, prompt="FAIL_POLICY {{mood}}"):
    c = await setup_app(app, state, cost=2, prompt=prompt)
    await give(admin, c, 2)
    job = (await c.post("/v1/app/templates/ghibli-fake/generations", files=photo())).json()
    await run_worker_once(state)
    return c, (await c.get(f"/v1/app/generations/{job['id']}")).json()


async def test_a_refused_image_is_made_by_the_fallback_and_charged_once(app, state, admin, backup):
    c, job = await run(app, state, admin)
    assert job["status"] == "succeeded" and job["error"] is None and len(job["assets"]) == 1
    assert (job["provider"], job["model"]) == ("backup", "some/model")
    assert backup.models == ["some/model"]
    assert await credits_of(c) == 0
    row = await state.repo.get(job["id"])
    (asset,) = (await state.repo.assets_for([row.id]))[row.id]
    assert asset.metadata_["refused_by"] == "fake/fake-image-1"


@pytest.mark.parametrize(
    "error",
    [
        ProviderContentPolicyError("also refused"),
        ProviderUnavailableError("down"),
        UnsupportedRequestError("not enabled"),
    ],
)
async def test_when_the_fallback_fails_too_the_first_refusal_stands_and_is_refunded(
    app, state, admin, backup, error
):
    backup.error = error
    c, job = await run(app, state, admin)
    assert job["status"] == "failed" and job["error"]["code"] == "content_policy"
    assert job["provider"] == "fake" and backup.models == ["some/model"]
    assert await credits_of(c) == 2


@pytest.mark.parametrize("prompt", ["{{mood}}", "FAIL_POLICY_FINAL {{mood}}", "FAIL_TRANSIENT {{mood}}"])
async def test_only_a_plain_refusal_goes_to_the_fallback(app, state, admin, backup, prompt):
    await run(app, state, admin, prompt)
    assert backup.models == []


@pytest.mark.parametrize("setting", ["", "missing/model"])
async def test_no_fallback_when_off_or_without_a_key(app, state, admin, backup, monkeypatch, setting):
    monkeypatch.setattr(state.settings, "fallback_image_model", setting)
    _, job = await run(app, state, admin)
    assert job["error"]["code"] == "content_policy" and backup.models == []


async def test_free_prompts_have_no_fallback(state, backup):
    job = await add_job(state, "FAIL_POLICY")
    await run_worker_once(state)
    assert (await state.repo.get(job.id)).status == "failed" and backup.models == []


@pytest.mark.parametrize(
    ("message", "final"),
    [
        ("Image generation blocked due to safety violations. code: image_safety", False),
        ("blocked: prohibited_content", True),
        ("blocked by safety policy: child safety", True),
    ],
)
def test_which_refusals_are_final(message, final):
    err = translate(Exception(message), "gemini")
    assert isinstance(err, ProviderContentPolicyError) and err.final is final
