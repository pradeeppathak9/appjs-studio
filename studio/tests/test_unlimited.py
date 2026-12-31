"""Unlimited plans and their limits, weekly billing, moving up to an unlimited plan, and the switches
for when the app opens its Subscribe screen."""

import asyncio
import json
from datetime import UTC, datetime, timedelta

import httpx
import pytest
from sqlalchemy import text

from studio.endusers.unlimited import IST, allowance
from tests.test_billing import MONTHLY, credits_of, give, photo, setup_app
from tests.test_payments import (  # noqa: F401
    TRIAL,
    autorev,
    checkout,
    me,
    paid_until,
    paying_app,
    secrets_key,
    setup_route,
    status,
    trial_started,
    webhook,
)

pytestmark = pytest.mark.usefixtures("secrets_key")

UNLIMITED = {
    **MONTHLY,
    "slug": "unlimited",
    "name": "Unlimited",
    "price_minor": 99900,
    "credits_per_month": 0,
    "unlimited": True,
    "window_hours": 3,
    "window_limit": 2,
    "daily_limit": 3,
}
NEW_APP = {"X-App-Features": "inputs,unlimited_plans"}


async def on_plan(app, state, admin, **plan):
    c = await setup_app(app, state)
    base = f"/v1/admin/apps/{c.app_row.id}"
    r = await admin.post(f"{base}/plans", json={**UNLIMITED, **plan})
    assert r.status_code == 201, r.text
    c.plan = r.json()
    r = await admin.post(f"{base}/users/{c.user_id}/subscriptions", json={"plan_id": c.plan["id"]})
    assert r.status_code == 201, r.text
    return c


async def run(c):
    return await c.post(f"/v1/app/templates/{c.template['slug']}/generations", files=photo())


async def move_runs(state, hours):
    async with state.db.begin() as s:
        await s.execute(
            text("UPDATE jobs SET created_at = created_at - make_interval(hours => :h)"), {"h": hours}
        )


async def test_runs_are_free_until_the_window_limit(app, state, admin):
    c = await on_plan(app, state, admin, daily_limit=None)
    assert (await me(c))["unlimited"] == {
        "videos": False,
        "window_hours": 3,
        "window_limit": 2,
        "daily_limit": None,
        "left": 2,
        "resets_at": None,
    }
    for _ in range(2):
        r = await run(c)
        assert r.status_code == 202, r.text
    r = await run(c)
    assert (r.status_code, r.json()["error"]["code"]) == (429, "plan_limit_reached")
    u = (await me(c))["unlimited"]
    assert u["left"] == 0 and u["resets_at"] == r.json()["error"]["details"][0]["resets_at"].replace(
        "+00:00", "Z"
    )
    assert await credits_of(c) == 0
    await move_runs(state, 4)  # the window has moved on
    assert (await run(c)).status_code == 202


async def test_the_daily_limit_counts_from_midnight_in_india(app, state, admin):
    c = await on_plan(app, state, admin, window_hours=None, window_limit=None, daily_limit=2)
    for _ in range(2):
        assert (await run(c)).status_code == 202
    assert (await run(c)).status_code == 429
    now = datetime.now(UTC)
    async with state.db() as s:
        a = await allowance(s, c.user_id, now)
        assert a.left == 0
        assert a.resets_at.astimezone(IST).strftime("%H:%M") == "00:00" and a.resets_at > now
        assert (await allowance(s, c.user_id, a.resets_at + timedelta(minutes=1))).left == 2


async def test_failed_runs_do_not_count_and_parallel_runs_cannot_pass_the_limit(app, state, admin):
    c = await on_plan(app, state, admin)
    assert (await run(c)).status_code == 202
    async with state.db.begin() as s:
        await s.execute(text("UPDATE jobs SET status = 'failed'"))
    assert (await me(c))["unlimited"]["left"] == 2
    codes = sorted(r.status_code for r in await asyncio.gather(*[run(c) for _ in range(5)]))
    assert codes == [202, 202, 429, 429, 429]


async def test_videos_cost_credits_unless_the_plan_covers_them(app, state, admin):
    c = await on_plan(app, state, admin)
    async with state.db() as s:
        a = await allowance(s, c.user_id)
    assert a.covers("image") and not a.covers("video")
    url = f"/v1/admin/apps/{c.app_row.id}/plans/{c.plan['id']}"
    assert (await admin.put(url, json={**UNLIMITED, "unlimited_videos": True})).status_code == 200
    async with state.db() as s:
        assert (await allowance(s, c.user_id)).covers("video")


async def test_limits_can_be_changed_or_the_plan_made_ordinary_from_the_console(app, state, admin):
    c = await on_plan(app, state, admin)
    url = f"/v1/admin/apps/{c.app_row.id}/plans/{c.plan['id']}"
    await admin.put(url, json={**UNLIMITED, "window_limit": 9, "daily_limit": 5})
    assert (await me(c))["unlimited"]["left"] == 5
    r = await admin.put(url, json={**UNLIMITED, "window_limit": None})
    assert r.status_code == 422
    r = await admin.put(url, json={**UNLIMITED, "unlimited": False})
    assert (r.json()["window_limit"], r.json()["daily_limit"]) == (None, None)
    assert (await me(c))["unlimited"] is None
    assert (await run(c)).status_code == 402
    await give(admin, c, 5)
    assert (await run(c)).status_code == 202 and await credits_of(c) == 3


async def test_older_app_versions_do_not_see_weekly_or_unlimited_plans(app, state, admin):
    c = await setup_app(app, state)
    base = f"/v1/admin/apps/{c.app_row.id}/plans"
    for p in (MONTHLY, UNLIMITED, {**MONTHLY, "slug": "weekly", "billing_period": "week"}):
        assert (await admin.post(base, json=p)).status_code == 201
    slugs = [p["slug"] for p in (await c.get("/v1/app/plans")).json()]
    assert slugs == ["monthly"]
    slugs = [p["slug"] for p in (await c.get("/v1/app/plans", headers=NEW_APP)).json()]
    assert slugs == ["monthly", "unlimited", "weekly"]


async def test_a_paid_trial_of_an_unlimited_plan_spends_trial_credits(app, state, admin, autorev):  # noqa: F811
    c = await paying_app(app, state, admin, autorev, **{**UNLIMITED, **TRIAL})
    await trial_started(c, autorev)
    user = await me(c)
    assert user["subscription"]["trial"] is True and user["unlimited"] is None and user["credits"] == 5


# ---- weekly billing ---------------------------------------------------------------------------------------


async def test_a_weekly_plan_is_collected_weekly_and_grants_a_week_per_payment(app, state, admin, autorev):  # noqa: F811
    c = await paying_app(app, state, admin, autorev, slug="weekly", billing_period="week")
    order = await checkout(c, autorev)
    assert json.loads(autorev.calls.last.request.content)["frequency"] == "WEEKLY"
    # paid for 7 days, plus the 6 autorev keeps trying to collect the next week in
    autorev.get("/razorpay/status/rzsub_1").mock(return_value=status(days=13))
    assert (await c.get(f"/v1/app/subscriptions/orders/{order['id']}")).json()["status"] == "active"
    assert await credits_of(c) == 40
    later = datetime.now(UTC) + timedelta(days=8)
    assert await state.billing.grant_due_credits(later) == 0  # week 2 isn't paid yet
    renewed = {"subscription_validity_end_date": paid_until(20)}
    assert (await webhook(c, "subscription.next_payment_updated", renewed)).status_code == 200
    assert (await webhook(c, "subscription.next_payment_updated", renewed)).status_code == 200
    assert await state.billing.grant_due_credits(datetime.now(UTC)) == 0  # paid early: from day 7
    assert await state.billing.grant_due_credits(later) == 1
    assert await state.billing.grant_due_credits(later + timedelta(days=7)) == 0
    assert await credits_of(c) == 80
    await webhook(c, "subscription.next_payment_updated", {"subscription_validity_end_date": paid_until(27)})
    assert await state.billing.grant_due_credits(later + timedelta(days=7)) == 1
    notes = [e["note"] for e in (await c.get("/v1/app/me/credits")).json()]
    assert notes == ["Monthly: week 3", "Monthly: week 2", "Monthly: week 1"]


async def test_a_weekly_plan_given_by_an_admin_lasts_a_week(app, state, admin):
    c = await on_plan(app, state, admin, billing_period="week")
    sub = (await me(c))["subscription"]
    start, end = (datetime.fromisoformat(sub[k]) for k in ("current_period_start", "current_period_end"))
    assert end - start == timedelta(days=7) and sub["next_credit_grant_at"] is None


# ---- moving up from a paid plan ----------------------------------------------------------------------------


async def subscribed(app, state, admin, autorev):  # noqa: F811
    c = await paying_app(app, state, admin, autorev)
    order = await checkout(c, autorev)
    autorev.get("/razorpay/status/rzsub_1").mock(return_value=status())
    assert (await c.get(f"/v1/app/subscriptions/orders/{order['id']}")).json()["status"] == "active"
    r = await admin.post(f"/v1/admin/apps/{c.app_row.id}/plans", json={**UNLIMITED, **TRIAL})
    c.unlimited = r.json()
    return c


async def move_up(c, autorev):  # noqa: F811
    setup_route(autorev, "rzsub_un")
    body = {"plan_id": c.unlimited["id"], "email": "a@b.co", "replace_plan": True}
    r = await c.post("/v1/app/subscriptions", json=body)
    assert r.status_code == 201 and (r.json()["amount_minor"], r.json()["trial_days"]) == (99900, None)
    autorev.get("/razorpay/status/rzsub_un").mock(return_value=status())
    return (await c.get(f"/v1/app/subscriptions/orders/{r.json()['id']}")).json()


async def test_moving_up_ends_the_old_plan_and_its_autopay_and_keeps_the_credits(app, state, admin, autorev):  # noqa: F811
    c = await subscribed(app, state, admin, autorev)
    setup_route(autorev)
    r = await c.post("/v1/app/subscriptions", json={"plan_id": c.unlimited["id"], "email": "a@b.co"})
    assert r.status_code == 409  # only when asked for
    body = {"plan_id": c.plan["id"], "email": "a@b.co", "replace_plan": True}
    assert (await c.post("/v1/app/subscriptions", json=body)).status_code == 409  # only to unlimited
    revoke = autorev.post("/razorpay/revoke/rzsub_1").mock(
        return_value=httpx.Response(200, json={"state": "CANCELLED"})
    )
    assert (await move_up(c, autorev))["status"] == "active"
    user = await me(c)
    assert revoke.call_count == 1
    assert user["subscription"]["plan"]["slug"] == "unlimited" and user["unlimited"]["left"] == 2
    assert user["credits"] == 40


async def test_an_autopay_that_could_not_be_ended_when_moving_up_is_ended_later(app, state, admin, autorev):  # noqa: F811
    c = await subscribed(app, state, admin, autorev)
    revoke = autorev.post("/razorpay/revoke/rzsub_1").mock(return_value=httpx.Response(503))
    assert (await move_up(c, autorev))["status"] == "active"
    assert (await state.payments.reconcile()).errors == 1
    revoke.mock(return_value=httpx.Response(200, json={"state": "CANCELLED"}))
    assert (await state.payments.reconcile()).mandates_revoked == 1
    assert (await state.payments.reconcile()).mandates_revoked == 0


# ---- when the app opens its Subscribe screen ----------


async def test_the_subscribe_screen_switches_reach_the_app(app, state, admin):
    c = await setup_app(app, state)
    off = {"after_login": False, "on_open": False, "reopen_minutes": 0}
    assert (await c.get("/v1/app")).json()["subscribe_prompt"] == off
    r = await admin.patch(
        f"/v1/admin/apps/{c.app_row.id}",
        json={"subscribe_after_login": True, "subscribe_on_open": True, "subscribe_reopen_minutes": 5},
    )
    assert r.status_code == 200 and r.json()["subscribe_reopen_minutes"] == 5
    on = {"after_login": True, "on_open": True, "reopen_minutes": 5}
    assert (await c.get("/v1/app")).json()["subscribe_prompt"] == on
