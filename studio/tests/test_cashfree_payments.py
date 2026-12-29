"""Cashfree subscription checkout, webhook activation, top-ups, mixed Razorpay+Cashfree coexistence,
and X-App-Features backward-compatibility gating."""

import json
import time
import uuid

import httpx
import pytest
import respx

from studio.endusers.payments import sign
from tests.conftest import app_client, sign_in_phone
from tests.test_billing import MONTHLY
from tests.test_provider_keys import secrets_key  # noqa: F401

pytestmark = pytest.mark.usefixtures("secrets_key")

AUTOREV_APP = "cf1234567890abcd"
HOOK_SECRET = "whsec_" + "c" * 32


@pytest.fixture
def autorev(state):
    base = f"{state.settings.autorev_url}/api/v1/{AUTOREV_APP}"
    with respx.mock(base_url=base, assert_all_called=False) as mock:
        mock.base = base
        yield mock


async def cashfree_app(app, state, admin, **plan):
    c = await app_client(app, state, require_login=True)
    url = f"/v1/admin/apps/{c.app_row.id}"
    r = await admin.patch(
        url,
        json={
            "payment_provider": "cashfree",
            "autorev_app_id": AUTOREV_APP,
            "autorev_api_key": "k" * 64,
            "autorev_webhook_secret": HOOK_SECRET,
            "topup_step": 100,
            "topup_max": 1000,
            "topup_credit_price_minor": 100,
        },
    )
    assert r.status_code == 200, r.text
    c.plan = (await admin.post(f"{url}/plans", json={**MONTHLY, **plan})).json()
    await sign_in_phone(c, state)
    return c


def send_autorev_hook(client, event: str, data: dict):
    body = json.dumps(
        {
            "event": event,
            "delivery_id": str(uuid.uuid4()),
            "app_id": AUTOREV_APP,
            "data": data,
        }
    ).encode()
    ts = str(int(time.time()))
    return client.post(
        "/v1/webhooks/autorev",
        content=body,
        headers={
            "Content-Type": "application/json",
            "X-Autorev-Event": event,
            "X-Autorev-Timestamp": ts,
            "X-Autorev-Signature": sign(HOOK_SECRET, body),
        },
    )


async def test_x_app_features_gates_cashfree(app, state, admin):
    c = await cashfree_app(app, state, admin)
    # Older client without "cashfree" feature sees provider="none" and no topup
    old = await c.get("/v1/app", headers={"X-App-Features": "inputs,video_output"})
    assert old.status_code == 200
    assert old.json()["payments"]["provider"] == "none"
    assert old.json()["payments"]["topup"] is None

    # Newer client advertising "cashfree" sees provider="cashfree" and topup offer
    new = await c.get("/v1/app", headers={"X-App-Features": "inputs,video_output,cashfree"})
    assert new.status_code == 200
    assert new.json()["payments"]["provider"] == "cashfree"
    assert new.json()["payments"]["topup"]["step"] == 100


async def test_cashfree_subscription_checkout_webhook_and_cancel(app, state, admin, autorev):
    c = await cashfree_app(app, state, admin)
    autorev.post("/cashfree/setup").mock(
        return_value=httpx.Response(
            200,
            json={
                "subscription_id": "cfsub_1",
                "external_ref": "studio:ord",
                "environment": "SANDBOX",
                "cf_subscription_id": "cf_int_1",
                "subscription_session_id": "sub_sess_abc",
                "amount": 19900,
                "currency": "INR",
            },
        )
    )
    r = await c.post("/v1/app/subscriptions", json={"plan_id": c.plan["id"], "method": "upi"})
    assert r.status_code == 201, r.text
    out = r.json()
    assert out["gateway"] == "cashfree"
    assert out["razorpay"] is None
    assert out["cashfree"]["subscription_id"] == "cfsub_1"
    assert out["cashfree"]["subscription_session_id"] == "sub_sess_abc"
    assert out["cashfree"]["environment"] == "SANDBOX"

    # Webhook activates subscription with provider="cashfree"
    wh = await send_autorev_hook(
        c,
        "subscription.activated",
        {
            "gateway": "cashfree",
            "subscription_id": "cfsub_1",
            "state": "ACTIVE",
            "subscription_validity_end_date": "2027-02-05",
        },
    )
    assert wh.status_code == 200
    assert wh.json()["outcome"] == "subscription.activated"

    me = (await c.get("/v1/app/me")).json()
    assert me["subscription"]["provider"] == "cashfree"
    assert me["subscription"]["status"] == "active"

    # Cancel routes to /cashfree/revoke/cfsub_1
    revoke_route = autorev.post("/cashfree/revoke/cfsub_1").mock(
        return_value=httpx.Response(200, json={"subscription_id": "cfsub_1", "state": "CANCELLED"})
    )
    cancel = await c.post("/v1/app/subscriptions/current/cancel")
    assert cancel.status_code == 200
    assert cancel.json()["subscription"]["cancel_at_period_end"] is True
    assert revoke_route.called


async def test_cashfree_topup_checkout_and_webhook(app, state, admin, autorev):
    c = await cashfree_app(app, state, admin)
    autorev.post("/cashfree/payments").mock(
        return_value=httpx.Response(
            200,
            json={
                "payment_id": "cfpay_1",
                "external_ref": "studio-topup:1",
                "environment": "SANDBOX",
                "cf_order_id": "cf_ord_1",
                "order_id": "cfpay_1",
                "payment_session_id": "pay_sess_xyz",
                "amount": 10000,
                "currency": "INR",
            },
        )
    )
    r = await c.post("/v1/app/topups", json={"credits": 100})
    assert r.status_code == 201, r.text
    out = r.json()
    assert out["razorpay"] is None
    assert out["cashfree"]["order_id"] == "cfpay_1"
    assert out["cashfree"]["payment_session_id"] == "pay_sess_xyz"

    wh = await send_autorev_hook(
        c,
        "payment.succeeded",
        {
            "gateway": "cashfree",
            "payment_id": "cfpay_1",
            "state": "PAID",
            "amount": 10000,
        },
    )
    assert wh.status_code == 200
    me = (await c.get("/v1/app/me")).json()
    assert me["credits"] == 100


async def test_mixed_razorpay_and_cashfree_coexistence(app, state, admin, autorev):
    """Switching an app from razorpay to cashfree keeps revoking existing razorpay subs via /razorpay/."""
    c = await cashfree_app(app, state, admin)
    url = f"/v1/admin/apps/{c.app_row.id}"
    # Start on razorpay
    await admin.patch(url, json={"payment_provider": "razorpay"})
    autorev.post("/razorpay/setup").mock(
        return_value=httpx.Response(
            200,
            json={
                "subscription_id": "rzsub_old",
                "razorpay_key_id": "rzp_test_1",
                "razorpay_customer_id": "cust_1",
                "razorpay_order_id": "order_1",
                "amount": 19900,
                "currency": "INR",
            },
        )
    )
    r = await c.post("/v1/app/subscriptions", json={"plan_id": c.plan["id"], "method": "upi"})
    assert r.status_code == 201
    await send_autorev_hook(
        c,
        "subscription.activated",
        {
            "gateway": "razorpay",
            "subscription_id": "rzsub_old",
            "state": "ACTIVE",
            "subscription_validity_end_date": "2027-02-05",
        },
    )
    # Switch app to cashfree
    await admin.patch(url, json={"payment_provider": "cashfree"})
    # Cancelling the existing razorpay sub must still call /razorpay/revoke/rzsub_old
    rz_revoke = autorev.post("/razorpay/revoke/rzsub_old").mock(
        return_value=httpx.Response(200, json={"subscription_id": "rzsub_old", "state": "CANCELLED"})
    )
    cancel = await c.post("/v1/app/subscriptions/current/cancel")
    assert cancel.status_code == 200
    assert rz_revoke.called
