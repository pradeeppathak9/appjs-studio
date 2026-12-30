"""Admin per-app end-user summary endpoint (/v1/admin/apps/{app_id}/summary)."""

from __future__ import annotations

import uuid
from datetime import UTC, datetime, timedelta, timezone

from studio.db.tables import AppUser, CreditTopUp, Job, PaymentOrder, Plan, Subscription
from tests.conftest import app_client, member

IST = timezone(timedelta(hours=5, minutes=30))


async def test_summary_auth_and_validation(app, state, admin):
    c = await app_client(app, state, slug="sum-auth")
    editor = await member(app, state, c.app_row, "editor", ("ed-sum@example.com", "Ed", "editor-password-1"))

    # Non-admin rejected
    r = await editor.get(f"/v1/admin/apps/{c.app_row.id}/summary")
    assert r.status_code == 403

    # Unknown app -> 404
    r = await admin.get(f"/v1/admin/apps/{uuid.uuid4()}/summary")
    assert r.status_code == 404

    # Invalid date range -> 422
    r = await admin.get(
        f"/v1/admin/apps/{c.app_row.id}/summary",
        params={"start_date": "2026-12-30", "end_date": "2026-12-20"},
    )
    assert r.status_code == 422

    # Empty app returns all zeros and INR
    r = await admin.get(f"/v1/admin/apps/{c.app_row.id}/summary")
    assert r.status_code == 200, r.text
    body = r.json()
    assert body["currency"] == "INR"
    assert body["users_all_time"] == 0
    assert body["signups_total"] == 0
    assert body["trials_started"] == 0
    assert body["subscriptions_total"] == 0
    assert body["jobs_total"] == 0


async def test_summary_counts_trials_conversions_cancellations_and_date_window(app, state, admin):
    c = await app_client(app, state, slug="sum-metrics")
    app_id = c.app_row.id

    in_window = datetime(2026, 12, 29, 14, 0, tzinfo=IST)
    outside_window = datetime(2026, 12, 20, 14, 0, tzinfo=IST)

    plan_id = uuid.uuid4()
    u_trial_active = uuid.uuid4()
    u_trial_cancelling = uuid.uuid4()
    u_trial_cancelled = uuid.uuid4()
    u_trial_expired = uuid.uuid4()
    u_trial_converted = uuid.uuid4()
    u_direct_paid = uuid.uuid4()
    u_manual = uuid.uuid4()
    u_free_only = uuid.uuid4()
    u_deleted = uuid.uuid4()
    u_old = uuid.uuid4()

    async with state.db.begin() as s:
        s.add(
            Plan(
                id=plan_id,
                app_id=app_id,
                slug="monthly",
                name="Monthly",
                price_minor=49900,
                currency="INR",
                billing_period="month",
                credits_per_month=100,
                trial_enabled=True,
                trial_days=2,
                trial_credits=10,
                trial_price_minor=900,
            )
        )
        await s.flush()

        # Users created inside window (7 google, 1 phone, 1 deleted) + 1 outside window
        users = [
            AppUser(
                id=u_trial_active,
                app_id=app_id,
                google_sub="g1",
                email="u1@example.com",
                created_at=in_window,
                last_seen_at=in_window,
            ),
            AppUser(
                id=u_trial_cancelling,
                app_id=app_id,
                google_sub="g2",
                email="u2@example.com",
                created_at=in_window,
                last_seen_at=in_window,
            ),
            AppUser(
                id=u_trial_cancelled,
                app_id=app_id,
                google_sub="g3",
                email="u3@example.com",
                created_at=in_window,
                last_seen_at=outside_window,
            ),
            AppUser(
                id=u_trial_expired,
                app_id=app_id,
                google_sub="g4",
                email="u4@example.com",
                created_at=in_window,
                last_seen_at=in_window,
            ),
            AppUser(
                id=u_trial_converted,
                app_id=app_id,
                google_sub="g5",
                email="u5@example.com",
                created_at=in_window,
                last_seen_at=in_window,
            ),
            AppUser(
                id=u_direct_paid,
                app_id=app_id,
                google_sub="g6",
                email="u6@example.com",
                created_at=in_window,
                last_seen_at=in_window,
            ),
            AppUser(
                id=u_manual,
                app_id=app_id,
                google_sub="g7",
                email="u7@example.com",
                created_at=in_window,
                last_seen_at=in_window,
            ),
            AppUser(
                id=u_free_only,
                app_id=app_id,
                phone="+919876543210",
                created_at=in_window,
                last_seen_at=in_window,
            ),
            AppUser(
                id=u_deleted,
                app_id=app_id,
                created_at=in_window,
                deleted_at=in_window,
            ),
            AppUser(
                id=u_old,
                app_id=app_id,
                google_sub="g-old",
                email="old@example.com",
                created_at=outside_window,
                last_seen_at=outside_window,
            ),
        ]
        s.add_all(users)
        await s.flush()

        # Subscriptions covering every trial & paid lifecycle bucket
        trial_end = in_window + timedelta(days=2)
        period_end = in_window + timedelta(days=30)
        subs = [
            # Active trial
            Subscription(
                id=uuid.uuid4(),
                app_user_id=u_trial_active,
                plan_id=plan_id,
                status="active",
                provider="razorpay",
                current_period_start=in_window,
                current_period_end=trial_end,
                is_trial=True,
                trial_ends_at=trial_end,
                cancel_at_period_end=False,
                created_at=in_window,
            ),
            # Trial cancelling (still active until period end)
            Subscription(
                id=uuid.uuid4(),
                app_user_id=u_trial_cancelling,
                plan_id=plan_id,
                status="active",
                provider="razorpay",
                current_period_start=in_window,
                current_period_end=trial_end,
                is_trial=True,
                trial_ends_at=trial_end,
                cancel_at_period_end=True,
                created_at=in_window,
            ),
            # Trial cancelled immediately
            Subscription(
                id=uuid.uuid4(),
                app_user_id=u_trial_cancelled,
                plan_id=plan_id,
                status="cancelled",
                provider="razorpay",
                current_period_start=in_window,
                current_period_end=trial_end,
                is_trial=True,
                trial_ends_at=trial_end,
                created_at=in_window,
            ),
            # Trial expired without converting
            Subscription(
                id=uuid.uuid4(),
                app_user_id=u_trial_expired,
                plan_id=plan_id,
                status="expired",
                provider="razorpay",
                current_period_start=in_window,
                current_period_end=trial_end,
                is_trial=True,
                trial_ends_at=trial_end,
                created_at=in_window,
            ),
            # Trial converted to full paid plan
            Subscription(
                id=uuid.uuid4(),
                app_user_id=u_trial_converted,
                plan_id=plan_id,
                status="active",
                provider="razorpay",
                current_period_start=in_window,
                current_period_end=period_end,
                is_trial=True,
                trial_ends_at=None,
                created_at=in_window,
            ),
            # Direct paid (no trial)
            Subscription(
                id=uuid.uuid4(),
                app_user_id=u_direct_paid,
                plan_id=plan_id,
                status="active",
                provider="cashfree",
                current_period_start=in_window,
                current_period_end=period_end,
                is_trial=False,
                trial_ends_at=None,
                created_at=in_window,
            ),
            # Manual admin grant
            Subscription(
                id=uuid.uuid4(),
                app_user_id=u_manual,
                plan_id=plan_id,
                status="active",
                provider="manual",
                current_period_start=in_window,
                current_period_end=period_end,
                is_trial=False,
                trial_ends_at=None,
                created_at=in_window,
            ),
            # Older active paid sub outside window (counts in live snapshot, NOT in window)
            Subscription(
                id=uuid.uuid4(),
                app_user_id=u_old,
                plan_id=plan_id,
                status="active",
                provider="razorpay",
                current_period_start=outside_window,
                current_period_end=outside_window + timedelta(days=30),
                is_trial=False,
                trial_ends_at=None,
                created_at=outside_window,
            ),
        ]
        s.add_all(subs)

        # Payment orders (in window)
        s.add_all(
            [
                PaymentOrder(
                    id=uuid.uuid4(),
                    app_id=app_id,
                    app_user_id=u_trial_active,
                    plan_id=plan_id,
                    gateway="razorpay",
                    amount_minor=900,
                    currency="INR",
                    status="active",
                    created_at=in_window,
                ),
                PaymentOrder(
                    id=uuid.uuid4(),
                    app_id=app_id,
                    app_user_id=u_direct_paid,
                    plan_id=plan_id,
                    gateway="cashfree",
                    amount_minor=49900,
                    currency="INR",
                    status="active",
                    created_at=in_window,
                ),
                PaymentOrder(
                    id=uuid.uuid4(),
                    app_id=app_id,
                    app_user_id=u_free_only,
                    plan_id=plan_id,
                    gateway="razorpay",
                    amount_minor=900,
                    currency="INR",
                    status="failed",
                    created_at=in_window,
                ),
            ]
        )

        # Credit top-ups (in window)
        s.add_all(
            [
                CreditTopUp(
                    id=uuid.uuid4(),
                    app_id=app_id,
                    app_user_id=u_direct_paid,
                    gateway="razorpay",
                    credits=50,
                    amount_minor=19900,
                    currency="INR",
                    status="paid",
                    created_at=in_window,
                ),
                CreditTopUp(
                    id=uuid.uuid4(),
                    app_id=app_id,
                    app_user_id=u_free_only,
                    gateway="razorpay",
                    credits=20,
                    amount_minor=9900,
                    currency="INR",
                    status="cancelled",
                    created_at=in_window,
                ),
            ]
        )

        # Jobs: 2 succeeded end-user jobs, 1 failed end-user job, 1 console job (excluded)
        s.add_all(
            [
                Job(
                    id=uuid.uuid4(),
                    status="succeeded",
                    media_type="image",
                    provider="fake",
                    model="fake-img",
                    request={},
                    max_attempts=1,
                    app_id=app_id,
                    app_user_id=u_trial_active,
                    credits_charged=5,
                    created_at=in_window,
                ),
                Job(
                    id=uuid.uuid4(),
                    status="succeeded",
                    media_type="image",
                    provider="fake",
                    model="fake-img",
                    request={},
                    max_attempts=1,
                    app_id=app_id,
                    app_user_id=u_direct_paid,
                    credits_charged=10,
                    created_at=in_window,
                ),
                Job(
                    id=uuid.uuid4(),
                    status="failed",
                    media_type="image",
                    provider="fake",
                    model="fake-img",
                    request={},
                    max_attempts=1,
                    app_id=app_id,
                    app_user_id=u_trial_active,
                    credits_charged=5,
                    created_at=in_window,
                ),
                # Console job (app_user_id=None) must NOT be counted
                Job(
                    id=uuid.uuid4(),
                    status="succeeded",
                    media_type="image",
                    provider="fake",
                    model="fake-img",
                    request={},
                    max_attempts=1,
                    app_id=app_id,
                    app_user_id=None,
                    credits_charged=0,
                    created_at=in_window,
                ),
            ]
        )

    # Query strictly for 2026-12-29 IST
    r = await admin.get(
        f"/v1/admin/apps/{app_id}/summary",
        params={"start_date": "2026-12-29", "end_date": "2026-12-29"},
    )
    assert r.status_code == 200, r.text
    d = r.json()

    assert d["currency"] == "INR"
    assert d["users_all_time"] == 9  # 8 in window + 1 old (deleted excluded)
    assert d["signups_total"] == 8
    assert d["signups_by_method"] == {"google": 7, "phone": 1}
    assert d["users_active_in_window"] == 7  # u_trial_cancelled last seen outside window
    assert d["users_deleted_in_window"] == 1
    assert d["signups_converted_to_trial"] == 5
    assert d["signups_converted_to_paid"] == 2  # u_trial_converted + u_direct_paid (manual excluded)

    assert d["trials_started"] == 5
    assert d["trials_active"] == 1
    assert d["trials_cancelling"] == 1
    assert d["trials_cancelled"] == 1
    assert d["trials_expired"] == 1
    assert d["trials_converted"] == 1
    assert d["subscriptions_total"] == 7
    assert d["subscriptions_by_state"] == {
        "active_trial": 1,
        "trial_cancelling": 1,
        "trial_cancelled": 1,
        "trial_expired": 1,
        "converted_paid": 1,
        "direct_paid": 1,
        "manual": 1,
    }

    # Live all-time snapshot includes u_old's active paid subscription
    assert d["live_trials_active"] == 1
    assert d["live_trials_cancelling"] == 1
    assert d["live_paid_active"] == 4  # converted + direct + manual + u_old
    assert d["live_cancelled_total"] == 2  # trial_cancelled + trial_expired

    # Checkouts & top-ups
    assert d["checkouts_total"] == 3
    assert d["checkouts_by_status"] == {"active": 2, "failed": 1}
    assert d["checkouts_value_by_status_minor"] == {"active": 50800, "failed": 900}
    assert d["checkout_revenue_minor"] == 50800

    assert d["topups_total"] == 2
    assert d["topups_paid_count"] == 1
    assert d["topups_revenue_minor"] == 19900
    assert d["topups_credits_sold"] == 50
    assert d["topups_by_status"] == {"paid": 1, "cancelled": 1}
    assert d["topups_value_by_status_minor"] == {"paid": 19900, "cancelled": 9900}

    # End-user generations (console job excluded; failed job credits excluded from credits_spent)
    assert d["jobs_total"] == 3
    assert d["jobs_by_status"] == {"succeeded": 2, "failed": 1}
    assert d["jobs_unique_users"] == 2
    assert d["credits_spent"] == 15

    # Check a window with no activity still keeps live totals
    r_empty = await admin.get(
        f"/v1/admin/apps/{app_id}/summary",
        params={"start_date": "2026-12-30", "end_date": "2026-12-30"},
    )
    assert r_empty.status_code == 200
    d_empty = r_empty.json()
    assert d_empty["signups_total"] == 0
    assert d_empty["trials_started"] == 0
    assert d_empty["users_all_time"] == 9
    assert d_empty["live_paid_active"] == 4
    assert datetime.now(UTC) is not None
