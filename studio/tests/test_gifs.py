import io
import uuid

import pytest
from PIL import Image, ImageChops, ImageDraw

from studio.media.gifs import EFFECTS, FRAMES, make_gif
from tests.conftest import (
    CREATOR,
    GHIBLI,
    app_client,
    create_template,
    member,
    run_worker_once,
    sign_in_phone,
)
from tests.test_apps import PHOTO, key_client

GIFTED = {**GHIBLI, "slug": "gifted", "gif_effect": "confetti"}


def night(size=(800, 1000)) -> bytes:
    """A dark sky, a few lamps and a light figure in the middle."""
    img = Image.new("RGB", size, (12, 14, 30))
    d = ImageDraw.Draw(img)
    w, h = size
    d.ellipse((w * 0.3, h * 0.3, w * 0.7, h * 0.6), fill=(200, 150, 120))
    for x in range(60, w, 120):
        d.ellipse((x - 5, h * 0.1 - 5, x + 5, h * 0.1 + 5), fill=(255, 240, 200))
    buf = io.BytesIO()
    img.save(buf, "PNG")
    return buf.getvalue()


@pytest.mark.parametrize("effect", EFFECTS)
def test_every_effect_makes_a_looping_gif_that_moves(effect):
    gif = make_gif(night(), effect)
    img = Image.open(io.BytesIO(gif.data))
    assert img.format == "GIF" and img.n_frames == FRAMES and img.info["loop"] == 0
    assert img.size == (gif.width, gif.height) and gif.width * 5 == pytest.approx(gif.height * 4, abs=5)
    assert len(gif.data) < 3_000_000
    first = img.convert("RGB")
    img.seek(FRAMES // 2)
    assert ImageChops.difference(first, img.convert("RGB")).getbbox()


def test_fireworks_stay_off_the_person():
    img = Image.open(io.BytesIO(make_gif(night(), "fireworks").data))
    w, h = img.size
    face = (int(w * 0.4), int(h * 0.35), int(w * 0.6), int(h * 0.55))
    first = img.convert("RGB").crop(face)
    for n in range(1, img.n_frames):
        img.seek(n)
        assert not ImageChops.difference(first, img.convert("RGB").crop(face)).getbbox()


def test_small_and_bright_pictures_work():
    buf = io.BytesIO()
    Image.new("RGB", (64, 64), "white").save(buf, "JPEG")
    for effect in EFFECTS:
        assert make_gif(buf.getvalue(), effect).width == 64


async def test_a_finished_picture_becomes_a_gif_only_when_studio_says_so(app, admin, creator, ws, state):
    t = await create_template(creator, {**GIFTED, "credit_cost": 0})
    await create_template(creator, {**GHIBLI, "credit_cost": 0})
    android = await key_client(app, admin, ws.id)
    listed = (await android.get("/v1/app/templates")).json()["templates"]
    assert {x["slug"]: x["gif"] for x in listed} == {"gifted": True, "ghibli-fake": False}

    async def run(slug):
        r = await android.post(f"/v1/app/templates/{slug}/generations", files=PHOTO)
        assert r.status_code == 202, r.text
        return f"/v1/app/generations/{r.json()['id']}"

    plain = await run("ghibli-fake")
    await run_worker_once(state)
    assert (await android.get(plain + "/gif")).status_code == 404

    job = await run("gifted")
    assert (await android.get(job + "/gif")).status_code == 404  # not finished yet
    await run_worker_once(state)
    r = await android.get(job + "/gif")
    assert r.status_code == 200 and r.headers["content-type"] == "image/gif"
    assert Image.open(io.BytesIO(r.content)).n_frames == FRAMES
    assert (await android.get(job + "/gif")).content == r.content  # kept, not drawn again
    # the picture is still the job's only result: installed apps show the first asset
    assert [a["mime_type"] for a in (await android.get(job)).json()["assets"]] == ["image/png"]

    # turned off in Studio: gone for pictures already made, too
    url = f"{creator.ws}/manage/templates/{t['id']}"
    r = await creator.put(url, json={**GHIBLI, "slug": "gifted", "base_version": 1})
    assert r.status_code == 200 and r.json()["template"]["current"]["gif_effect"] == ""
    assert (await android.get(job + "/gif")).status_code == 404
    r = await creator.post(url + "/versions/1/restore")
    assert r.json()["template"]["current"]["gif_effect"] == "confetti"
    assert (await android.get(job + "/gif")).status_code == 200


async def test_a_gif_is_free_and_private(app, state):
    android = await app_client(app, state)
    editor = await member(app, state, android.app_row, "editor", CREATOR)
    await create_template(editor, {**GIFTED, "credit_cost": 2})
    await sign_in_phone(android, state)
    account = await state.endusers.get(android.app_row.id, uuid.UUID(android.user_id))
    await state.billing.adjust(editor.user, account, 5, "test")
    r = await android.post("/v1/app/templates/gifted/generations", files=PHOTO)
    left = r.json()["credits"]
    await run_worker_once(state)
    url = f"/v1/app/generations/{r.json()['id']}/gif"
    assert (await android.get(url)).status_code == 200
    assert (await android.get("/v1/app/me")).json()["credits"] == left
    await sign_in_phone(android, state, "9876500099")
    assert (await android.get(url)).status_code == 404


async def test_gif_effect_is_checked(creator):
    url = creator.ws + "/manage/templates"
    assert (await creator.post(url, json={**GIFTED, "gif_effect": "lasers"})).status_code == 422
    video = {**GIFTED, "media_type": "video", "model": "fake-video-1"}
    r = await creator.post(url, json=video)
    assert r.status_code == 422 and "gif_effect" in r.text


async def test_a_moving_cover_is_a_choice_per_template(app, admin, creator, ws):
    async def upload():
        files = {"file": ("c.png", night((400, 500)), "image/png")}
        return (await creator.post(creator.ws + "/uploads", files=files)).json()["id"]

    r = await creator.post(creator.ws + "/manage/templates", json={**GIFTED, "gif_cover": True})
    assert r.status_code == 422 and "gif_cover" in r.text  # no cover to move
    cover = await upload()
    r = await creator.post(
        creator.ws + "/manage/templates",
        json={**GIFTED, "gif_effect": "", "cover_upload": cover, "gif_cover": True},
    )
    assert r.status_code == 422 and "gif_cover" in r.text  # no effect to move it with

    await create_template(creator, {**GIFTED, "cover_upload": cover, "gif_cover": True})
    await create_template(creator, {**GIFTED, "slug": "still-cover", "cover_upload": cover})
    android = await key_client(app, admin, ws.id)
    listed = {t["slug"]: t for t in (await android.get("/v1/app/templates")).json()["templates"]}
    assert listed["still-cover"]["gif"] and listed["still-cover"]["cover_gif_url"] is None
    assert (await android.get("/v1/app/templates/still-cover/cover-gif")).status_code == 404
    # installed apps still get the still
    assert (await android.get(listed["gifted"]["cover_url"])).headers["content-type"] == "image/png"
    r = await android.get(listed["gifted"]["cover_gif_url"])
    assert r.status_code == 200 and r.headers["content-type"] == "image/gif"
    assert Image.open(io.BytesIO(r.content)).n_frames == FRAMES
    assert (await creator.get(creator.ws + "/templates/gifted/cover-gif")).content == r.content
