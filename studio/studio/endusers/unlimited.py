"""Unlimited plans: while one is active, runs cost no credits, up to the plan's limits.

A plan can limit runs in any `window_hours` hours (`window_limit`) and in a day (`daily_limit`, midnight to
midnight in India). Failed runs don't count. A plan's paid trial isn't unlimited: it spends trial credits,
and the plan starts with its first full payment. Videos cost far more to make, so they are covered only when
the plan says so (`unlimited_videos`); anything not covered costs credits as usual.
"""

from __future__ import annotations

from dataclasses import dataclass
from datetime import UTC, datetime, timedelta, timezone
from uuid import UUID

from sqlalchemy import select
from sqlalchemy.ext.asyncio import AsyncSession

from studio.db.tables import AppUser, Job, Plan, Subscription
from studio.errors import InsufficientCredits, PlanLimitReached

IST = timezone(timedelta(hours=5, minutes=30))


@dataclass
class Allowance:
    plan: Plan
    left: int | None  # runs left right now; None = the plan sets no limit
    resets_at: datetime | None  # when `left` is 0: when the next run is possible

    def covers(self, media_type: str) -> bool:
        return media_type != "video" or self.plan.unlimited_videos

    def check(self) -> None:
        if self.left != 0 or self.resets_at is None:
            return
        at = self.resets_at.astimezone(IST)
        today = at.date() == datetime.now(IST).date()
        when = at.strftime("%I:%M %p").lstrip("0") + ("" if today else at.strftime(" on %d %b"))
        raise PlanLimitReached(
            f"you've reached your plan's limit for now. You can create again at {when}",
            details=[{"resets_at": self.resets_at.isoformat()}],
        )


async def allowance(s: AsyncSession, user_id: UUID, now: datetime | None = None) -> Allowance | None:
    """What the user's unlimited plan still allows; None when they aren't on one."""
    now = now or datetime.now(UTC)
    plan = await s.scalar(
        select(Plan)
        .join(Subscription, Subscription.plan_id == Plan.id)
        .where(
            Subscription.app_user_id == user_id,
            Subscription.status == "active",
            Subscription.current_period_end > now,
            Subscription.trial_ends_at.is_(None),
            Subscription.provider != "trial",
            Plan.unlimited.is_(True),
        )
        .limit(1)
    )
    if plan is None:
        return None
    midnight = now.astimezone(IST).replace(hour=0, minute=0, second=0, microsecond=0)
    # (limit, runs count from, when a slot frees up given the run that has to age out)
    limits = []
    if plan.window_limit and plan.window_hours:
        span = timedelta(hours=plan.window_hours)
        limits.append((plan.window_limit, now - span, lambda oldest: oldest + span))
    if plan.daily_limit:
        limits.append((plan.daily_limit, midnight, lambda _: midnight + timedelta(days=1)))
    left: int | None = None
    resets_at: datetime | None = None
    for limit, since, frees_at in limits:
        runs = (
            await s.scalars(
                select(Job.created_at)
                .where(
                    Job.app_user_id == user_id,
                    Job.unlimited.is_(True),
                    Job.status != "failed",
                    Job.created_at > since,
                )
                .order_by(Job.created_at.desc())
                .limit(limit)
            )
        ).all()
        n = limit - len(runs)
        left = n if left is None else min(left, n)
        if n == 0:
            at = frees_at(runs[-1])
            resets_at = at if resets_at is None else max(resets_at, at)
    return Allowance(plan, left, resets_at)


async def claim_run(s: AsyncSession, user_id: UUID, media_type: str) -> None:
    """In the transaction that adds an unlimited run: lock the user's row, so runs started at the same
    moment can't pass the limit together, and check again."""
    await s.scalar(select(AppUser.id).where(AppUser.id == user_id).with_for_update())
    a = await allowance(s, user_id)
    if a is None or not a.covers(media_type):
        raise InsufficientCredits("your plan has just ended")
    a.check()
