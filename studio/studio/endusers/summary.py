"""Per-app admin summary: end-user signups, trial funnel, subscriptions, checkouts, top-ups and
generations over an IST calendar-date window, plus live all-time subscription counts."""

from __future__ import annotations

from datetime import date, datetime, timedelta, timezone
from uuid import UUID

from sqlalchemy import and_, case, exists, func, select
from sqlalchemy.ext.asyncio import AsyncSession, async_sessionmaker

from studio.api.schemas import AppSummaryOut
from studio.db.tables import AppUser, CreditTopUp, Job, PaymentOrder, Plan, Subscription

IST = timezone(timedelta(hours=5, minutes=30))


def _window_bounds(start_date: date | None, end_date: date | None) -> tuple[datetime | None, datetime | None]:
    start_dt = datetime(start_date.year, start_date.month, start_date.day, tzinfo=IST) if start_date else None
    end_dt = (
        datetime(end_date.year, end_date.month, end_date.day, tzinfo=IST) + timedelta(days=1)
        if end_date
        else None
    )
    return start_dt, end_dt


def _date_filters(col, start_dt: datetime | None, end_dt: datetime | None) -> list:
    clauses = []
    if start_dt is not None:
        clauses.append(col >= start_dt)
    if end_dt is not None:
        clauses.append(col < end_dt)
    return clauses


def _classify_subscription(
    *, is_trial: bool, trial_ends_at: datetime | None, status: str, cancel_at_period_end: bool, provider: str
) -> str:
    if is_trial and trial_ends_at is None:
        return "converted_paid"
    if is_trial and trial_ends_at is not None:
        if status == "active":
            return "trial_cancelling" if cancel_at_period_end else "active_trial"
        if status == "cancelled":
            return "trial_cancelled"
        return "trial_expired"
    if provider == "manual":
        return "manual"
    return "direct_paid"


async def app_summary(
    db: async_sessionmaker[AsyncSession],
    app_id: UUID,
    start_date: date | None = None,
    end_date: date | None = None,
) -> AppSummaryOut:
    start_dt, end_dt = _window_bounds(start_date, end_date)

    async with db() as s:
        # Currency: prefer an active plan's currency, else any payment order/topup, else INR.
        currency = (
            await s.scalar(
                select(Plan.currency).where(Plan.app_id == app_id).order_by(Plan.position).limit(1)
            )
            or await s.scalar(
                select(PaymentOrder.currency)
                .where(PaymentOrder.app_id == app_id)
                .order_by(PaymentOrder.created_at.desc())
                .limit(1)
            )
            or await s.scalar(
                select(CreditTopUp.currency)
                .where(CreditTopUp.app_id == app_id)
                .order_by(CreditTopUp.created_at.desc())
                .limit(1)
            )
            or "INR"
        )

        # ---- Users & signups -------------------------------------------------------------------
        users_all_time = (
            await s.scalar(select(func.count()).where(AppUser.app_id == app_id, AppUser.deleted_at.is_(None)))
            or 0
        )

        signup_where = [
            AppUser.app_id == app_id,
            AppUser.deleted_at.is_(None),
            *_date_filters(AppUser.created_at, start_dt, end_dt),
        ]
        method_col = case((AppUser.google_sub.is_not(None), "google"), else_="phone")
        method_rows = (
            await s.execute(select(method_col, func.count()).where(*signup_where).group_by(method_col))
        ).all()
        signups_by_method = {m: int(c) for m, c in method_rows if c}
        signups_total = sum(signups_by_method.values())

        users_active_in_window = (
            await s.scalar(
                select(func.count()).where(
                    AppUser.app_id == app_id,
                    AppUser.deleted_at.is_(None),
                    AppUser.last_seen_at.is_not(None),
                    *_date_filters(AppUser.last_seen_at, start_dt, end_dt),
                )
            )
            or 0
        )

        users_deleted_in_window = (
            await s.scalar(
                select(func.count()).where(
                    AppUser.app_id == app_id,
                    AppUser.deleted_at.is_not(None),
                    *_date_filters(AppUser.deleted_at, start_dt, end_dt),
                )
            )
            or 0
        )

        # Cohort conversion for users who signed up in this window
        has_trial_sub = exists(
            select(1).where(Subscription.app_user_id == AppUser.id, Subscription.is_trial.is_(True))
        )
        has_paid_sub = exists(
            select(1).where(
                Subscription.app_user_id == AppUser.id,
                Subscription.provider != "manual",
                Subscription.trial_ends_at.is_(None),
            )
        )
        signups_converted_to_trial = (
            await s.scalar(select(func.count()).where(*signup_where, has_trial_sub)) or 0
        )
        signups_converted_to_paid = (
            await s.scalar(select(func.count()).where(*signup_where, has_paid_sub)) or 0
        )

        # ---- Trials & subscriptions created in window ------------------------------------------
        sub_rows = (
            await s.execute(
                select(
                    Subscription.is_trial,
                    Subscription.trial_ends_at,
                    Subscription.status,
                    Subscription.cancel_at_period_end,
                    Subscription.provider,
                )
                .join(AppUser, AppUser.id == Subscription.app_user_id)
                .where(
                    AppUser.app_id == app_id,
                    *_date_filters(Subscription.created_at, start_dt, end_dt),
                )
            )
        ).all()

        subscriptions_by_state: dict[str, int] = {}
        trials_started = 0
        trials_active = 0
        trials_cancelling = 0
        trials_cancelled = 0
        trials_expired = 0
        trials_converted = 0
        for is_trial, trial_ends_at, status, cancel_at_period_end, provider in sub_rows:
            bucket = _classify_subscription(
                is_trial=bool(is_trial),
                trial_ends_at=trial_ends_at,
                status=status,
                cancel_at_period_end=bool(cancel_at_period_end),
                provider=provider,
            )
            subscriptions_by_state[bucket] = subscriptions_by_state.get(bucket, 0) + 1
            if is_trial:
                trials_started += 1
                if bucket == "active_trial":
                    trials_active += 1
                elif bucket == "trial_cancelling":
                    trials_cancelling += 1
                elif bucket == "trial_cancelled":
                    trials_cancelled += 1
                elif bucket == "trial_expired":
                    trials_expired += 1
                elif bucket == "converted_paid":
                    trials_converted += 1

        # ---- Live all-time subscription snapshot -----------------------------------------------
        live_rows = (
            await s.execute(
                select(
                    Subscription.status,
                    Subscription.trial_ends_at,
                    Subscription.cancel_at_period_end,
                )
                .join(AppUser, AppUser.id == Subscription.app_user_id)
                .where(AppUser.app_id == app_id)
            )
        ).all()

        live_trials_active = 0
        live_trials_cancelling = 0
        live_paid_active = 0
        live_cancelled_total = 0
        for status, trial_ends_at, cancel_at_period_end in live_rows:
            if status == "active":
                if trial_ends_at is not None:
                    if cancel_at_period_end:
                        live_trials_cancelling += 1
                    else:
                        live_trials_active += 1
                else:
                    live_paid_active += 1
            else:
                live_cancelled_total += 1

        # ---- Checkouts (payment_orders) in window ----------------------------------------------
        order_rows = (
            await s.execute(
                select(
                    PaymentOrder.status,
                    func.count(PaymentOrder.id),
                    func.coalesce(func.sum(PaymentOrder.amount_minor), 0),
                )
                .where(
                    PaymentOrder.app_id == app_id,
                    *_date_filters(PaymentOrder.created_at, start_dt, end_dt),
                )
                .group_by(PaymentOrder.status)
            )
        ).all()
        checkouts_by_status = {st: int(cnt) for st, cnt, _ in order_rows if cnt}
        checkouts_value_by_status_minor = {st: int(amt) for st, cnt, amt in order_rows if cnt}
        checkouts_total = sum(checkouts_by_status.values())
        checkout_revenue_minor = checkouts_value_by_status_minor.get("active", 0)

        # ---- Coin top-ups (credit_topups) in window --------------------------------------------
        topup_rows = (
            await s.execute(
                select(
                    CreditTopUp.status,
                    func.count(CreditTopUp.id),
                    func.coalesce(func.sum(CreditTopUp.amount_minor), 0),
                    func.coalesce(func.sum(CreditTopUp.credits), 0),
                )
                .where(
                    CreditTopUp.app_id == app_id,
                    *_date_filters(CreditTopUp.created_at, start_dt, end_dt),
                )
                .group_by(CreditTopUp.status)
            )
        ).all()
        topups_by_status = {st: int(cnt) for st, cnt, _, _ in topup_rows if cnt}
        topups_value_by_status_minor = {st: int(amt) for st, cnt, amt, _ in topup_rows if cnt}
        topups_total = sum(topups_by_status.values())
        topups_paid_count = topups_by_status.get("paid", 0)
        topups_revenue_minor = topups_value_by_status_minor.get("paid", 0)
        topups_credits_sold = sum(int(cr) for st, _, _, cr in topup_rows if st == "paid")

        # ---- End-user app generations in window ------------------------------------------------
        job_where = [
            Job.app_id == app_id,
            Job.app_user_id.is_not(None),
            *_date_filters(Job.created_at, start_dt, end_dt),
        ]
        job_rows = (
            await s.execute(select(Job.status, func.count(Job.id)).where(*job_where).group_by(Job.status))
        ).all()
        jobs_by_status = {st: int(cnt) for st, cnt in job_rows if cnt}
        jobs_total = sum(jobs_by_status.values())

        jobs_unique_users = (
            await s.scalar(select(func.count(func.distinct(Job.app_user_id))).where(*job_where)) or 0
        )
        credits_spent = (
            await s.scalar(
                select(func.coalesce(func.sum(Job.credits_charged), 0)).where(
                    and_(*job_where, Job.status == "succeeded")
                )
            )
            or 0
        )

    return AppSummaryOut(
        currency=currency,
        users_all_time=int(users_all_time),
        signups_total=int(signups_total),
        signups_by_method=signups_by_method,
        users_active_in_window=int(users_active_in_window),
        users_deleted_in_window=int(users_deleted_in_window),
        signups_converted_to_trial=int(signups_converted_to_trial),
        signups_converted_to_paid=int(signups_converted_to_paid),
        trials_started=trials_started,
        trials_active=trials_active,
        trials_cancelling=trials_cancelling,
        trials_cancelled=trials_cancelled,
        trials_expired=trials_expired,
        trials_converted=trials_converted,
        subscriptions_total=len(sub_rows),
        subscriptions_by_state=subscriptions_by_state,
        live_trials_active=live_trials_active,
        live_trials_cancelling=live_trials_cancelling,
        live_paid_active=live_paid_active,
        live_cancelled_total=live_cancelled_total,
        checkouts_total=int(checkouts_total),
        checkouts_by_status=checkouts_by_status,
        checkouts_value_by_status_minor=checkouts_value_by_status_minor,
        checkout_revenue_minor=int(checkout_revenue_minor),
        topups_total=int(topups_total),
        topups_paid_count=int(topups_paid_count),
        topups_revenue_minor=int(topups_revenue_minor),
        topups_credits_sold=int(topups_credits_sold),
        topups_by_status=topups_by_status,
        topups_value_by_status_minor=topups_value_by_status_minor,
        jobs_total=int(jobs_total),
        jobs_by_status=jobs_by_status,
        jobs_unique_users=int(jobs_unique_users),
        credits_spent=int(credits_spent),
    )
