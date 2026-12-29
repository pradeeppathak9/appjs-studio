"""End-to-end tests for Cashfree ON_DEMAND subscriptions, one-time payments, billing sweeps,
webhook HMAC verification, and dashboard endpoints against throwaway `autorev_test` Postgres.
"""
import base64
import hashlib
import hmac
import json
from datetime import datetime, timedelta, timezone

import pytest

from app import cashfree_billing as billing
from app.api_handler.cashfree import CashfreeAPIHandler, CashfreeException, paise_to_rupees, rupees_to_paise
from app.auth import create_access_token, hash_password
from app.models import (
    App,
    AppUser,
    CashfreeApp,
    CashfreePayment,
    CashfreeSubscription,
    CashfreeTransaction,
    User,
)
from tests.conftest import API_KEY

CF_APP_ID = "app_cf_test"
CF_API_KEY = "c" * 32
CF_CLIENT_ID = "CF_TEST_CLIENT_ID"
CF_CLIENT_SECRET = "CF_TEST_CLIENT_SECRET"
CF_WEBHOOK_SECRET = "CF_TEST_WH_SECRET"
CF_AUTH = {"Authorization": f"Bearer {CF_API_KEY}"}
CF_BASE = f"/api/v1/{CF_APP_ID}/cashfree"


class FakeCashfree:
    def __init__(self):
        self.calls: list[tuple[str, str, dict | None]] = []
        self.routes: dict[str, object] = {}

    def __call__(self, handler, method, path, **kwargs):
        self.calls.append((method, path, kwargs.get("json")))
        key = f"{method} {path}"
        if key not in self.routes:
            raise AssertionError(f"unexpected Cashfree call: {key}")
        resp = self.routes[key]
        if isinstance(resp, Exception):
            raise resp
        return resp(kwargs.get("json")) if callable(resp) else resp

    def sent(self, method, path):
        return [body for m, p, body in self.calls if m == method and p == path]


@pytest.fixture
def cf_app(db):
    app = App(
        id=CF_APP_ID,
        slug="mirra-ai",
        name="Mirra AI",
        api_key=CF_API_KEY,
        cashfree_enabled=True,
        enabled=True,
    )
    detail = CashfreeApp(
        app_id=CF_APP_ID,
        cashfree_client_id=CF_CLIENT_ID,
        cashfree_client_secret=CF_CLIENT_SECRET,
        cashfree_webhook_secret=CF_WEBHOOK_SECRET,
        cashfree_environment="SANDBOX",
    )
    db.add(app)
    db.add(detail)
    db.commit()
    return app


@pytest.fixture
def cf(monkeypatch):
    fake = FakeCashfree()
    monkeypatch.setattr(CashfreeAPIHandler, "_request", lambda self, method, path, **kw: fake(self, method, path, **kw))
    return fake


def send_cf_webhook(client, payload: dict, *, secret: str = CF_WEBHOOK_SECRET, timestamp: str = "1735490000000"):
    body = json.dumps(payload).encode("utf-8")
    digest = hmac.new(secret.encode("utf-8"), timestamp.encode("utf-8") + body, hashlib.sha256).digest()
    sig = base64.b64encode(digest).decode("utf-8")
    return client.post(
        f"{CF_BASE}/webhook",
        content=body,
        headers={
            "Content-Type": "application/json",
            "x-webhook-timestamp": timestamp,
            "x-webhook-signature": sig,
        },
    )


def test_paise_rupees_conversion():
    assert paise_to_rupees(49900) == 499.0
    assert paise_to_rupees(900) == 9.0
    assert paise_to_rupees(4950) == 49.5
    assert rupees_to_paise(499.0) == 49900
    assert rupees_to_paise("49.50") == 4950
    assert rupees_to_paise(9) == 900


def test_setup_status_and_webhook_activation(client, db, cf_app, cf):
    cf.routes["POST /subscriptions"] = lambda body: {
        "cf_subscription_id": "cf_sub_1001",
        "subscription_id": body["subscription_id"],
        "subscription_session_id": "sub_session_abc",
        "subscription_status": "INITIALIZED",
    }

    r = client.post(
        f"{CF_BASE}/setup",
        headers=CF_AUTH,
        json={
            "name": "Asha Rao",
            "email": "asha@example.com",
            "phone_number": "9876543210",
            "amount": 49900,
            "max_amount": 49900,
            "frequency": "MONTHLY",
            "method": "upi",
            "first_amount": 900,
            "trial_days": 2,
            "external_ref": "studio:ord-1",
            "notes": {"app": "mirra-ai", "plan": "monthly"},
        },
    )
    assert r.status_code == 200, r.text
    out = r.json()
    assert out["environment"] == "SANDBOX"
    assert out["subscription_session_id"] == "sub_session_abc"
    assert out["amount"] == 900

    # Verify rupees conversion sent to Cashfree
    sent = cf.sent("POST", "/subscriptions")[0]
    assert sent["plan_details"]["plan_type"] == "ON_DEMAND"
    assert sent["plan_details"]["plan_max_amount"] == 499.0
    assert sent["authorization_details"]["authorization_amount"] == 9.0
    assert sent["authorization_details"]["authorization_amount_refund"] is False
    assert sent["authorization_details"]["payment_methods"] == ["upi"]

    sub_id = out["subscription_id"]

    # Reject bad webhook signature
    bad = send_cf_webhook(client, {"type": "SUBSCRIPTION_STATUS_CHANGED", "data": {}}, secret="wrong")
    assert bad.status_code == 401

    # Valid SUBSCRIPTION_STATUS_CHANGED webhook activates the subscription
    ok = send_cf_webhook(
        client,
        {
            "type": "SUBSCRIPTION_STATUS_CHANGED",
            "data": {
                "subscription_details": {
                    "cf_subscription_id": "cf_sub_1001",
                    "subscription_id": sub_id,
                    "subscription_status": "ACTIVE",
                },
                "authorization_details": {
                    "authorization_status": "SUCCESS",
                    "authorization_amount": 9.0,
                    "auth_reference": "AUTH_REF_99",
                },
            },
        },
    )
    assert ok.status_code == 200

    st = client.get(f"{CF_BASE}/status/{sub_id}", headers=CF_AUTH)
    assert st.status_code == 200
    body = st.json()
    assert body["gateway"] == "cashfree"
    assert body["state"] == "ACTIVE"
    assert body["next_payment_date"] is not None
    assert body["subscription_validity_end_date"] is not None

    sub = db.get(CashfreeSubscription, sub_id)
    assert sub.first_payment_amount == 900
    assert sub.first_payment_id == "AUTH_REF_99"


def test_collect_due_precheck_cancel_and_retry_halt(db, cf_app, cf):
    now = datetime(2026, 12, 29, 10, 0, tzinfo=timezone.utc)
    due_ms = billing.date_to_epoch_ms(billing.today_ist(now))

    # Sub 1: cancelled remotely in UPI app -> pre-collect catches it without raising a charge
    sub_cancelled = CashfreeSubscription(
        id="cfsub_cancelled",
        app_id=CF_APP_ID,
        phone_number="9876543211",
        name="User One",
        email="u1@example.com",
        amount=49900,
        max_amount=49900,
        frequency="MONTHLY",
        state="ACTIVE",
        cf_subscription_id="cf_1",
        next_payment_date=due_ms,
        created_at=now - timedelta(days=30),
    )
    # Sub 2: active mandate -> raises charge in rupees
    sub_active = CashfreeSubscription(
        id="cfsub_active",
        app_id=CF_APP_ID,
        phone_number="9876543212",
        name="User Two",
        email="u2@example.com",
        amount=49900,
        max_amount=49900,
        frequency="MONTHLY",
        state="ACTIVE",
        cf_subscription_id="cf_2",
        next_payment_date=due_ms,
        created_at=now - timedelta(days=30),
    )
    db.add_all([sub_cancelled, sub_active])
    db.commit()

    cf.routes["GET /subscriptions/cfsub_cancelled"] = {"subscription_status": "CUSTOMER_CANCELLED"}
    cf.routes["GET /subscriptions/cfsub_active"] = {"subscription_status": "ACTIVE"}
    cf.routes["POST /subscriptions/pay"] = lambda body: {
        "cf_payment_id": "99887766",
        "payment_id": body["payment_id"],
        "payment_status": "INITIALIZED",
    }

    handler = CashfreeAPIHandler(CF_CLIENT_ID, CF_CLIENT_SECRET, "SANDBOX")
    counts = billing.collect_due(db, handler, CF_APP_ID, now=now)
    assert counts["cancelled"] == 1
    assert counts["collect"] == 1

    db.refresh(sub_cancelled)
    assert sub_cancelled.state == "CANCELLED"
    sent_pay = cf.sent("POST", "/subscriptions/pay")
    assert len(sent_pay) == 1
    assert sent_pay[0]["subscription_id"] == "cfsub_active"
    assert sent_pay[0]["payment_amount"] == 499.0
    assert sent_pay[0]["payment_type"] == "CHARGE"

    # Reconcile settles the INITIATED charge after RECONCILE_AFTER
    txn = db.query(CashfreeTransaction).filter_by(subscription_id="cfsub_active").one()
    cf.routes[f"GET /subscriptions/cfsub_active/payments/{txn.id}"] = {
        "cf_payment_id": "99887766",
        "payment_status": "SUCCESS",
    }
    rec = billing.reconcile(db, handler, CF_APP_ID, now=now + timedelta(hours=7))
    assert rec["settled"] == 1
    db.refresh(sub_active)
    assert sub_active.total_payments == 1
    assert sub_active.next_payment_date > due_ms


def test_one_time_payment_and_expire(client, db, cf_app, cf):
    cf.routes["POST /orders"] = lambda body: {
        "cf_order_id": "cf_ord_55",
        "order_id": body["order_id"],
        "payment_session_id": "session_pay_xyz",
        "order_status": "ACTIVE",
    }
    r = client.post(
        f"{CF_BASE}/payments",
        headers=CF_AUTH,
        json={
            "name": "Asha Rao",
            "email": "asha@example.com",
            "phone_number": "9876543210",
            "amount": 10000,
            "external_ref": "studio-topup:t-1",
        },
    )
    assert r.status_code == 200, r.text
    out = r.json()
    assert out["payment_session_id"] == "session_pay_xyz"
    assert out["amount"] == 10000
    assert cf.sent("POST", "/orders")[0]["order_amount"] == 100.0

    pay_id = out["payment_id"]
    wh = send_cf_webhook(
        client,
        {
            "type": "PAYMENT_SUCCESS_WEBHOOK",
            "data": {
                "order": {"order_id": pay_id, "order_amount": 100.0},
                "payment": {"cf_payment_id": "cf_p_777", "payment_status": "SUCCESS"},
            },
        },
    )
    assert wh.status_code == 200

    st = client.get(f"{CF_BASE}/payments/{pay_id}", headers=CF_AUTH)
    assert st.status_code == 200
    assert st.json()["state"] == "PAID"
    assert st.json()["cf_payment_id"] == "cf_p_777"


def test_revoke_and_dashboard_summary(client, db, cf_app, cf):
    admin = User(email="admin@example.com", hashed_password=hash_password("supersecret123"), full_name="Admin", is_admin=True)
    db.add(admin)
    db.flush()
    db.add(AppUser(user_id=admin.id, app_id=CF_APP_ID))
    db.add(
        CashfreeSubscription(
            id="cfsub_dash_1",
            app_id=CF_APP_ID,
            phone_number="9876543210",
            name="Asha",
            email="asha@example.com",
            amount=49900,
            max_amount=49900,
            frequency="MONTHLY",
            state="ACTIVE",
            cf_subscription_id="cf_sub_dash",
            first_payment_id="auth_1",
            first_payment_amount=900,
            first_paid_at=datetime.now(timezone.utc),
            trail_days=2,
            next_payment_date=billing.date_to_epoch_ms(billing.today_ist() + timedelta(days=2)),
        )
    )
    db.commit()

    token = create_access_token(data={"sub": str(admin.id)})
    dash_auth = {"Authorization": f"Bearer {token}"}

    # Integration /config advertises cashfree ready
    cfg = client.get(f"/api/v1/{CF_APP_ID}/config", headers=CF_AUTH)
    assert cfg.status_code == 200
    assert cfg.json()["gateways"]["cashfree"] == {"environment": "SANDBOX", "ready": True}

    # Dashboard summary + lists
    summ = client.get(f"/api/apps/{CF_APP_ID}/cashfree-summary", headers=dash_auth)
    assert summ.status_code == 200
    assert summ.json()["setup_revenue_collected_paise"] == 900
    assert summ.json()["subscriptions_by_state"]["ACTIVE"] == 1

    subs = client.get(f"/api/apps/{CF_APP_ID}/cashfree-subscriptions", headers=dash_auth)
    assert subs.status_code == 200 and len(subs.json()) == 1

    # Revoke
    cf.routes["POST /subscriptions/cfsub_dash_1/manage"] = {"subscription_status": "CANCELLED"}
    rev = client.post(f"{CF_BASE}/revoke/cfsub_dash_1", headers=CF_AUTH)
    assert rev.status_code == 200
    assert rev.json()["state"] == "CANCELLED"


def test_compute_schedule_dt_cutoff_and_npci_windows():
    ist = billing.IST
    cases = [
        # (now_ist, expected_ist)
        (datetime(2026, 12, 29, 8, 25, 0, tzinfo=ist), datetime(2026, 12, 30, 9, 25, 0, tzinfo=ist)),
        (datetime(2026, 12, 29, 9, 25, 0, tzinfo=ist), datetime(2026, 12, 30, 13, 30, 0, tzinfo=ist)),
        (datetime(2026, 12, 29, 15, 25, 0, tzinfo=ist), datetime(2026, 12, 30, 16, 25, 0, tzinfo=ist)),
        (datetime(2026, 12, 29, 16, 25, 0, tzinfo=ist), datetime(2026, 12, 30, 21, 45, 0, tzinfo=ist)),
        (datetime(2026, 12, 29, 20, 25, 0, tzinfo=ist), datetime(2026, 12, 30, 21, 45, 0, tzinfo=ist)),
        (datetime(2026, 12, 29, 20, 50, 0, tzinfo=ist), datetime(2026, 12, 31, 9, 0, 0, tzinfo=ist)),
        (datetime(2026, 12, 29, 21, 25, 0, tzinfo=ist), datetime(2026, 12, 31, 9, 0, 0, tzinfo=ist)),
        (datetime(2026, 12, 29, 23, 25, 0, tzinfo=ist), datetime(2026, 12, 31, 9, 0, 0, tzinfo=ist)),
    ]
    for now_ist, expected in cases:
        got = billing.compute_schedule_dt(now_ist.astimezone(timezone.utc))
        assert got == expected, f"now={now_ist.isoformat()} got={got.isoformat()} expected={expected.isoformat()}"
        assert (got - now_ist) >= timedelta(hours=25)
