"""Coin top-ups: what an app sells, who can buy, and credits added once however the payment is reported.
autorev's API is mocked with respx."""

import json
from datetime import UTC, datetime, timedelta

import httpx
import pytest
import respx

from studio.endusers.payments import Reconciled
from tests.conftest import sign_in_phone
from tests.test_billing import MONTHLY
from tests.test_payments import AUTOREV_APP, paid_until, paying_app, webhook
from tests.test_payments import checkout as plan_checkout
from tests.test_provider_keys import secrets_key  # noqa: F401

pytestmark = pytest.mark.usefixtures("secrets_key")

OFFER = {"topup_step": 500, "topup_max": 5000, "topup_credit_price_minor": 100}


@pytest.fixture
def autorev(state):
    with respx.mock(
        base_url=f"{state.settings.autorev_url}/api/v1/{AUTOREV_APP}", assert_all_called=False
    ) as m:
        yield m


async def seller(app, state, admin, autorev, subscribed=True, **plan):
    c = await paying_app(app, state, admin, autorev, **plan)
    r = await admin.patch(f"/v1/admin/apps/{c.app_row.id}", json=OFFER)
    assert r.status_code == 200, r.text
    if subscribed:
        await plan_checkout(c, autorev)
        await webhook(
            c, "subscription.activated", {"state": "ACTIVE", "subscription_validity_end_date": paid_until()}
        )
    return c


def payment(state="PENDING", amount=50000, pid="pay_1"):
    return {"payment_id": pid, "state": state, "amount": amount, "currency": "INR"}


async def buy(c, autorev, credits=500, pid="pay_1", **body):
    autorev.post("/razorpay/payments").respond(
        200,
        json={
            **payment(amount=credits * 100, pid=pid),
            "razorpay_order_id": f"order_{pid}",
            "razorpay_key_id": "rzp_test_Ab12Cd34Ef",
        },
    )
    return await c.post("/v1/app/topups", json={"credits": credits, "email": "jane@example.com", **body})


async def balance(c) -> int:
    return (await c.get("/v1/app/me")).json()["credits"]


HAD = MONTHLY["credits_per_month"]


async def test_the_offer_is_in_the_app_config_only_when_it_can_be_paid(app, state, admin, autorev):
    c = await seller(app, state, admin, autorev, subscribed=False)
    offer = (await c.get("/v1/app")).json()["payments"]["topup"]
    assert offer == {"step": 500, "max": 5000, "credit_price_minor": 100, "currency": "INR"}
    url = f"/v1/admin/apps/{c.app_row.id}"
    await admin.patch(url, json={"payment_provider": "none"})
    assert (await c.get("/v1/app")).json()["payments"]["topup"] is None
    await admin.patch(url, json={"payment_provider": "razorpay", "topup_step": 0})
    assert (await c.get("/v1/app")).json()["payments"]["topup"] is None


@pytest.mark.parametrize(
    "bad",
    [{"topup_max": 5100}, {"topup_max": 0}, {"topup_step": 5, "topup_max": 5, "topup_credit_price_minor": 1}],
)
async def test_an_offer_that_does_not_add_up_is_refused(app, state, admin, autorev, bad):
    c = await seller(app, state, admin, autorev, subscribed=False)
    assert (await admin.patch(f"/v1/admin/apps/{c.app_row.id}", json=bad)).status_code == 422


async def test_buying_coins_adds_them_once(app, state, admin, autorev):
    c = await seller(app, state, admin, autorev)
    r = await buy(c, autorev, 1500)
    assert r.status_code == 201, r.text
    t = r.json()
    assert (t["status"], t["credits"], t["amount_minor"]) == ("pending", 1500, 150000)
    assert t["razorpay"] == {
        "key_id": "rzp_test_Ab12Cd34Ef",
        "order_id": "order_pay_1",
        "amount": 150000,
        "currency": "INR",
        "name": "Customer",
        "email": "jane@example.com",
        "phone": "9876543210",
    }
    sent = json.loads(autorev.calls.last.request.content)
    assert (sent["amount"], sent["external_ref"]) == (150000, f"studio-topup:{t['id']}")
    assert sent["notes"]["coins"] == "1500"

    status = autorev.get("/razorpay/payments/pay_1").respond(200, json=payment(amount=150000))
    assert (await c.get(f"/v1/app/topups/{t['id']}")).json()["status"] == "pending"
    assert await balance(c) == HAD
    status.respond(200, json=payment("PAID", 150000))
    assert (await c.get(f"/v1/app/topups/{t['id']}")).json()["status"] == "paid"
    assert await balance(c) == HAD + 1500
    # polled again, and the webhook arrives too (twice)
    await c.get(f"/v1/app/topups/{t['id']}")
    for _ in range(2):
        r = await webhook(c, "payment.succeeded", payment("PAID", 150000))
        assert r.status_code == 200
    assert await balance(c) == HAD + 1500
    history = (await c.get("/v1/app/me/credits")).json()
    assert [(e["reason"], e["delta"]) for e in history if e["reason"] == "topup"] == [("topup", 1500)]
    assert [x["status"] for x in (await c.get("/v1/app/topups")).json()] == ["paid"]


async def test_only_the_steps_on_offer_can_be_bought(app, state, admin, autorev):
    c = await seller(app, state, admin, autorev)
    calls = len(autorev.calls)
    for credits in (1, 499, 750, 5500):
        r = await buy(c, autorev, credits)
        assert r.status_code == 422 and r.json()["error"]["field"] == "credits", credits
    assert len(autorev.calls) == calls
    assert (await buy(c, autorev, 5000)).status_code == 201


async def test_a_phone_account_needs_no_email(app, state, admin, autorev):
    c = await seller(app, state, admin, autorev)
    r = await buy(c, autorev, 500, email=None)
    assert r.status_code == 201, r.text
    assert json.loads(autorev.calls.last.request.content)["email"] == "user-9876543210@appjs.tech"


async def test_without_a_plan_coins_can_be_bought_and_no_plan_starts(app, state, admin, autorev):
    c = await seller(app, state, admin, autorev, subscribed=False)
    before = (await c.get("/v1/app/me")).json()
    assert before["subscription"] is None
    r = await buy(c, autorev)
    assert r.status_code == 201
    autorev.get("/razorpay/payments/pay_1").respond(200, json=payment("PAID", 50000))
    assert (await c.get(f"/v1/app/topups/{r.json()['id']}")).json()["status"] == "paid"
    after = (await c.get("/v1/app/me")).json()
    assert after["credits"] == before["credits"] + 500 and after["subscription"] is None


async def test_a_trial_user_can_buy(app, state, admin, autorev):
    trial = {"trial_enabled": True, "trial_days": 7, "trial_credits": 5, "trial_price_minor": 4900}
    c = await seller(app, state, admin, autorev, **trial)
    assert (await c.get("/v1/app/me")).json()["subscription"]["trial"] is True
    assert (await buy(c, autorev)).status_code == 201


async def test_an_app_that_sells_none(app, state, admin, autorev):
    c = await seller(app, state, admin, autorev)
    await admin.patch(f"/v1/admin/apps/{c.app_row.id}", json={"topup_step": 0})
    r = await buy(c, autorev)
    assert r.status_code == 409 and r.json()["error"]["code"] == "payments_unavailable"


async def test_a_gateway_error_fails_the_topup(app, state, admin, autorev):
    c = await seller(app, state, admin, autorev)
    autorev.post("/razorpay/payments").mock(
        return_value=httpx.Response(502, json={"detail": "Razorpay error: x"})
    )
    r = await c.post("/v1/app/topups", json={"credits": 500, "email": "a@b.co"})
    assert r.status_code == 502
    assert [x["status"] for x in (await c.get("/v1/app/topups")).json()] == ["failed"]


async def test_a_wrong_amount_adds_nothing(app, state, admin, autorev):
    c = await seller(app, state, admin, autorev)
    await buy(c, autorev, 500)
    await webhook(c, "payment.succeeded", payment("PAID", 100))
    assert await balance(c) == HAD


async def test_topups_are_private_to_their_buyer(app, state, admin, autorev):
    c = await seller(app, state, admin, autorev)
    t = (await buy(c, autorev)).json()
    await sign_in_phone(c, state, "9876500000")
    assert (await c.get(f"/v1/app/topups/{t['id']}")).status_code == 404
    assert (await c.get("/v1/app/topups")).json() == []


async def test_reconcile_finds_missed_payments_and_drops_abandoned_ones(app, state, admin, autorev):
    c = await seller(app, state, admin, autorev)
    await buy(c, autorev, 500, pid="pay_1")
    left = (await buy(c, autorev, 1000, pid="pay_2")).json()
    autorev.get("/razorpay/payments/pay_1").respond(200, json=payment("PAID", 50000))
    pending = autorev.get("/razorpay/payments/pay_2").respond(200, json=payment(amount=100000, pid="pay_2"))
    assert (await state.payments.reconcile()).topups_checked == 0  # fresh: left to the webhook

    r = await state.payments.reconcile(now=datetime.now(UTC) + timedelta(minutes=5))
    assert (r.topups_checked, r.topups_paid, r.topups_abandoned) == (2, 1, 0)
    assert await balance(c) == HAD + 500

    async def much_later() -> Reconciled:
        out = Reconciled()
        await state.payments.topups.reconcile(datetime.now(UTC) + timedelta(hours=25), out)
        return out

    assert (await much_later()).topups_abandoned == 1
    assert (await much_later()).topups_checked == 0
    # paid after all: the coins still arrive
    pending.respond(200, json=payment("PAID", 100000, pid="pay_2"))
    assert (await c.get(f"/v1/app/topups/{left['id']}")).json()["status"] == "paid"
    assert await balance(c) == HAD + 1500


async def test_paid_after_the_account_was_deleted_adds_nothing(app, state, admin, autorev):
    c = await seller(app, state, admin, autorev)
    await buy(c, autorev)
    autorev.post("/razorpay/revoke/rzsub_1").respond(200, json={"state": "CANCELLED"})
    assert (await c.delete("/v1/app/me")).status_code == 204
    assert (await webhook(c, "payment.succeeded", payment("PAID"))).status_code == 200
