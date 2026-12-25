"""Reconciliation with autorev: what its webhooks should have told us, asked for instead. Time passes by
handing `reconcile` (and the billing sweep) a later `now`; autorev's API is mocked with respx."""

from datetime import UTC, datetime, timedelta

import httpx
import pytest
import respx
from sqlalchemy import update

from studio.db.tables import PaymentOrder
from tests.test_billing import MONTHLY
from tests.test_payments import (
    AUTOREV_APP,
    TRIAL,
    active,
    checkout,
    me,
    paid_until,
    paying_app,
    status,
    trial_started,
    webhook,
)
from tests.test_provider_keys import secrets_key  # noqa: F401

pytestmark = pytest.mark.usefixtures("secrets_key")


@pytest.fixture
def autorev(state):
    with respx.mock(
        base_url=f"{state.settings.autorev_url}/api/v1/{AUTOREV_APP}", assert_all_called=False
    ) as m:
        yield m


def later(**delta) -> datetime:
    return datetime.now(UTC) + timedelta(**delta)


async def order_status(c, order_id) -> str:
    [o] = [o for o in (await c.get("/v1/app/subscriptions/orders")).json() if o["id"] == order_id]
    return o["status"]


# ---- pending checkouts --------------------------------------------------------------------------------


async def test_a_missed_activation_is_picked_up(app, state, admin, autorev):
    c = await paying_app(app, state, admin, autorev)
    order = await checkout(c, autorev)
    route = autorev.get("/razorpay/status/rzsub_1").mock(return_value=status("ACTIVE"))

    fresh = await state.payments.reconcile()  # just created: left to the webhook
    assert fresh.orders_checked == 0 and not route.called

    r = await state.payments.reconcile(now=later(minutes=5))
    assert (r.orders_checked, r.orders_activated) == (1, 1)
    assert await order_status(c, order["id"]) == "active"
    assert (await me(c))["credits"] == MONTHLY["credits_per_month"]
    # nothing left to do, and the late webhook changes nothing
    assert (await state.payments.reconcile(now=later(minutes=10))).orders_checked == 0
    await webhook(
        c, "subscription.activated", {"state": "ACTIVE", "subscription_validity_end_date": paid_until()}
    )
    assert (await me(c))["credits"] == MONTHLY["credits_per_month"]


async def test_a_rejected_mandate_fails_the_order(app, state, admin, autorev):
    c = await paying_app(app, state, admin, autorev)
    order = await checkout(c, autorev)
    autorev.get("/razorpay/status/rzsub_1").mock(return_value=status("FAILED"))
    r = await state.payments.reconcile(now=later(minutes=5))
    assert r.orders_failed == 1
    assert await order_status(c, order["id"]) == "failed"


async def test_abandoned_checkouts_are_cancelled_but_a_late_payment_still_counts(app, state, admin, autorev):
    c = await paying_app(app, state, admin, autorev)
    order = await checkout(c, autorev)
    autorev.get("/razorpay/status/rzsub_1").mock(return_value=status("AUTHORIZATION_PENDING"))

    r = await state.payments.reconcile(now=later(hours=2))
    assert (r.orders_checked, r.orders_abandoned) == (1, 0)
    assert await order_status(c, order["id"]) == "pending"

    r = await state.payments.reconcile(now=later(hours=25))
    assert r.orders_abandoned == 1
    assert await order_status(c, order["id"]) == "cancelled"
    assert (await state.payments.reconcile(now=later(hours=26))).orders_checked == 0

    # the payer finished the mandate after all: autorev may have charged, so it activates
    await webhook(
        c, "subscription.activated", {"state": "ACTIVE", "subscription_validity_end_date": paid_until()}
    )
    assert await order_status(c, order["id"]) == "active"
    assert (await me(c))["subscription"]["status"] == "active"


async def test_an_order_autorev_never_answered_for_fails(app, state, admin, autorev):
    c = await paying_app(app, state, admin, autorev)
    order = await checkout(c, autorev)
    async with state.db.begin() as s:  # the process died between the setup call and saving its answer
        await s.execute(update(PaymentOrder).values(autorev_subscription_id=None))
    route = autorev.get("/razorpay/status/rzsub_1").mock(return_value=status("ACTIVE"))

    assert (await state.payments.reconcile(now=later(minutes=5))).orders_failed == 0
    r = await state.payments.reconcile(now=later(hours=2))
    assert r.orders_failed == 1 and not route.called
    assert await order_status(c, order["id"]) == "failed"


async def test_autorev_being_down_changes_nothing(app, state, admin, autorev):
    c = await paying_app(app, state, admin, autorev)
    order = await checkout(c, autorev)
    autorev.get("/razorpay/status/rzsub_1").mock(side_effect=httpx.ConnectError("down"))
    r = await state.payments.reconcile(now=later(hours=25))
    assert (r.orders_checked, r.errors, r.orders_abandoned) == (1, 1, 0)
    assert await order_status(c, order["id"]) == "pending"  # not abandoned on a guess


# ---- renewals -------------------------------------------------------------------------------------------


async def test_a_missed_renewal_extends_the_period(app, state, admin, autorev):
    c = await paying_app(app, state, admin, autorev)
    await active(c, autorev)  # paid until day 36
    route = autorev.get("/razorpay/status/rzsub_1").mock(return_value=status("ACTIVE", days=66))

    early = await state.payments.reconcile(now=later(days=10))  # not near the paid-up date yet
    assert early.subscriptions_checked == 0 and not route.called

    r = await state.payments.reconcile(now=later(days=36))
    assert (r.subscriptions_checked, r.subscriptions_renewed) == (1, 1)
    assert (await me(c))["subscription"]["current_period_end"].startswith(paid_until(66))


async def test_still_collecting_is_left_alone(app, state, admin, autorev):
    c = await paying_app(app, state, admin, autorev)
    await active(c, autorev)
    autorev.get("/razorpay/status/rzsub_1").mock(return_value=status("ACTIVE", days=36))
    r = await state.payments.reconcile(now=later(days=36))
    assert (r.subscriptions_checked, r.subscriptions_renewed, r.subscriptions_stopped) == (1, 0, 0)
    sub = (await me(c))["subscription"]
    assert sub["cancel_at_period_end"] is False and sub["current_period_end"].startswith(paid_until(36))


async def test_a_missed_halt_or_revoke_stops_renewal(app, state, admin, autorev):
    c = await paying_app(app, state, admin, autorev)
    await active(c, autorev)
    autorev.get("/razorpay/status/rzsub_1").mock(return_value=status("CANCELLED", days=36))
    r = await state.payments.reconcile(now=later(days=36))
    assert r.subscriptions_stopped == 1
    sub = (await me(c))["subscription"]
    assert sub["status"] == "active" and sub["cancel_at_period_end"] is True
    # it ends on its own now; nothing more to ask autorev
    assert (await state.payments.reconcile(now=later(days=36, hours=1))).subscriptions_checked == 0


async def test_a_lapsed_subscription_comes_back_when_autorev_collected(app, state, admin, autorev):
    c = await paying_app(app, state, admin, autorev)
    await active(c, autorev)
    await state.billing.grant_due_credits(now=later(days=38))  # the paid period ran out
    assert (await me(c))["subscription"] is None or (await me(c))["subscription"]["status"] == "expired"

    autorev.get("/razorpay/status/rzsub_1").mock(return_value=status("ACTIVE", days=68))
    r = await state.payments.reconcile(now=later(days=38))
    assert r.subscriptions_renewed == 1
    sub = (await me(c))["subscription"]
    assert sub["status"] == "active" and sub["current_period_end"].startswith(paid_until(68))

    # lapsed long ago: no longer asked about
    await state.billing.grant_due_credits(now=later(days=80))
    assert (await state.payments.reconcile(now=later(days=80))).subscriptions_checked == 0


# ---- running it ---------------------------------------------------------------------------------------


async def test_admins_run_it_and_the_worker_sweeps(app, state, admin, autorev):
    from studio.main import make_worker

    c = await paying_app(app, state, admin, autorev)
    order = await checkout(c, autorev)
    route = autorev.get("/razorpay/status/rzsub_1").mock(return_value=status("AUTHORIZATION_PENDING"))
    r = await admin.post("/v1/admin/payments/reconcile")
    assert r.status_code == 200 and r.json()["orders_checked"] == 0 and r.json()["skipped"] is False

    async with state.db.begin() as s:  # created a while ago
        await s.execute(update(PaymentOrder).values(created_at=later(minutes=-10)))
    route.mock(return_value=status("ACTIVE"))
    await make_worker(state).payments_sweep()
    assert await order_status(c, order["id"]) == "active"


# ---- the end of a paid trial ---------------------------------------------------------------------------


def trial_status(state="ACTIVE", days=13, paid=None):
    r = status(state, days).json()
    return httpx.Response(200, json={**r, "last_payment_status": paid})


async def test_a_trial_waits_for_its_first_payment_without_ending_or_granting(app, state, admin, autorev):
    c = await paying_app(app, state, admin, autorev, **TRIAL)
    await trial_started(c, autorev)
    route = autorev.get("/razorpay/status/rzsub_1")
    route.mock(return_value=trial_status())  # ACTIVE, with autorev's grace in the date, nothing paid
    before = (await me(c))["subscription"]

    # the day before the end: nothing changes, and no month is granted ahead of the money
    r = await state.payments.reconcile(now=later(days=6, hours=2))
    assert (r.subscriptions_checked, r.subscriptions_renewed) == (1, 0)
    assert (await me(c))["credits"] == 5 and (await me(c))["subscription"] == before

    # at the end it stays on, so the app doesn't ask for a second subscription
    await state.payments.reconcile(now=later(days=6, hours=23, minutes=30))
    await state.billing.grant_due_credits(later(days=7, hours=3))
    user = await me(c)
    assert user["credits"] == 5 and user["subscription"]["trial"] is True
    assert user["subscription"]["trial_ends_at"] == before["trial_ends_at"]
    r = await c.post("/v1/app/subscriptions", json={"plan_id": c.plan["id"], "email": "a@b.co"})
    assert r.status_code == 409

    # the payment lands and its webhook is lost: the sweep still finds it, once
    route.mock(return_value=trial_status(days=44, paid="SUCCESS"))
    r = await state.payments.reconcile(now=later(days=7, hours=5))
    assert r.subscriptions_renewed == 1
    await state.payments.reconcile(now=later(days=7, hours=6))
    user = await me(c)
    assert user["credits"] == 5 + MONTHLY["credits_per_month"] and user["subscription"]["trial"] is False


async def test_a_trial_whose_payment_never_comes_ends_without_credits(app, state, admin, autorev):
    c = await paying_app(app, state, admin, autorev, **TRIAL)
    await trial_started(c, autorev)
    route = autorev.get("/razorpay/status/rzsub_1")
    route.mock(return_value=trial_status(paid="FAILED"))
    await state.payments.reconcile(now=later(days=6, hours=23, minutes=30))
    route.mock(return_value=trial_status("HALTED", days=7, paid="FAILED"))
    r = await state.payments.reconcile(now=later(days=9))
    assert r.subscriptions_stopped == 1
    await state.billing.grant_due_credits(later(days=9))
    user = await me(c)
    assert user["subscription"] is None and user["credits"] == 5


async def test_a_cancelled_trial_is_not_held(app, state, admin, autorev):
    c = await paying_app(app, state, admin, autorev, **TRIAL)
    await trial_started(c, autorev)
    autorev.post("/razorpay/revoke/rzsub_1").mock(
        return_value=httpx.Response(200, json={"state": "CANCELLED"})
    )
    await c.post("/v1/app/subscriptions/current/cancel")
    r = await state.payments.reconcile(now=later(days=6, hours=23, minutes=30))
    assert r.subscriptions_checked == 0
    await state.billing.grant_due_credits(later(days=7, minutes=1))
    assert (await me(c))["subscription"] is None
