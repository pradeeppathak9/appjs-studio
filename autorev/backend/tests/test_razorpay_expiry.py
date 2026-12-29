"""Unpaid checkouts expire after 1 hour, failed/timed-out attempts move to FAILED after 15 minutes,
and a late payment on an EXPIRED checkout still activates it."""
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


def add(db, sub_id="s", *, hours=2, minutes=0, **kw):
    db.add(RazorpaySubscription(**{**dict(
        id=sub_id, app_id=APP_ID, phone_number="9876543210", name="J", email="j@example.com", amount=49900,
        frequency="MONTHLY", state="AUTHORIZATION_PENDING", razorpay_order_id=f"order_{sub_id}",
        razorpay_customer_id="cust_1", trail_days=7,
        created_at=datetime.now(timezone.utc) - timedelta(hours=hours, minutes=minutes)), **kw}))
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
    add(db, "opened", hours=2)
    add(db, "no_order", hours=2, razorpay_order_id=None, state="INITIATED")
    add(db, "failed_old", hours=2)
    add(db, "failed_recent", hours=0, minutes=20)
    add(db, "fresh", hours=0, minutes=5)
    add(db, "still_open", hours=0, minutes=30)
    add(db, "fresh_no_order", hours=0, minutes=30, razorpay_order_id=None, state="INITIATED")
    add(db, "active", state="ACTIVE", razorpay_token_id="t")
    add(db, "cancelled", state="CANCELLED")
    order(rzp, "opened", "created")
    order(rzp, "still_open", "created")
    order(rzp, "failed_old", "attempted", {"id": "p1", "status": "failed", "token_id": "token_x"})
    order(rzp, "failed_recent", "attempted", {"id": "p2", "status": "failed"})
    # any other lookup (e.g. fresh, active, cancelled) fails: FakeRazorpay refuses unrouted calls
    assert sweep(db) == {"expired": 2, "failed": 2, "activated": 0, "waiting": 2}
    assert [state(db, s) for s in ("opened", "no_order")] == ["EXPIRED", "EXPIRED"]
    assert [state(db, s) for s in ("failed_old", "failed_recent")] == ["FAILED", "FAILED"]
    assert [state(db, s) for s in ("fresh", "still_open", "fresh_no_order", "active", "cancelled")] == [
        "AUTHORIZATION_PENDING", "AUTHORIZATION_PENDING", "INITIATED", "ACTIVE", "CANCELLED",
    ]
    assert sweep(db) == {"expired": 0, "failed": 0, "activated": 0, "waiting": 2}


def test_attempted_order_with_in_flight_payment_waits(db, rzp):
    add(db, "mixed", hours=0, minutes=20)
    order(rzp, "mixed", "attempted", {"id": "p1", "status": "failed"}, {"id": "p2", "status": "authorized"})
    assert sweep(db) == {"expired": 0, "failed": 0, "activated": 0, "waiting": 1}
    assert state(db, "mixed") == "AUTHORIZATION_PENDING"


def test_a_paid_one_is_activated_and_unclear_ones_wait(db, rzp):
    add(db, "s")
    add(db, "held")
    add(db, "down")
    order(rzp, "s", "paid", PAID)
    order(rzp, "held", "attempted", {"id": "p", "status": "authorized"})
    rzp.routes["GET /orders/order_down"] = RazorpayException("timeout")
    assert sweep(db) == {"expired": 0, "failed": 0, "activated": 1, "waiting": 1}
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


@pytest.mark.parametrize("given_up", ["EXPIRED", "FAILED"])
@pytest.mark.parametrize("how", ["webhook", "status"])
def test_a_late_payment_activates_a_given_up_checkout(db, client, rzp, how, given_up):
    add(db, state=given_up)
    order(rzp, "s", "paid", PAID)
    if how == "webhook":
        send_webhook(client, {"event": "payment.failed", "payload": {"payment": {"entity": {**PAID, "status": "failed"}}}})
        assert state(db) == given_up
        send_webhook(client, {"event": "payment.captured", "payload": {"payment": {"entity": PAID}}})
    else:
        client.get(f"{BASE}/status/s", headers=AUTH)
    assert state(db) == "ACTIVE"
    assert db.get(RazorpaySubscription, "s").first_payment_amount == 4900


def test_a_rejected_mandate_stays_failed(db, client, rzp):
    add(db)
    token = {"id": PAID["token_id"], "customer_id": "cust_1"}
    send_webhook(client, {"event": "token.rejected", "payload": {"token": {"entity": token}}})
    send_webhook(client, {"event": "payment.captured", "payload": {"payment": {"entity": PAID}}})
    assert state(db) == "FAILED"
    assert client.post(f"{BASE}/revoke/s", headers=AUTH).status_code == 409


def test_a_failed_checkout_can_be_closed_for_good(db, client, rzp):
    add(db, state="FAILED")
    assert client.post(f"{BASE}/revoke/s", headers=AUTH).status_code == 200
    send_webhook(client, {"event": "payment.captured", "payload": {"payment": {"entity": PAID}}})
    assert state(db) == "CANCELLED"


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
