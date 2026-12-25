"""Checkouts nobody paid are closed after a day, and a payment that comes late still counts."""
from datetime import datetime, timedelta, timezone

import pytest

from app import razorpay_billing as billing
from app.api_handler.razorpay import RazorpayException
from app.auth import get_current_user
from app.main import app as fastapi_app
from app.models import AppUser, RazorpaySubscription, User
from tests.conftest import APP_ID, AUTH, BASE, send_webhook
from tests.test_razorpay import handler

PAID = {"id": "pay_1", "order_id": "order_s", "status": "captured", "amount": 4900, "token_id": "token_1",
        "created_at": 1_798_000_000}


def add(db, sub_id="s", *, hours=25, **kw):
    db.add(RazorpaySubscription(**{**dict(
        id=sub_id, app_id=APP_ID, phone_number="9876543210", name="J", email="j@example.com", amount=49900,
        frequency="MONTHLY", state="AUTHORIZATION_PENDING", razorpay_order_id=f"order_{sub_id}",
        razorpay_customer_id="cust_1", trail_days=7,
        created_at=datetime.now(timezone.utc) - timedelta(hours=hours)), **kw}))
    db.commit()


def order(rzp, sub_id, status, *payments):
    rzp.routes[f"GET /orders/order_{sub_id}"] = {"status": status}
    if status != "created":
        rzp.routes[f"GET /orders/order_{sub_id}/payments"] = {"items": list(payments)}


def state(db, sub_id="s"):
    db.expire_all()
    return db.get(RazorpaySubscription, sub_id).state


def sweep(db):
    return billing.expire_unpaid(db, handler(), APP_ID)


def test_only_old_unpaid_checkouts_expire(db, rzp):
    add(db, "opened")
    add(db, "failed")
    add(db, "no_order", razorpay_order_id=None, state="INITIATED")
    add(db, "today", hours=23)
    add(db, "active", state="ACTIVE", razorpay_token_id="t")
    add(db, "cancelled", state="CANCELLED")
    order(rzp, "opened", "created")
    order(rzp, "failed", "attempted", {"id": "p", "status": "failed", "token_id": "token_x"})
    # any other lookup fails the test: FakeRazorpay refuses calls it has no route for
    assert sweep(db) == {"expired": 3, "activated": 0, "waiting": 0}
    assert [state(db, s) for s in ("opened", "failed", "no_order")] == ["EXPIRED"] * 3
    assert [state(db, s) for s in ("today", "active", "cancelled")] == ["AUTHORIZATION_PENDING", "ACTIVE", "CANCELLED"]
    assert sweep(db) == {"expired": 0, "activated": 0, "waiting": 0}


def test_a_paid_one_is_activated_and_unclear_ones_wait(db, rzp):
    add(db, "s")
    add(db, "held")
    add(db, "down")
    order(rzp, "s", "paid", PAID)
    order(rzp, "held", "attempted", {"id": "p", "status": "authorized"})
    rzp.routes["GET /orders/order_down"] = RazorpayException("timeout")
    assert sweep(db) == {"expired": 0, "activated": 1, "waiting": 1}
    sub = db.get(RazorpaySubscription, "s")
    assert (state(db), sub.razorpay_token_id, sub.first_payment_amount) == ("ACTIVE", "token_1", 4900)
    assert state(db, "held") == state(db, "down") == "AUTHORIZATION_PENDING"


def test_a_webhook_that_lands_during_the_lookup_wins(db, rzp, monkeypatch):
    from app.database import SessionLocal

    add(db)

    def fetch(self, order_id):
        with SessionLocal() as other:  # the order looked unpaid; the webhook activates it right after
            other.get(RazorpaySubscription, "s").state = "ACTIVE"
            other.commit()
        return {"status": "created"}

    monkeypatch.setattr("app.api_handler.razorpay.RazorpayAPIHandler.fetch_order", fetch)
    assert sweep(db)["expired"] == 0
    assert state(db) == "ACTIVE"


@pytest.mark.parametrize("how", ["webhook", "status"])
def test_a_late_payment_activates_an_expired_checkout(db, client, rzp, how):
    add(db, state="EXPIRED")
    order(rzp, "s", "paid", PAID)
    if how == "webhook":
        send_webhook(client, {"event": "payment.failed", "payload": {"payment": {"entity": {**PAID, "status": "failed"}}}})
        assert state(db) == "EXPIRED"
        send_webhook(client, {"event": "payment.captured", "payload": {"payment": {"entity": PAID}}})
    else:
        client.get(f"{BASE}/status/s", headers=AUTH)
    assert state(db) == "ACTIVE"
    assert db.get(RazorpaySubscription, "s").first_payment_amount == 4900


def test_an_expired_signup_still_keeps_token_events_from_guessing(db, client, rzp):
    add(db, "old", state="EXPIRED")
    add(db, "new", hours=1)
    token = {"id": "token_1", "customer_id": "cust_1"}
    send_webhook(client, {"event": "token.confirmed", "payload": {"token": {"entity": token}}})
    assert (state(db, "old"), state(db, "new")) == ("EXPIRED", "AUTHORIZATION_PENDING")


def test_the_console_lists_expired_ones_only_when_asked(db, client):
    user = User(email="a@example.com", hashed_password="x")
    db.add(user)
    db.flush()
    db.add(AppUser(app_id=APP_ID, user_id=user.id))
    add(db, "gone", state="EXPIRED")
    add(db, "real", state="ACTIVE")
    fastapi_app.dependency_overrides[get_current_user] = lambda: user
    try:
        def ids(**params):
            return {s["id"] for s in client.get(f"/api/apps/{APP_ID}/razorpay-subscriptions", params=params).json()}

        assert ids() == {"real"}
        assert ids(state="EXPIRED") == {"gone"}
        assert ids(search="j@example") == {"gone", "real"}
    finally:
        fastapi_app.dependency_overrides.clear()
