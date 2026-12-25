"""What the authorisation payment collected (e.g. a trial's Rs 49) is kept and shown, and
keeping it never touches the renewal schedule."""
from datetime import datetime, timedelta, timezone

from app import razorpay_billing as billing
from app.api_handler.razorpay import RazorpayException
from app.auth import get_current_user
from app.main import app as fastapi_app
from app.models import AppUser, RazorpaySubscription, RazorpayTransaction, User
from tests.conftest import APP_ID, AUTH, BASE, send_webhook
from tests.test_razorpay import TODAY, handler, ms, set_up

TRIAL = {"amount": 49900, "max_amount": 49900, "first_amount": 4900, "trial_days": 7}
PAID_AT = datetime(2026, 11, 5, 4, 30, tzinfo=timezone.utc)
PAYMENT = {"id": "pay_t", "order_id": "order_auth", "status": "captured", "amount": 4900,
           "token_id": "token_new", "created_at": int(PAID_AT.timestamp())}


def event(name, **overrides):
    return {"event": name, "payload": {"payment": {"entity": {**PAYMENT, **overrides}}}}


def fresh(db, sub_id):
    db.expire_all()
    return db.get(RazorpaySubscription, sub_id)


def first_payment(sub):
    return sub.first_payment_amount, sub.first_payment_id, sub.first_paid_at


def test_a_status_check_keeps_the_captured_trial_payment(db, client, rzp):
    sub_id = set_up(client, rzp, **TRIAL)
    rzp.routes["GET /orders/order_auth"] = {"status": "paid"}
    rzp.routes["GET /orders/order_auth/payments"] = {"items": [
        {**PAYMENT, "id": "pay_failed", "status": "failed", "token_id": None}, PAYMENT]}
    client.get(f"{BASE}/status/{sub_id}", headers=AUTH)
    sub = fresh(db, sub_id)
    assert sub.state == "ACTIVE"
    assert first_payment(sub) == (4900, "pay_t", PAID_AT)
    assert sub.total_payments == 0  # renewals only


def test_webhooks_keep_it_once_captured_and_never_move_the_schedule(db, client, rzp):
    sub_id = set_up(client, rzp, **TRIAL)
    send_webhook(client, event("payment.authorized", status="authorized"))
    sub = fresh(db, sub_id)
    assert sub.state == "ACTIVE" and first_payment(sub) == (None, None, None)
    due = sub.next_payment_date
    for name in ("payment.captured", "order.paid", "payment.captured"):
        send_webhook(client, event(name))
        sub = fresh(db, sub_id)
        assert first_payment(sub) == (4900, "pay_t", PAID_AT)
        assert (sub.state, sub.next_payment_date, sub.total_payments, sub.last_payment_status) == ("ACTIVE", due, 0, None)
    assert db.query(RazorpayTransaction).count() == 0


def test_a_late_capture_does_not_revive_a_cancelled_subscription(db, client, rzp):
    sub_id = set_up(client, rzp, **TRIAL)
    sub = db.get(RazorpaySubscription, sub_id)
    sub.state = "CANCELLED"
    db.commit()
    send_webhook(client, event("payment.captured"))
    sub = fresh(db, sub_id)
    assert (sub.state, sub.razorpay_token_id) == ("CANCELLED", None)
    assert sub.first_payment_amount == 4900  # the money was still taken


def test_the_hourly_lookup_fills_in_older_subscriptions_and_only_those(db, client, rzp):
    now = datetime.now(timezone.utc)

    def add(sub_id, **kw):
        db.add(RazorpaySubscription(**{**dict(
            id=sub_id, app_id=APP_ID, phone_number="9876543210", name="J", amount=49900, frequency="MONTHLY",
            state="ACTIVE", razorpay_order_id=f"order_{sub_id}", razorpay_token_id="t", trail_days=7,
            next_payment_date=ms(TODAY), created_at=now), **kw}))

    add("old_trial")
    add("known", first_payment_id="pay_k", first_payment_amount=4900)
    add("unpaid", razorpay_token_id=None, state="AUTHORIZATION_PENDING")
    add("ancient", created_at=now - timedelta(days=91))
    add("down", created_at=now - timedelta(days=1))
    db.commit()
    rzp.routes["GET /orders/order_old_trial/payments"] = {"items": [PAYMENT]}
    rzp.routes["GET /orders/order_down/payments"] = RazorpayException("timeout")
    # any other lookup fails the test: FakeRazorpay refuses calls it has no route for
    assert billing.record_missing_first_payments(db, handler(), APP_ID) == {"recorded": 1, "missing": 0}
    sub = fresh(db, "old_trial")
    assert first_payment(sub) == (4900, "pay_t", PAID_AT)
    assert (sub.state, sub.next_payment_date, sub.total_payments) == ("ACTIVE", ms(TODAY), 0)
    del rzp.routes["GET /orders/order_old_trial/payments"]
    billing.record_missing_first_payments(db, handler(), APP_ID)  # not asked about again


def test_the_console_lists_first_payments_with_the_renewals(db, client, rzp):
    user = User(email="a@example.com", hashed_password="x")
    db.add(user)
    db.flush()
    db.add(AppUser(app_id=APP_ID, user_id=user.id))
    for sub_id, trail, at in (("s_trial", 7, 1), ("s_plain", 0, 3)):
        db.add(RazorpaySubscription(
            id=sub_id, app_id=APP_ID, phone_number="9876543210", name="J", amount=49900, frequency="MONTHLY",
            state="ACTIVE", trail_days=trail, first_payment_id=f"pay_{sub_id}", first_payment_amount=4900,
            first_paid_at=PAID_AT + timedelta(days=at)))
    db.flush()
    db.add(RazorpayTransaction(id="tx_1", subscription_id="s_trial", amount=49900, state="FAILED",
                               created_at=PAID_AT + timedelta(days=2)))
    db.commit()
    fastapi_app.dependency_overrides[get_current_user] = lambda: user
    try:
        def rows(path="razorpay-transactions", **params):
            r = client.get(f"/api/apps/{APP_ID}/{path}", params=params)
            assert r.status_code == 200, r.text
            return [(x["id"], x["kind"], x["amount"]) for x in r.json()]

        plain, renewal, trial = ("pay_s_plain", "FIRST", 4900), ("tx_1", "RENEWAL", 49900), ("pay_s_trial", "TRIAL", 4900)
        assert rows() == [plain, renewal, trial]
        assert rows(limit=1, offset=1) == [renewal]
        assert rows(state="SUCCESS") == [plain, trial]
        assert rows(state="FAILED") == [renewal]
        assert rows("razorpay-subscriptions/s_trial/transactions") == [renewal, trial]
        subs = client.get(f"/api/apps/{APP_ID}/razorpay-subscriptions").json()
        db.get(RazorpaySubscription, "s_trial").email = "Jane_D@example.com"
        db.commit()
        for search, found in (("jane_d", {"s_trial"}), ("76543", {"s_trial", "s_plain"}), ("jane%", set())):
            r = client.get(f"/api/apps/{APP_ID}/razorpay-subscriptions", params={"search": search})
            assert {s["id"] for s in r.json()} == found, search
        assert {s["first_payment_amount"] for s in subs} == {4900}
    finally:
        fastapi_app.dependency_overrides.clear()
