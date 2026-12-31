from datetime import date, datetime, timedelta, timezone

from app import razorpay_billing as billing
from app.models import RazorpaySubscription, RazorpayTransaction
from tests.conftest import APP_ID, AUTH, BASE, send_webhook

SETUP = {
    "name": "Jane Doe", "email": "jane@example.com", "phone_number": "9876543210",
    "amount": 9900, "max_amount": 49900, "frequency": "MONTHLY", "method": "upi",
}


def ms(d: date) -> int:
    return int(datetime(d.year, d.month, d.day, tzinfo=timezone.utc).timestamp() * 1000)


def set_up(client, rzp, **overrides):
    rzp.routes["POST /customers"] = {"id": "cust_1"}
    rzp.routes["POST /orders"] = {"id": "order_auth", "amount": 9900, "currency": "INR"}
    r = client.post(f"{BASE}/setup", json={**SETUP, **overrides}, headers=AUTH)
    assert r.status_code == 200, r.text
    return r.json()["subscription_id"]


def active_sub(db, client, rzp, *, due: date, token="token_new"):
    sub_id = set_up(client, rzp)
    sub = db.get(RazorpaySubscription, sub_id)
    sub.state, sub.razorpay_token_id, sub.next_payment_date = "ACTIVE", token, ms(due)
    db.commit()
    return sub_id


# ── setup ─────────────────────────────────────────────────────────────────────

def test_upi_setup_sends_token_frequency(client, rzp):
    set_up(client, rzp)
    order = rzp.sent("POST", "/orders")[0]
    assert order["method"] == "upi"
    assert order["token"]["frequency"] == "monthly"
    assert order["token"]["max_amount"] == 49900


def test_on_demand_maps_to_as_presented(client, rzp):
    set_up(client, rzp, frequency="ON_DEMAND")
    assert rzp.sent("POST", "/orders")[0]["token"]["frequency"] == "as_presented"


def test_setup_requires_email_and_amount_within_max(client, rzp):
    no_email = {k: v for k, v in SETUP.items() if k != "email"}
    assert client.post(f"{BASE}/setup", json=no_email, headers=AUTH).status_code == 422
    r = client.post(f"{BASE}/setup", json={**SETUP, "amount": 50000}, headers=AUTH)
    assert r.status_code == 400 and "max_amount" in r.json()["detail"]
    assert rzp.calls == []  # rejected before touching Razorpay


LABELS = {"app": "restyle-ai", "app_name": "Restyle AI", "plan": "monthly"}


def test_setup_notes_label_the_customer_and_order_and_keep_our_ids(client, rzp):
    sub_id = set_up(client, rzp, notes=LABELS)
    customer = rzp.sent("POST", "/customers")[0]
    order = rzp.sent("POST", "/orders")[0]
    for body in (customer, order):
        assert body["notes"] == {**LABELS, "app_id": APP_ID, "subscription_id": sub_id}


def test_setup_without_notes_sends_only_our_ids(client, rzp):
    sub_id = set_up(client, rzp)
    assert rzp.sent("POST", "/orders")[0]["notes"] == {"app_id": APP_ID, "subscription_id": sub_id}


def test_setup_refuses_bad_notes_before_razorpay(client, rzp):
    for notes in (
        {"app_id": "other"},  # reserved: autorev's own ids can't be relabelled
        {f"k{i}": "v" for i in range(13)},
        {"app": "x" * 257},
        {"": "v"},
    ):
        r = client.post(f"{BASE}/setup", json={**SETUP, "notes": notes}, headers=AUTH)
        assert r.status_code == 422, notes
    assert rzp.calls == []


# ── paid trial ────────────────────────────────────────────────────────────────

TRIAL = {**SETUP, "amount": 49900, "max_amount": 49900, "first_amount": 4900, "trial_days": 7}


def test_paid_trial_authorises_the_trial_price_and_collects_the_plan_price_after_the_trial(db, client, rzp):
    sub_id = set_up(client, rzp, **{k: TRIAL[k] for k in ("amount", "max_amount", "first_amount", "trial_days")})
    order = rzp.sent("POST", "/orders")[0]
    assert order["amount"] == 4900 and order["token"]["max_amount"] == 49900
    assert order["token"]["frequency"] == "as_presented"
    sub = db.get(RazorpaySubscription, sub_id)
    assert (sub.amount, sub.trail_days, sub.frequency) == (49900, 7, "MONTHLY")
    sub.created_at = NOW
    db.commit()
    rzp.routes["GET /orders/order_auth"] = {"id": "order_auth", "status": "paid"}
    rzp.routes["GET /orders/order_auth/payments"] = {"items": [{"id": "pay_t", "status": "captured", "token_id": "token_new"}]}
    assert client.get(f"{BASE}/status/{sub_id}", headers=AUTH).json()["state"] == "ACTIVE"
    db.refresh(sub)
    assert sub.next_payment_date == ms(TODAY + timedelta(days=7))  # the trial, not a month
    # nothing is collected until 22 hours before the trial ends, so "cancel at least a day
    # before" holds (it used to start at midnight, up to 48 hours before); then the plan's price is
    charge_routes(rzp)
    for wait in (timedelta(days=5), timedelta(days=5, hours=20), timedelta(days=6), timedelta(days=6, hours=1)):
        assert billing.collect_due(db, handler(), APP_ID, now=NOW + wait)["collect"] == 0, wait
    assert billing.collect_due(db, handler(), APP_ID, now=NOW + timedelta(days=6, hours=2))["collect"] == 1
    assert billing.collect_due(db, handler(), APP_ID, now=NOW + timedelta(days=6, hours=3))["wait"] == 1
    assert rzp.sent("POST", "/payments/create/recurring")[0]["amount"] == 49900
    txn = db.query(RazorpayTransaction).filter_by(subscription_id=sub_id).one()
    assert txn.amount == 49900 and txn.payment_due_date == ms(TODAY + timedelta(days=7))


def test_the_trial_is_counted_from_its_payment_and_only_delays_the_first_renewal(db, client, rzp):
    sub_id = active_sub(db, client, rzp, due=TODAY + timedelta(days=1))
    sub = db.get(RazorpaySubscription, sub_id)
    # set up 7 days ago, but paid 5 hours later: the trial runs from the payment
    sub.trail_days, sub.created_at = 7, NOW - timedelta(days=6, hours=6)
    sub.first_paid_at = NOW - timedelta(days=6, hours=1)
    db.commit()
    charge_routes(rzp)
    assert collect(db)["skip"] == 1
    assert billing.collect_due(db, handler(), APP_ID, now=NOW + timedelta(hours=1))["collect"] == 1
    # a failed first charge is retried on the usual schedule, and later cycles start a day ahead
    txn = db.query(RazorpayTransaction).one()
    billing.apply_failure(txn)
    db.commit()
    assert billing.collect_due(db, handler(), APP_ID, now=NOW + timedelta(hours=26))["collect"] == 1
    db.query(RazorpayTransaction).delete()
    sub.total_payments, sub.first_paid_at = 1, NOW
    db.commit()
    assert collect(db)["collect"] == 1


def test_paid_trial_cancelled_in_the_trial_is_never_charged(db, client, rzp):
    sub_id = set_up(client, rzp, **{k: TRIAL[k] for k in ("amount", "max_amount", "first_amount", "trial_days")})
    sub = db.get(RazorpaySubscription, sub_id)
    sub.state, sub.razorpay_token_id, sub.next_payment_date = "ACTIVE", "token_new", ms(TODAY + timedelta(days=7))
    db.commit()
    rzp.routes["PUT /customers/cust_1/tokens/token_new/cancel"] = {"id": "token_new", "status": "cancelled"}
    assert client.post(f"{BASE}/revoke/{sub_id}", headers=AUTH).status_code == 200
    status = client.get(f"{BASE}/9876543210/status", headers=AUTH).json()
    assert status["subscription_validity_end_date"] == (TODAY + timedelta(days=7)).isoformat()
    charge_routes(rzp)
    assert billing.collect_due(db, handler(), APP_ID, now=NOW + timedelta(days=6))["collect"] == 0
    assert rzp.sent("POST", "/payments/create/recurring") == []


def test_revoking_a_card_deletes_its_token_and_stops_charges(db, client, rzp):
    sub_id = set_up(client, rzp, method="card", **{k: TRIAL[k] for k in ("amount", "max_amount", "first_amount", "trial_days")})
    sub = db.get(RazorpaySubscription, sub_id)
    sub.state, sub.razorpay_token_id, sub.next_payment_date = "ACTIVE", "token_new", ms(TODAY + timedelta(days=7))
    db.commit()
    rzp.routes["DELETE /customers/cust_1/tokens/token_new"] = {"deleted": True}
    assert client.post(f"{BASE}/revoke/{sub_id}", headers=AUTH).json()["state"] == "CANCELLED"
    assert len(rzp.sent("DELETE", "/customers/cust_1/tokens/token_new")) == 1
    db.expire_all()
    charge_routes(rzp)
    assert billing.collect_due(db, handler(), APP_ID, now=NOW + timedelta(days=6))["collect"] == 0


def test_paid_trial_setup_is_checked_before_razorpay(client, rzp):
    for extra in (
        {"first_amount": 60000, "trial_days": 7},  # above max_amount
        {"first_amount": 4900},  # a first amount only makes sense with a trial
    ):
        r = client.post(f"{BASE}/setup", json={**SETUP, "amount": 49900, "max_amount": 49900, **extra}, headers=AUTH)
        assert r.status_code == 400, extra
    r = client.post(f"{BASE}/setup", json={**TRIAL, "first_amount": 50}, headers=AUTH)
    assert r.status_code == 422  # Razorpay's minimum is Rs 1
    assert rzp.calls == []


# ── activation picks this order's token ───────────────────────────────────────

def test_status_activates_with_the_authorisation_payments_token(db, client, rzp):
    sub_id = set_up(client, rzp)
    rzp.routes["GET /orders/order_auth"] = {"id": "order_auth", "status": "paid"}
    rzp.routes["GET /orders/order_auth/payments"] = {"items": [
        {"id": "pay_a", "status": "failed", "token_id": None},
        {"id": "pay_b", "status": "captured", "token_id": "token_new"},
    ]}
    r = client.get(f"{BASE}/status/{sub_id}", headers=AUTH)
    assert r.json()["state"] == "ACTIVE"
    assert r.json()["razorpay_token_id"] == "token_new"
    # the customer's token list (which may hold older tokens) was not needed
    assert rzp.sent("GET", "/customers/cust_1/tokens") == []
    assert db.get(RazorpaySubscription, sub_id).next_payment_date is not None


def test_status_falls_back_to_the_newest_token(client, rzp):
    sub_id = set_up(client, rzp)
    rzp.routes["GET /orders/order_auth"] = {"status": "paid"}
    rzp.routes["GET /orders/order_auth/payments"] = {"items": []}
    rzp.routes["GET /customers/cust_1/tokens"] = {"items": [
        {"id": "token_old", "created_at": 1_600_000_000},
        {"id": "token_new", "created_at": 1_700_000_000},
    ]}
    assert client.get(f"{BASE}/status/{sub_id}", headers=AUTH).json()["razorpay_token_id"] == "token_new"


# ── webhook ───────────────────────────────────────────────────────────────────

def test_webhook_checks_the_signature(client, db):
    assert send_webhook(client, {"event": "noop", "payload": {}}).status_code == 200
    assert send_webhook(client, {"event": "noop", "payload": {}}, secret="wrong").status_code == 401


def test_order_paid_activates_with_the_payments_token(db, client, rzp):
    sub_id = set_up(client, rzp)
    r = send_webhook(client, {"event": "order.paid", "payload": {
        "payment": {"entity": {"id": "pay_1", "order_id": "order_auth", "token_id": "token_new"}},
    }})
    assert r.status_code == 200
    sub = db.get(RazorpaySubscription, sub_id)
    db.refresh(sub)
    assert (sub.state, sub.razorpay_token_id) == ("ACTIVE", "token_new")


def test_token_events(db, client, rzp):
    sub_id = set_up(client, rzp)
    # confirmed before we knew the token: matched by customer, then activated
    send_webhook(client, {"event": "token.confirmed", "payload": {"token": {"entity": {"id": "token_new", "customer_id": "cust_1"}}}})
    sub = db.get(RazorpaySubscription, sub_id)
    db.refresh(sub)
    assert (sub.state, sub.razorpay_token_id) == ("ACTIVE", "token_new")
    send_webhook(client, {"event": "token.cancelled", "payload": {"token": {"entity": {"id": "token_new", "customer_id": "cust_1"}}}})
    db.refresh(sub)
    assert sub.state == "CANCELLED"
    assert billing.next_action(db, sub, datetime.now(timezone.utc)) == "skip"


# ── collecting (AutoRev's worker, not the caller) ─────────────────────────────

def test_caller_collection_endpoints_are_withdrawn(db, client, rzp):
    sub_id = active_sub(db, client, rzp, due=date.today())
    assert client.post(f"{BASE}/notify-redemption/{sub_id}", headers=AUTH).status_code == 410
    assert client.post(f"{BASE}/execute-redemption/x", headers=AUTH).status_code == 410


NOW = datetime(2026, 11, 5, 4, 0, tzinfo=timezone.utc)  # 09:30 IST, 5 Nov
TODAY = date(2026, 11, 5)


def handler():
    from app.api_handler.razorpay import RazorpayAPIHandler
    return RazorpayAPIHandler("k", "s")


def charge_routes(rzp, order="order_charge", pay="pay_charge", token="token_new"):
    rzp.routes[f"GET /customers/cust_1/tokens/{token}"] = {
        "id": token,
        "recurring_details": {"status": "confirmed"},
    }
    rzp.routes["POST /orders"] = {"id": order}
    rzp.routes["POST /payments/create/recurring"] = {"razorpay_payment_id": pay}


def age(db, txn_id, hours):
    txn = db.get(RazorpayTransaction, txn_id)
    txn.created_at = NOW - timedelta(hours=hours)
    db.commit()


def collect(db, now=None):
    return billing.collect_due(db, handler(), APP_ID, now=now or NOW)


def test_collects_a_day_ahead_and_only_once(db, client, rzp):
    due_tomorrow = active_sub(db, client, rzp, due=TODAY + timedelta(days=1))
    later = active_sub(db, client, rzp, due=TODAY + timedelta(days=3))
    charge_routes(rzp)
    counts = collect(db)
    assert counts["collect"] == 1
    txn = db.query(RazorpayTransaction).filter_by(subscription_id=due_tomorrow).one()
    assert txn.state == "INITIATED" and txn.razorpay_payment_id == "pay_charge"
    assert txn.payment_due_date == ms(TODAY + timedelta(days=1))
    assert rzp.sent("POST", "/orders")[-1]["payment_capture"] is True
    charge = rzp.sent("POST", "/payments/create/recurring")[0]
    assert (charge["email"], charge["contact"], charge["token"]) == ("jane@example.com", "+919876543210", "token_new")
    assert charge["notes"]["subscription_id"] == due_tomorrow and "txn_id" in charge["notes"]
    assert db.query(RazorpayTransaction).filter_by(subscription_id=later).count() == 0
    # the next hourly run waits for the one in flight
    assert collect(db)["wait"] == 1
    assert len(rzp.sent("POST", "/payments/create/recurring")) == 1


def test_capture_settles_and_moves_the_cycle_from_the_due_date(db, client, rzp):
    due = TODAY + timedelta(days=1)
    sub_id = active_sub(db, client, rzp, due=due)
    charge_routes(rzp)
    collect(db)
    captured = {"event": "payment.captured", "payload": {"payment": {"entity": {"id": "pay_charge", "order_id": "order_charge"}}}}
    send_webhook(client, captured)
    send_webhook(client, captured)  # redelivered: applied once
    sub = db.get(RazorpaySubscription, sub_id)
    db.refresh(sub)
    assert sub.total_payments == 1 and sub.last_payment_status == "SUCCESS"
    assert sub.next_payment_date == ms(date(2026, 12, 6))  # one month after 6 Nov, not after 5 Nov
    status = client.get(f"{BASE}/9876543210/status", headers=AUTH).json()
    assert status["next_payment_date"] == "2026-12-06"
    assert status["subscription_validity_end_date"] == "2026-12-12"  # plus the 6-day grace
    # paid: nothing more to collect this cycle
    assert collect(db)["collect"] == 0


def test_retries_daily_then_halts(db, client, rzp):
    sub_id = active_sub(db, client, rzp, due=TODAY)
    rzp.routes["GET /customers/cust_1/tokens/token_new"] = {"id": "token_new", "recurring_details": {"status": "confirmed"}}
    rzp.routes["POST /orders"] = {"id": "order_charge"}
    rzp.routes["POST /payments/create/recurring"] = {"razorpay_payment_id": "pay_charge"}
    for attempt in range(3):
        assert collect(db)["collect"] == 1, attempt
        txn = db.query(RazorpayTransaction).filter_by(subscription_id=sub_id).order_by(RazorpayTransaction.created_at.desc()).first()
        billing.apply_failure(txn)
        db.commit()
        if attempt < 2:
            assert collect(db)["wait"] == 1  # not again within 24 hours
            age(db, txn.id, 25 + attempt)
    # the third failure ends the cycle at once: no waiting for a fourth attempt
    assert collect(db)["halt"] == 1
    sub = db.get(RazorpaySubscription, sub_id)
    db.refresh(sub)
    assert sub.state == "HALTED"
    # paid up to the due date that was never collected, without the grace
    assert billing.validity_end_date(sub) == TODAY.isoformat()


def test_charge_rejected_by_razorpay_is_a_failed_attempt(db, client, rzp):
    from app.api_handler.razorpay import RazorpayException
    sub_id = active_sub(db, client, rzp, due=TODAY)
    rzp.routes["GET /customers/cust_1/tokens/token_new"] = {"id": "token_new", "recurring_details": {"status": "confirmed"}}
    rzp.routes["POST /orders"] = {"id": "order_charge"}
    rzp.routes["POST /payments/create/recurring"] = RazorpayException("token not confirmed")
    collect(db)
    txn = db.query(RazorpayTransaction).filter_by(subscription_id=sub_id).one()
    assert txn.state == "FAILED" and txn.response_payload["stage"] == "charge"
    sub = db.get(RazorpaySubscription, sub_id)
    db.refresh(sub)
    assert sub.last_payment_status == "FAILED" and sub.state == "ACTIVE"  # retried tomorrow


def test_reconcile_settles_what_the_webhook_missed(db, client, rzp):
    captured_sub = active_sub(db, client, rzp, due=TODAY)
    charge_routes(rzp)
    collect(db)
    captured = db.query(RazorpayTransaction).filter_by(subscription_id=captured_sub).one()
    age(db, captured.id, 7)
    rzp.routes["GET /payments/pay_charge"] = {"id": "pay_charge", "status": "captured"}

    # a charge order the worker created but died before charging
    abandoned = RazorpayTransaction(id="abandoned", subscription_id=captured_sub, amount=9900, state="NOTIFIED",
                                    razorpay_order_id="order_lost", payment_due_date=ms(TODAY))
    db.add(abandoned)
    db.commit()
    age(db, "abandoned", 2)
    rzp.routes["GET /orders/order_lost/payments"] = {"items": []}

    counts = billing.reconcile(db, handler(), APP_ID, now=NOW)
    assert counts == {"success": 1, "failed": 1, "pending": 0}
    db.refresh(captured)
    assert captured.state == "SUCCESS"
    assert db.get(RazorpayTransaction, "abandoned").state == "FAILED"


def test_user_status_prefers_the_collecting_subscription(db, client, rzp):
    active_id = active_sub(db, client, rzp, due=TODAY + timedelta(days=10))
    set_up(client, rzp)  # a newer one, still awaiting authorisation
    status = client.get(f"{BASE}/9876543210/status", headers=AUTH).json()
    assert status["subscription_id"] == active_id and status["state"] == "ACTIVE"
    assert status["subscription_validity_end_date"] == (TODAY + timedelta(days=16)).isoformat()


# ── revoke ────────────────────────────────────────────────────────────────────

def test_revoke_cancels_the_token(db, client, rzp):
    sub_id = active_sub(db, client, rzp, due=date.today())
    rzp.routes["PUT /customers/cust_1/tokens/token_new/cancel"] = {"id": "token_new", "status": "cancelled"}
    r = client.post(f"{BASE}/revoke/{sub_id}", headers=AUTH)
    assert r.json() == {"subscription_id": sub_id, "external_ref": None, "state": "CANCELLED"}
    assert client.post(f"{BASE}/revoke/{sub_id}", headers=AUTH).status_code == 409


def test_workers_skip_without_redis_or_queries_when_gateway_disabled(db, monkeypatch):
    import os
    import sys

    workers_dir = os.path.abspath(os.path.join(os.path.dirname(__file__), "../../workers"))
    if workers_dir not in sys.path:
        sys.path.insert(0, workers_dir)

    import phone_worker_helper as ph
    import razorpay_worker_helper as rh
    from app.models import App

    # Disable Razorpay on the seeded test app; PhonePe is already disabled.
    app = db.get(App, APP_ID)
    app.razorpay_enabled = False
    db.commit()

    # If any worker touches Redis locks or runs a subscription scan, fail immediately.
    def no_lock(key, ttl):
        raise AssertionError(f"unexpected Redis lock acquired when gateway is disabled: {key}")

    monkeypatch.setattr(ph, "_single_flight", no_lock)
    monkeypatch.setattr(rh, "_single_flight", no_lock)
    monkeypatch.setattr(ph, "_is_non_peak_hour", lambda: True)

    for fn in (
        ph._sync_subscription_state,
        ph._sync_paused_state,
        ph._notify_redemption_for_due_subscriptions,
        ph._sync_redemption_txn_state,
        ph._sync_scheduled_transactions,
        ph._revoke_duplicate_active_subscriptions,
        ph._advance_payment_dates,
        ph._ensure_scheduled_transactions,
        ph._sync_total_payments,
        ph._archive_failed_subscriptions,
        rh._collect_razorpay_due,
        rh._reconcile_razorpay,
    ):
        fn()


def test_charges_carry_the_setup_notes(db, client, rzp):
    sub_id = set_up(client, rzp, notes=LABELS)
    sub = db.get(RazorpaySubscription, sub_id)
    sub.state, sub.razorpay_token_id, sub.next_payment_date = "ACTIVE", "token_new", ms(TODAY + timedelta(days=1))
    db.commit()
    charge_routes(rzp)
    collect(db)
    txn = db.query(RazorpayTransaction).filter_by(subscription_id=sub_id).one()
    ours = {"app_id": APP_ID, "subscription_id": sub_id, "txn_id": txn.id}
    assert rzp.sent("POST", "/orders")[-1]["notes"] == {**LABELS, **ours}
    assert rzp.sent("POST", "/payments/create/recurring")[0]["notes"] == {**LABELS, **ours}


# ── pre-collection token status check ─────────────────────────────────────────

def test_collect_due_cancels_when_token_is_cancelled_at_razorpay(db, client, rzp):
    sub_id = active_sub(db, client, rzp, due=TODAY)
    rzp.routes["GET /customers/cust_1/tokens/token_new"] = {
        "id": "token_new",
        "recurring_details": {"status": "cancelled"},
    }
    rzp.calls.clear()
    counts = collect(db)
    assert counts["cancelled"] == 1 and counts["collect"] == 0
    sub = db.get(RazorpaySubscription, sub_id)
    db.refresh(sub)
    assert sub.state == "CANCELLED"
    assert rzp.sent("POST", "/orders") == []
    assert rzp.sent("POST", "/payments/create/recurring") == []
    assert db.query(RazorpayTransaction).filter_by(subscription_id=sub_id).count() == 0


def test_collect_due_cancels_when_token_is_404_at_razorpay(db, client, rzp):
    from app.api_handler.razorpay import RazorpayException
    sub_id = active_sub(db, client, rzp, due=TODAY)
    rzp.routes["GET /customers/cust_1/tokens/token_new"] = RazorpayException("not found", status_code=404)
    rzp.calls.clear()
    counts = collect(db)
    assert counts["cancelled"] == 1 and counts["collect"] == 0
    sub = db.get(RazorpaySubscription, sub_id)
    db.refresh(sub)
    assert sub.state == "CANCELLED"
    assert rzp.sent("POST", "/orders") == []
    assert rzp.sent("POST", "/payments/create/recurring") == []


def test_collect_due_waits_when_token_is_paused_at_razorpay(db, client, rzp):
    sub_id = active_sub(db, client, rzp, due=TODAY)
    rzp.routes["GET /customers/cust_1/tokens/token_new"] = {
        "id": "token_new",
        "recurring_details": {"status": "paused"},
    }
    rzp.calls.clear()
    counts = collect(db)
    assert counts["wait"] == 1 and counts["collect"] == 0 and counts["cancelled"] == 0
    sub = db.get(RazorpaySubscription, sub_id)
    db.refresh(sub)
    assert sub.state == "ACTIVE"
    assert rzp.sent("POST", "/orders") == []
    assert rzp.sent("POST", "/payments/create/recurring") == []


def test_paused_autopay_is_recorded_until_it_resumes(db, client, rzp):
    from app.auth import get_current_user
    from app.main import app as fastapi_app
    from app.models import AppUser, User

    user = User(email="a@example.com", hashed_password="x")
    db.add(user)
    db.flush()
    db.add(AppUser(app_id=APP_ID, user_id=user.id))
    sub_id = active_sub(db, client, rzp, due=TODAY)
    token = {"id": "token_new", "recurring_details": {"status": "paused"}}
    rzp.routes["GET /customers/cust_1/tokens/token_new"] = token
    collect(db)
    collect(db, NOW + timedelta(hours=1))
    sub = db.get(RazorpaySubscription, sub_id)
    db.refresh(sub)
    assert sub.state == "ACTIVE"
    assert sub.paused_at == NOW  # the first time it was seen, not the latest

    fastapi_app.dependency_overrides[get_current_user] = lambda: user
    try:
        url = f"/api/apps/{APP_ID}/razorpay-subscriptions"

        def listed(state):
            return [s["id"] for s in client.get(url, params={"state": state}).json()]

        assert (listed("PAUSED"), listed("ACTIVE")) == ([sub_id], [])
        assert client.get(f"{url}/state-counts").json() == {"PAUSED": 1}
        summary = client.get(f"/api/apps/{APP_ID}/razorpay-summary").json()
        assert summary["subscriptions_by_state"] == {"PAUSED": 1}
        assert client.get(f"{url}/{sub_id}").json()["paused_at"]

        # resumed by the customer: a refresh clears it, and nothing is charged by looking
        token["recurring_details"]["status"] = "confirmed"
        rzp.calls.clear()
        body = client.post(f"{url}/{sub_id}/refresh").json()
        assert body["subscription"]["paused_at"] is None
        assert rzp.sent("POST", "/orders") == []
        assert (listed("PAUSED"), listed("ACTIVE")) == ([], [sub_id])
    finally:
        fastapi_app.dependency_overrides.pop(get_current_user, None)


def test_pause_webhook_marks_and_confirmed_clears(db, client, rzp):
    sub_id = active_sub(db, client, rzp, due=TODAY + timedelta(days=20))
    sub = db.get(RazorpaySubscription, sub_id)

    def token_event(name, token_id="token_new"):
        entity = {"id": token_id, "customer_id": "cust_1"}
        r = send_webhook(client, {"event": name, "payload": {"token": {"entity": entity}}})
        assert r.status_code == 200
        db.refresh(sub)

    token_event("token.paused", "token_other")
    assert sub.paused_at is None
    token_event("token.paused")
    assert (sub.state, sub.paused_at is not None) == ("ACTIVE", True)
    token_event("token.confirmed")
    assert (sub.state, sub.paused_at) == ("ACTIVE", None)
    # a late or repeated pause can't bring a cancelled one back
    token_event("token.cancelled")
    token_event("token.paused")
    assert (sub.state, sub.paused_at) == ("CANCELLED", None)


def test_collect_due_charges_a_resumed_autopay(db, client, rzp):
    sub_id = active_sub(db, client, rzp, due=TODAY)
    sub = db.get(RazorpaySubscription, sub_id)
    sub.paused_at = NOW - timedelta(days=1)
    db.commit()
    rzp.routes["GET /customers/cust_1/tokens/token_new"] = {
        "id": "token_new",
        "recurring_details": {"status": "confirmed"},
    }
    rzp.routes["POST /orders"] = {"id": "order_charge"}
    rzp.routes["POST /payments/create/recurring"] = {"razorpay_payment_id": "pay_1"}
    assert collect(db)["collect"] == 1
    db.refresh(sub)
    assert sub.paused_at is None


def test_collect_due_waits_on_transient_token_lookup_error(db, client, rzp):
    from app.api_handler.razorpay import RazorpayException
    sub_id = active_sub(db, client, rzp, due=TODAY)
    rzp.routes["GET /customers/cust_1/tokens/token_new"] = RazorpayException("upstream error", status_code=502)
    rzp.calls.clear()
    counts = collect(db)
    assert counts["wait"] == 1 and counts["collect"] == 0 and counts["cancelled"] == 0
    sub = db.get(RazorpaySubscription, sub_id)
    db.refresh(sub)
    assert sub.state == "ACTIVE"
    assert rzp.sent("POST", "/orders") == []
    assert rzp.sent("POST", "/payments/create/recurring") == []
    assert db.query(RazorpayTransaction).filter_by(subscription_id=sub_id).count() == 0


def test_collect_due_only_checks_token_when_due(db, client, rzp):
    # Future subscription outside horizon: token endpoint is not even stubbed and must not be called.
    active_sub(db, client, rzp, due=TODAY + timedelta(days=5))
    # Trial subscription inside horizon but still before TRIAL_CHARGE_LEAD: skipped without token lookup.
    trial_sub_id = active_sub(db, client, rzp, due=TODAY + timedelta(days=1))
    trial_sub = db.get(RazorpaySubscription, trial_sub_id)
    trial_sub.trail_days = 7
    trial_sub.first_paid_at = NOW - timedelta(days=6)
    db.commit()
    rzp.calls.clear()
    counts = collect(db)
    assert counts["skip"] == 1 and counts["collect"] == 0
    assert rzp.sent("GET", "/customers/cust_1/tokens/token_new") == []


# ── manual live refresh ───────────────────────────────────────────────────────

def test_refresh_subscription_cancels_on_cancelled_token(db, client, rzp):
    sub_id = active_sub(db, client, rzp, due=TODAY + timedelta(days=2))
    sub = db.get(RazorpaySubscription, sub_id)
    rzp.routes["GET /customers/cust_1/tokens/token_new"] = {
        "id": "token_new",
        "recurring_details": {"status": "cancelled"},
    }
    updated, token_status = billing.refresh_subscription(db, handler(), sub)
    assert updated.state == "CANCELLED"
    assert token_status == "cancelled"


def test_refresh_subscription_keeps_active_on_paused_token(db, client, rzp):
    sub_id = active_sub(db, client, rzp, due=TODAY + timedelta(days=2))
    sub = db.get(RazorpaySubscription, sub_id)
    rzp.routes["GET /customers/cust_1/tokens/token_new"] = {
        "id": "token_new",
        "recurring_details": {"status": "paused"},
    }
    updated, token_status = billing.refresh_subscription(db, handler(), sub)
    assert updated.state == "ACTIVE"
    assert token_status == "paused"


def test_refresh_subscription_activates_paid_order_and_settles_inflight(db, client, rzp):
    sub_id = set_up(client, rzp)
    sub = db.get(RazorpaySubscription, sub_id)
    rzp.routes["GET /orders/order_auth"] = {"id": "order_auth", "status": "paid"}
    rzp.routes["GET /orders/order_auth/payments"] = {
        "items": [{"id": "pay_t", "status": "captured", "amount": 900, "token_id": "token_new"}]
    }
    rzp.routes["GET /customers/cust_1/tokens/token_new"] = {
        "id": "token_new",
        "recurring_details": {"status": "confirmed"},
    }
    updated, token_status = billing.refresh_subscription(db, handler(), sub)
    assert (updated.state, updated.razorpay_token_id, token_status) == ("ACTIVE", "token_new", "confirmed")
    assert updated.first_payment_id == "pay_t"

    # Now add an in-flight renewal transaction and refresh to settle it
    due_before = updated.next_payment_date
    txn = RazorpayTransaction(
        id="txn_inflight",
        subscription_id=sub_id,
        amount=updated.amount,
        state="INITIATED",
        razorpay_order_id="order_ren",
        razorpay_payment_id="pay_ren",
        payment_due_date=due_before,
    )
    db.add(txn)
    db.commit()
    rzp.routes["GET /payments/pay_ren"] = {"id": "pay_ren", "status": "captured"}
    updated, token_status = billing.refresh_subscription(db, handler(), updated)
    db.refresh(txn)
    assert txn.state == "SUCCESS"
    assert updated.total_payments == 1
    assert updated.next_payment_date > due_before
