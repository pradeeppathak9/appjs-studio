"""Tests for the Razorpay dashboard summary endpoint (/api/apps/{app_id}/razorpay-summary)."""
from datetime import datetime, timedelta, timezone

from app.auth import create_access_token, hash_password
from app.models import AppUser, RazorpayPayment, RazorpaySubscription, RazorpayTransaction, User
from tests.conftest import APP_ID

IST = timezone(timedelta(hours=5, minutes=30))


def _auth_headers(db):
    user = User(email="owner@example.com", password_hash=hash_password("secretpassword12"), full_name="Owner")
    db.add(user)
    db.flush()
    db.add(AppUser(app_id=APP_ID, user_id=user.id))
    db.commit()
    token = create_access_token({"sub": str(user.id), "email": user.email})
    return {"Authorization": f"Bearer {token}"}


def test_razorpay_summary_aggregates_window_and_all_time(client, db):
    headers = _auth_headers(db)

    day1 = datetime(2026, 12, 28, 14, 0, tzinfo=IST)
    day2 = datetime(2026, 12, 29, 10, 0, tzinfo=IST)
    due_day2_ms = int(datetime(2026, 12, 29, 18, 0, tzinfo=IST).timestamp() * 1000)
    due_day3_ms = int(datetime(2026, 12, 30, 18, 0, tzinfo=IST).timestamp() * 1000)

    db.add_all([
        RazorpaySubscription(
            id="sub_active_day1", app_id=APP_ID, phone_number="9876543210", name="A",
            amount=49900, frequency="MONTHLY", state="ACTIVE",
            first_payment_amount=900, first_payment_id="pay_setup_1", first_paid_at=day1,
            trail_days=2, next_payment_date=due_day2_ms, created_at=day1,
        ),
        RazorpaySubscription(
            id="sub_active_day2", app_id=APP_ID, phone_number="9876543211", name="B",
            amount=49900, frequency="MONTHLY", state="ACTIVE",
            first_payment_amount=900, first_payment_id="pay_setup_2", first_paid_at=day2,
            trail_days=2, next_payment_date=due_day3_ms, created_at=day2,
        ),
        RazorpaySubscription(
            id="sub_failed_day2", app_id=APP_ID, phone_number="9876543212", name="C",
            amount=49900, frequency="MONTHLY", state="FAILED", created_at=day2,
        ),
        RazorpaySubscription(
            id="sub_expired_day2", app_id=APP_ID, phone_number="9876543213", name="D",
            amount=49900, frequency="MONTHLY", state="EXPIRED", created_at=day2,
        ),
    ])
    db.flush()

    db.add_all([
        RazorpayTransaction(
            id="txn_ok_day2", subscription_id="sub_active_day1",
            amount=49900, state="SUCCESS", created_at=day2,
        ),
        RazorpayTransaction(
            id="txn_fail_day2", subscription_id="sub_active_day1",
            amount=49900, state="FAILED", created_at=day2,
        ),
        RazorpayPayment(
            id="topup_paid_day2", app_id=APP_ID, phone_number="9876543210", name="A",
            amount=10000, state="PAID", razorpay_order_id="order_topup_1",
            razorpay_payment_id="pay_topup_1", created_at=day2, paid_at=day2,
        ),
        RazorpayPayment(
            id="topup_pending_day2", app_id=APP_ID, phone_number="9876543211", name="B",
            amount=25000, state="PENDING", razorpay_order_id="order_topup_2",
            created_at=day2,
        ),
    ])
    db.commit()

    # Windowed to Dec 29 IST
    r = client.get(
        f"/api/apps/{APP_ID}/razorpay-summary",
        params={"start_date": "2026-12-29", "end_date": "2026-12-29"},
        headers=headers,
    )
    assert r.status_code == 200
    body = r.json()
    assert body["subscriptions_total"] == 3
    assert body["subscriptions_by_state"] == {"ACTIVE": 1, "FAILED": 1, "EXPIRED": 1}
    assert body["setup_count"] == 1
    assert body["setup_revenue_collected_paise"] == 900
    assert body["renewal_count"] == 1
    assert body["renewal_revenue_collected_paise"] == 49900
    assert body["transactions_total"] == 2
    assert body["transactions_by_state"] == {"SUCCESS": 1, "FAILED": 1}
    assert body["one_time_total"] == 2
    assert body["one_time_by_state"] == {"PAID": 1, "PENDING": 1}
    assert body["one_time_paid_count"] == 1
    assert body["one_time_revenue_collected_paise"] == 10000
    assert body["revenue_collected_paise"] == 900 + 49900 + 10000
    assert body["upcoming_renewals_count"] == 1
    assert body["upcoming_renewals_value_paise"] == 49900
    assert body["upcoming_renewals_all_count"] == 2
    assert body["upcoming_renewals_all_value_paise"] == 99800

    # All time (no bounds)
    r_all = client.get(f"/api/apps/{APP_ID}/razorpay-summary", headers=headers)
    assert r_all.status_code == 200
    all_body = r_all.json()
    assert all_body["subscriptions_total"] == 4
    assert all_body["setup_count"] == 2
    assert all_body["setup_revenue_collected_paise"] == 1800
    assert all_body["upcoming_renewals_count"] == 2
    assert all_body["upcoming_renewals_value_paise"] == 99800

    # Invalid window
    r_bad = client.get(
        f"/api/apps/{APP_ID}/razorpay-summary",
        params={"start_date": "2026-12-30", "end_date": "2026-12-29"},
        headers=headers,
    )
    assert r_bad.status_code == 400

    # State counts + date filtering on Razorpay Subscriptions & Payments
    r_sub_counts = client.get(
        f"/api/apps/{APP_ID}/razorpay-subscriptions/state-counts",
        params={"start_date": "2026-12-29", "end_date": "2026-12-29"},
        headers=headers,
    )
    assert r_sub_counts.status_code == 200
    assert r_sub_counts.json() == {"ACTIVE": 1, "FAILED": 1, "EXPIRED": 1}

    r_subs_day1 = client.get(
        f"/api/apps/{APP_ID}/razorpay-subscriptions",
        params={"start_date": "2026-12-28", "end_date": "2026-12-28"},
        headers=headers,
    )
    assert r_subs_day1.status_code == 200
    assert [s["id"] for s in r_subs_day1.json()] == ["sub_active_day1"]

    r_txn_counts = client.get(
        f"/api/apps/{APP_ID}/razorpay-transactions/state-counts",
        params={"start_date": "2026-12-29", "end_date": "2026-12-29"},
        headers=headers,
    )
    assert r_txn_counts.status_code == 200
    assert r_txn_counts.json() == {"SUCCESS": 2, "FAILED": 1, "PAID": 1, "PENDING": 1}

    r_txns_day1 = client.get(
        f"/api/apps/{APP_ID}/razorpay-transactions",
        params={"start_date": "2026-12-28", "end_date": "2026-12-28"},
        headers=headers,
    )
    assert r_txns_day1.status_code == 200
    assert [t["id"] for t in r_txns_day1.json()] == ["pay_setup_1"]
