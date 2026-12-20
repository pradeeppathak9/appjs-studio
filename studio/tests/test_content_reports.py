"""End users report generated images (Google Play's AI-Generated Content policy); admins review them."""

from tests.conftest import create_template, run_worker_once
from tests.test_apps import FREE, PHOTO, key_client


async def _job(app, state, admin, creator, ws):
    await create_template(creator, FREE)
    android = await key_client(app, admin, ws.id)
    job = (await android.post("/v1/app/templates/ghibli-fake/generations", files=PHOTO)).json()
    await run_worker_once(state)
    return android, job


async def test_user_reports_a_generated_image_and_admin_resolves_it(app, state, admin, creator, ws):
    android, job = await _job(app, state, admin, creator, ws)
    url = f"/v1/app/generations/{job['id']}/report"

    r = await android.post(url, json={"reason": "sexual", "note": "  not what I asked for "})
    assert r.status_code == 200, r.text
    first = r.json()
    assert first["job_id"] == job["id"] and first["status"] == "open" and first["reason"] == "sexual"

    page = (await admin.get(f"/v1/admin/apps/{ws.id}/reports")).json()
    assert page["total"] == 1
    item = page["items"][0]
    assert item["note"] == "not what I asked for" and item["device_id"] == "device-1"

    r = await admin.put(f"/v1/admin/apps/{ws.id}/reports/{first['id']}", json={"status": "resolved"})
    assert r.status_code == 200 and r.json()["resolved_at"] is not None
    assert (await admin.get(f"/v1/admin/apps/{ws.id}/reports", params={"status": "open"})).json()[
        "total"
    ] == 0

    # reporting again replaces the report and reopens it
    r = await android.post(url, json={"reason": "other"})
    assert r.json()["id"] == first["id"] and r.json()["status"] == "open"
    item = (await admin.get(f"/v1/admin/apps/{ws.id}/reports", params={"status": "open"})).json()["items"][0]
    assert item["reason"] == "other" and item["note"] is None and item["resolved_at"] is None


async def test_reports_are_limited_to_the_users_own_jobs(app, state, admin, creator, ws):
    android, job = await _job(app, state, admin, creator, ws)
    url = f"/v1/app/generations/{job['id']}/report"
    other = await key_client(app, admin, ws.id, device="device-2")
    assert (await other.post(url, json={"reason": "violent"})).status_code == 404
    bad = await android.post(url, json={"reason": "boring"})
    assert bad.status_code == 422
    assert (await android.post(url, json={"reason": "other", "note": "x" * 1001})).status_code == 422
    assert (await admin.get(f"/v1/admin/apps/{ws.id}/reports")).json()["total"] == 0
    r = await admin.put(f"/v1/admin/apps/{ws.id}/reports/{job['id']}", json={"status": "resolved"})
    assert r.status_code == 404
