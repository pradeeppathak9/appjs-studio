"""Google Play Billing: settings, plans sold as Play subscriptions, verifying purchases, Play's real-time
notifications, cancelling, reconciliation, and reporting Razorpay payments made through Play's billing
choice screen. Google's APIs are mocked with respx."""

import base64
import json
import uuid
from datetime import UTC, datetime, timedelta

import httpx
import pytest
import respx
from cryptography.hazmat.primitives import serialization
from cryptography.hazmat.primitives.asymmetric import rsa
from sqlalchemy import select

from studio.db.tables import PaymentOrder, PlayExternalTransaction, Subscription
from studio.endusers import google_play
from studio.endusers.google_play import API, split_tax
from tests.conftest import app_client, sign_in_phone
from tests.test_billing import MONTHLY, YEARLY
from tests.test_payments import AUTOREV_APP, HOOK_SECRET, autorev, checkout, me, paid_until, webhook  # noqa: F401
from tests.test_provider_keys import secrets_key  # noqa: F401

pytestmark = pytest.mark.usefixtures("secrets_key")

PACKAGE = "com.appjs.restyle"
TOKEN_URI = "https://oauth2.test/token"
RTDN_TOKEN = "rtdn_" + "t" * 32
PLAY = {**MONTHLY, "google_play_product_id": "restyle_pro", "google_play_base_plan_id": "monthly"}


def service_account() -> dict:
    key = rsa.generate_private_key(public_exponent=65537, key_size=2048)
    pem = key.private_bytes(
        serialization.Encoding.PEM, serialization.PrivateFormat.PKCS8, serialization.NoEncryption()
    ).decode()
    return {
        "type": "service_account",
        "project_id": "appjs-play",
        "private_key_id": "abc",
        "private_key": pem,
        "client_email": f"play-{uuid.uuid4().hex[:8]}@appjs-play.iam.gserviceaccount.com",
        "token_uri": TOKEN_URI,
    }


@pytest.fixture
def play():
    with respx.mock(assert_all_called=False) as mock:
        mock.post(TOKEN_URI).mock(
            return_value=httpx.Response(200, json={"access_token": "ya29.test", "expires_in": 3600})
        )
        mock.api = f"{API}/{PACKAGE}"
        yield mock


async def play_app(app, state, admin, *, razorpay=False, plan=PLAY):
    """An app selling PLAY on Google Play (and on Razorpay, with `razorpay`), and a signed-in user."""
    c = await app_client(app, state, require_login=True)
    url = f"/v1/admin/apps/{c.app_row.id}"
    settings = {
        "google_play_enabled": True,
        "google_play_package": PACKAGE,
        "google_play_service_account": json.dumps(service_account()),
        "google_play_rtdn_token": RTDN_TOKEN,
    }
    if razorpay:
        settings |= {
            "payment_provider": "razorpay",
            "autorev_app_id": AUTOREV_APP,
            "autorev_api_key": "k" * 64,
            "autorev_webhook_secret": HOOK_SECRET,
        }
    r = await admin.patch(url, json=settings)
    assert r.status_code == 200, r.text
    c.settings = r.json()
    c.plan = (await admin.post(f"{url}/plans", json=plan)).json()
    await sign_in_phone(c, state)
    return c


def purchase(
    c,
    state="SUBSCRIPTION_STATE_ACTIVE",
    days=30,
    *,
    owner=None,
    ack="ACKNOWLEDGEMENT_STATE_PENDING",
    auto_renew=True,
    product="restyle_pro",
    base_plan="monthly",
    linked=None,
    phase="basePrice",
):
    body = {
        "subscriptionState": state,
        "latestOrderId": "GPA.1234-5678-9012-34567",
        "acknowledgementState": ack,
        "externalAccountIdentifiers": {"obfuscatedExternalAccountId": owner or c.user_id},
        "lineItems": [
            {
                "productId": product,
                "expiryTime": (datetime.now(UTC) + timedelta(days=days)).isoformat().replace("+00:00", "Z"),
                "autoRenewingPlan": {"autoRenewEnabled": auto_renew},
                "offerDetails": {"basePlanId": base_plan},
                "offerPhase": {phase: {}},
            }
        ],
    }
    if linked:
        body["linkedPurchaseToken"] = linked
    return httpx.Response(200, json=body)


def on_play(play, token="tok-1", **kw):
    return play.get(f"{play.api}/purchases/subscriptionsv2/tokens/{token}")


def ack_route(play, token="tok-1"):
    return play.post(f"{play.api}/purchases/subscriptions/restyle_pro/tokens/{token}:acknowledge").mock(
        return_value=httpx.Response(204)
    )


async def buy(c, play, token="tok-1", **kw):
    on_play(play, token).mock(return_value=purchase(c, **kw))
    ack_route(play, token)
    return await c.post("/v1/app/subscriptions/google-play", json={"purchase_token": token})


async def notify(c, data: dict, token=RTDN_TOKEN, message_id=None):
    payload = {"version": "1.0", "packageName": PACKAGE, "eventTimeMillis": "1", **data}
    envelope = {
        "message": {
            "data": base64.b64encode(json.dumps(payload).encode()).decode(),
            "messageId": message_id or uuid.uuid4().hex,
        },
        "subscription": "projects/appjs-play/subscriptions/studio",
    }
    anon = httpx.AsyncClient(transport=c._transport, base_url=str(c.base_url))
    return await anon.post(f"/v1/webhooks/google-play?token={token}", json=envelope)


def sub_note(kind: int, token="tok-1"):
    return {"subscriptionNotification": {"notificationType": kind, "purchaseToken": token}}


async def subscription(state, token="tok-1") -> Subscription:
    async with state.db() as s:
        return await s.scalar(select(Subscription).where(Subscription.provider_ref == token))


@pytest.fixture(autouse=True)
def fresh_tokens():
    google_play._tokens.clear()


# ---- settings and plans -------------------------------------------------------------------------------


async def test_play_settings_are_write_only_and_turn_play_on_for_the_app(app, state, admin, play):
    c = await play_app(app, state, admin)
    out = c.settings
    assert out["google_play_enabled"] and out["google_play_package"] == PACKAGE
    assert out["google_play_service_account_email"].endswith("@appjs-play.iam.gserviceaccount.com")
    assert out["google_play_rtdn_token_set"] is True
    assert "google_play_service_account" not in out and "google_play_rtdn_token" not in out
    assert (await c.get("/v1/app")).json()["payments"] == {
        "provider": "none",
        "google_play": True,
        "topup": None,
    }
    plans = (await c.get("/v1/app/plans")).json()
    assert plans[0]["google_play_product_id"] == "restyle_pro"
    assert plans[0]["google_play_base_plan_id"] == "monthly"

    url = f"/v1/admin/apps/{c.app_row.id}"
    r = await admin.patch(url, json={"google_play_service_account": '{"type": "user"}'})
    assert r.status_code == 422
    r = await admin.patch(url, json={"google_play_package": "not a package"})
    assert r.status_code == 422


async def test_plan_play_ids_come_in_pairs_and_belong_to_one_plan(app, state, admin, play):
    c = await play_app(app, state, admin)
    url = f"/v1/admin/apps/{c.app_row.id}/plans"
    r = await admin.post(url, json={**YEARLY, "google_play_product_id": "restyle_pro"})
    assert r.status_code == 422
    r = await admin.post(
        url, json={**YEARLY, "google_play_product_id": "Restyle-Pro", "google_play_base_plan_id": "y"}
    )
    assert r.status_code == 422
    r = await admin.post(
        url, json={**YEARLY, **{k: PLAY[k] for k in ("google_play_product_id", "google_play_base_plan_id")}}
    )
    assert r.status_code == 409
    r = await admin.post(
        url, json={**YEARLY, "google_play_product_id": "restyle_pro", "google_play_base_plan_id": "yearly"}
    )
    assert r.status_code == 201, r.text


async def test_connection_test_reports_a_working_service_account(app, state, admin, play):
    c = await play_app(app, state, admin)
    on_play(play, "studio-connection-test").mock(
        return_value=httpx.Response(404, json={"error": {"message": "The purchase token was not found."}})
    )
    r = await admin.post(f"/v1/admin/apps/{c.app_row.id}/google-play/test")
    assert r.json() == {"ok": True, "detail": f"connected to Google Play for {PACKAGE}"}
    play.get(f"{play.api}/purchases/subscriptionsv2/tokens/studio-connection-test").mock(
        return_value=httpx.Response(403, json={"error": {"message": "forbidden"}})
    )
    r = await admin.post(f"/v1/admin/apps/{c.app_row.id}/google-play/test")
    assert r.json()["ok"] is False and "Play Console" in r.json()["detail"]


# ---- purchases ------------------------------------------------------------------------------------------


async def test_a_play_purchase_starts_the_plan_once_and_is_acknowledged(app, state, admin, play):
    c = await play_app(app, state, admin)
    r = await buy(c, play)
    assert r.status_code == 200, r.text
    order = r.json()
    assert order["status"] == "active" and order["gateway"] == "google_play"
    assert order["plan"]["slug"] == "monthly" and order["amount_minor"] == 19900
    user = await me(c)
    assert user["credits"] == 40
    assert user["subscription"]["provider"] == "google_play"
    assert user["subscription"]["cancel_at_period_end"] is False
    end = datetime.fromisoformat(user["subscription"]["current_period_end"])
    assert timedelta(days=29) < end - datetime.now(UTC) < timedelta(days=31)
    acks = [x for x in play.calls if x.request.url.path.endswith(":acknowledge")]
    assert len(acks) == 1
    sent = play.calls[0].request
    assert sent.url == TOKEN_URI and b"jwt-bearer" in sent.content

    # sent again (the app retries until Play shows it acknowledged): same order, no more credits
    again = await buy(c, play, ack="ACKNOWLEDGEMENT_STATE_ACKNOWLEDGED")
    assert again.json()["id"] == order["id"]
    assert (await me(c))["credits"] == 40


async def test_a_purchase_by_another_account_is_refused(app, state, admin, play):
    c = await play_app(app, state, admin)
    r = await buy(c, play, owner=str(uuid.uuid4()))
    assert r.status_code == 409
    assert (await me(c))["subscription"] is None

    assert (await buy(c, play)).status_code == 200
    other = await app_client(app, state, slug="other-client")
    other.headers["X-App-Key"] = c.headers["X-App-Key"]
    await sign_in_phone(other, state, phone="9876500000")
    r = await other.post("/v1/app/subscriptions/google-play", json={"purchase_token": "tok-1"})
    assert r.status_code == 409


async def test_unknown_tokens_and_products_are_rejected(app, state, admin, play):
    c = await play_app(app, state, admin)
    on_play(play, "nope").mock(return_value=httpx.Response(410, json={"error": {"message": "expired"}}))
    r = await c.post("/v1/app/subscriptions/google-play", json={"purchase_token": "nope"})
    assert r.status_code == 422 and r.json()["error"]["code"] == "invalid_purchase"
    r = await buy(c, play, token="tok-2", product="something_else")
    assert r.status_code == 422 and r.json()["error"]["code"] == "validation_error"


async def test_a_pending_purchase_activates_when_play_has_the_money(app, state, admin, play):
    c = await play_app(app, state, admin)
    r = await buy(c, play, state="SUBSCRIPTION_STATE_PENDING", ack="ACKNOWLEDGEMENT_STATE_ACKNOWLEDGED")
    assert r.json()["status"] == "pending"
    assert (await me(c))["subscription"] is None
    # nothing changes before the grace period; then reconcile reads Play again
    on_play(play).mock(return_value=purchase(c))
    later = datetime.now(UTC) + timedelta(seconds=state.settings.payments_reconcile_grace_s + 5)
    result = await state.payments.reconcile(now=later)
    assert result.orders_activated == 1
    assert (await me(c))["subscription"]["provider"] == "google_play"


async def test_plays_introductory_offer_is_the_plans_trial(app, state, admin, play):
    trial = {"trial_enabled": True, "trial_days": 7, "trial_credits": 5, "trial_price_minor": 4900}
    c = await play_app(app, state, admin, plan={**PLAY, **trial})
    r = await buy(c, play, days=7, phase="introductoryPrice")
    assert r.json()["status"] == "active"
    user = await me(c)
    assert user["credits"] == 5 and user["trial_used"] is True
    assert (user["subscription"]["provider"], user["subscription"]["trial"]) == ("google_play", True)

    # still in the offer: nothing more
    on_play(play).mock(
        return_value=purchase(c, days=7, phase="introductoryPrice", ack="ACKNOWLEDGEMENT_STATE_ACKNOWLEDGED")
    )
    await notify(c, sub_note(2))
    assert (await me(c))["credits"] == 5
    # renewed at the base price: the plan's first month
    on_play(play).mock(return_value=purchase(c, days=37, ack="ACKNOWLEDGEMENT_STATE_ACKNOWLEDGED"))
    assert (await notify(c, sub_note(2))).json()["outcome"] == "renewing"
    user = await me(c)
    assert user["credits"] == 5 + PLAY["credits_per_month"] and user["subscription"]["trial"] is False


# ---- notifications -------------------------------------------------------------------------------------


async def test_notifications_need_the_token_and_are_read_back_from_play(app, state, admin, play):
    c = await play_app(app, state, admin)
    await buy(c, play)
    assert (await notify(c, sub_note(2), token="wrong")).status_code == 401
    assert (await notify(c, {"testNotification": {"version": "1.0"}})).json()["outcome"] == "test"

    # renewed: Play moves expiryTime on
    on_play(play).mock(return_value=purchase(c, days=60, ack="ACKNOWLEDGEMENT_STATE_ACKNOWLEDGED"))
    r = await notify(c, sub_note(2), message_id="m-1")
    assert r.json()["outcome"] == "renewing"
    sub = await subscription(state)
    assert sub.current_period_end > datetime.now(UTC) + timedelta(days=59)
    assert (await notify(c, sub_note(2), message_id="m-1")).json()["outcome"] == "duplicate"

    # the user cancelled in Play: access to the paid date, no renewal
    on_play(play).mock(
        return_value=purchase(
            c,
            "SUBSCRIPTION_STATE_CANCELED",
            days=60,
            auto_renew=False,
            ack="ACKNOWLEDGEMENT_STATE_ACKNOWLEDGED",
        )
    )
    assert (await notify(c, sub_note(3))).json()["outcome"] == "ends at period end"
    assert (await me(c))["subscription"]["cancel_at_period_end"] is True

    # refunded and revoked: access ends now
    on_play(play).mock(
        return_value=purchase(
            c,
            "SUBSCRIPTION_STATE_EXPIRED",
            days=-1,
            auto_renew=False,
            ack="ACKNOWLEDGEMENT_STATE_ACKNOWLEDGED",
        )
    )
    assert (await notify(c, sub_note(12))).json()["outcome"] == "expired"
    assert (await subscription(state)).current_period_end <= datetime.now(UTC)


async def test_on_hold_stops_access_and_a_recovered_payment_restores_it(app, state, admin, play):
    c = await play_app(app, state, admin)
    await buy(c, play)
    on_play(play).mock(return_value=purchase(c, "SUBSCRIPTION_STATE_ON_HOLD", days=-2))
    assert (await notify(c, sub_note(5))).json()["outcome"] == "on hold"
    await state.billing.grant_due_credits()  # the sweep expires it
    assert (await me(c))["subscription"] is None

    on_play(play).mock(return_value=purchase(c, days=30, ack="ACKNOWLEDGEMENT_STATE_ACKNOWLEDGED"))
    assert (await notify(c, sub_note(1))).json()["outcome"] == "renewing"
    assert (await me(c))["subscription"]["status"] == "active"


async def test_an_upgrade_replaces_the_purchase_it_came_from(app, state, admin, play):
    c = await play_app(app, state, admin)
    await buy(c, play)
    url = f"/v1/admin/apps/{c.app_row.id}/plans"
    r = await admin.post(
        url, json={**YEARLY, "google_play_product_id": "restyle_pro", "google_play_base_plan_id": "yearly"}
    )
    assert r.status_code == 201
    r = await buy(c, play, token="tok-2", days=365, base_plan="yearly", linked="tok-1")
    assert r.json()["status"] == "active" and r.json()["plan"]["slug"] == "yearly"
    assert (await subscription(state, "tok-1")).status == "cancelled"
    assert (await me(c))["subscription"]["plan"]["slug"] == "yearly"


async def test_cancelling_a_play_subscription_cancels_it_at_google(app, state, admin, play):
    c = await play_app(app, state, admin)
    await buy(c, play)
    cancel = play.post(f"{play.api}/purchases/subscriptions/restyle_pro/tokens/tok-1:cancel").mock(
        return_value=httpx.Response(204)
    )
    r = await c.post("/v1/app/subscriptions/current/cancel")
    assert r.status_code == 200 and r.json()["subscription"]["cancel_at_period_end"] is True
    assert cancel.called


async def test_deleting_the_account_stops_the_play_subscription(app, state, admin, play):
    c = await play_app(app, state, admin)
    await buy(c, play)
    cancel = play.post(f"{play.api}/purchases/subscriptions/restyle_pro/tokens/tok-1:cancel").mock(
        return_value=httpx.Response(204)
    )
    assert (await c.delete("/v1/app/me")).status_code in (200, 204)
    assert cancel.called


async def test_reconcile_extends_a_play_renewal_whose_notification_was_lost(app, state, admin, play):
    c = await play_app(app, state, admin)
    await buy(c, play, days=0.5)
    on_play(play).mock(return_value=purchase(c, days=30, ack="ACKNOWLEDGEMENT_STATE_ACKNOWLEDGED"))
    result = await state.payments.reconcile()
    assert result.subscriptions_renewed == 1
    assert (await subscription(state)).current_period_end > datetime.now(UTC) + timedelta(days=29)


# ---- Razorpay through Play's billing choice screen -------------------------------------------------------


def report_route(play, status=200):
    return play.post(f"{play.api}/externalTransactions").mock(
        return_value=httpx.Response(status, json={} if status < 400 else {"error": {"message": "boom"}})
    )


async def test_razorpay_bought_through_the_choice_screen_is_reported_to_google(
    app,
    state,
    admin,
    play,
    autorev,  # noqa: F811
):
    c = await play_app(app, state, admin, razorpay=True)
    reports = report_route(play)
    order = await checkout(c, autorev, play_external_transaction_token="ext-token-1")
    assert (
        await webhook(
            c, "subscription.activated", {"state": "ACTIVE", "subscription_validity_end_date": paid_until()}
        )
    ).status_code == 200
    assert (await me(c))["subscription"]["provider"] == "razorpay"

    assert reports.call_count == 1
    first = reports.calls[0].request
    body = json.loads(first.content)
    pre, tax = split_tax(19900, 18)
    assert body["originalPreTaxAmount"] == {"priceMicros": str(pre * 10_000), "currency": "INR"}
    assert body["originalTaxAmount"] == {"priceMicros": str(tax * 10_000), "currency": "INR"}
    assert body["recurringTransaction"] == {
        "externalTransactionToken": "ext-token-1",
        "externalSubscription": {"subscriptionType": "RECURRING"},
    }
    assert body["userTaxAddress"] == {"regionCode": "IN"}
    first_id = first.url.params["externalTransactionId"]

    # a renewal points at the first payment; the same renewal seen twice is reported once
    for _ in range(2):
        await webhook(
            c, "subscription.next_payment_updated", {"subscription_validity_end_date": paid_until(66)}
        )
    assert reports.call_count == 2
    renewal = json.loads(reports.calls[1].request.content)["recurringTransaction"]
    assert renewal == {
        "initialExternalTransactionId": first_id,
        "externalSubscription": {"subscriptionType": "RECURRING"},
    }
    async with state.db() as s:
        rows = (await s.scalars(select(PlayExternalTransaction))).all()
        assert {r.status for r in rows} == {"reported"} and len(rows) == 2
        assert (
            await s.get(PaymentOrder, uuid.UUID(order["id"]))
        ).play_external_transaction_token == "ext-token-1"


async def test_a_web_razorpay_purchase_is_not_reported(app, state, admin, play, autorev):  # noqa: F811
    c = await play_app(app, state, admin, razorpay=True)
    reports = report_route(play)
    await checkout(c, autorev)
    await webhook(
        c, "subscription.activated", {"state": "ACTIVE", "subscription_validity_end_date": paid_until()}
    )
    assert not reports.called


async def test_a_failed_report_is_retried_by_reconcile(app, state, admin, play, autorev):  # noqa: F811
    c = await play_app(app, state, admin, razorpay=True)
    report_route(play, 503)
    await checkout(c, autorev, play_external_transaction_token="ext-token-1")
    await webhook(
        c, "subscription.activated", {"state": "ACTIVE", "subscription_validity_end_date": paid_until()}
    )
    async with state.db() as s:
        t = await s.scalar(select(PlayExternalTransaction))
    assert t.status == "pending" and t.attempts == 1

    report_route(play, 409)  # the earlier attempt did land after all
    await state.payments.reconcile()
    async with state.db() as s:
        t = await s.scalar(select(PlayExternalTransaction))
    assert t.status == "reported"


def test_tax_is_split_out_of_tax_inclusive_prices():
    assert split_tax(19900, 18) == (16864, 3036)
    assert split_tax(0, 18) == (0, 0)
