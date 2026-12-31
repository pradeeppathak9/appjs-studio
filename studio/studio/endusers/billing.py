"""Plans, subscriptions and credits of an app's users.

A plan grants `credits_per_month` every month while a subscription is active, whatever its billing
period (a yearly plan grants monthly); a weekly plan grants them every week. An `unlimited` plan also makes
runs free, within its limits (studio/endusers/unlimited.py).

A plan can also offer a paid trial (`trial_enabled`, at
`trial_price_minor`, e.g. Rs 49 for 7 days): it is bought at checkout, where the payer also sets up the
plan's mandate; it grants `trial_credits`, and when `trial_days` are up the plan's price is charged and
the subscription converts (`convert_trial`) unless the user cancelled during the trial. Each user gets
one trial per app (`is_trial`). There is no free trial: an app gives new users free credits with its
signup credits instead. Subscriptions are granted by an admin
(`provider="manual"`) or bought through autorev (studio/endusers/payments.py), which starts and renews
them from the gateway's payments.
"""

from __future__ import annotations

import calendar
import hashlib
import logging
import re
import uuid
from datetime import UTC, datetime, timedelta
from uuid import UUID

from pydantic import BaseModel, Field, field_validator, model_validator
from sqlalchemy import func, select, tuple_, update
from sqlalchemy.dialects.postgresql import insert as pg_insert
from sqlalchemy.exc import IntegrityError
from sqlalchemy.ext.asyncio import AsyncSession, async_sessionmaker

from studio.db.tables import AppUser, CreditEntry, Plan, Subscription, TrialClaim, User
from studio.endusers.credits import apply_entry, lock_balance
from studio.endusers.unlimited import Allowance, allowance
from studio.errors import ConflictError, InsufficientCredits, NotFoundError, ValidationFailed

log = logging.getLogger(__name__)
SLUG_RE = re.compile(r"^[a-z0-9](?:[a-z0-9-]{0,62}[a-z0-9])?$")
WEEK = timedelta(days=7)
PLAY_PRODUCT_RE = re.compile(r"^[a-z0-9][a-z0-9_.]{0,99}$")
PLAY_BASE_PLAN_RE = re.compile(r"^[a-z0-9][a-z0-9-]{0,62}$")


class PlanFields(BaseModel):
    name: str = Field(min_length=1, max_length=200)
    description: str = Field("", max_length=2000)
    price_minor: int = Field(ge=0, le=100_000_000, description="price in the currency's minor unit (paise)")
    currency: str = Field("INR", pattern="^[A-Z]{3}$")
    billing_period: str = Field("month", pattern="^(week|month|year)$")
    credits_per_month: int = Field(ge=0, le=1_000_000, description="granted each week on a weekly plan")
    unlimited: bool = Field(False, description="runs cost no credits, within the limits below")
    unlimited_videos: bool = Field(False, description="videos are covered too; otherwise they cost credits")
    window_hours: int | None = Field(None, ge=1, le=168)
    window_limit: int | None = Field(None, ge=1, le=10_000, description="most runs in any window_hours hours")
    daily_limit: int | None = Field(None, ge=1, le=10_000, description="most runs a day (India time)")
    badge: str | None = Field(None, max_length=60)
    status: str = Field("active", pattern="^(active|archived)$")
    trial_enabled: bool = False
    trial_days: int = Field(7, ge=1, le=365)
    trial_credits: int = Field(10, ge=0, le=1_000_000)
    trial_price_minor: int = Field(0, ge=0, le=100_000_000, description="the paid trial's price (paise)")
    # the Play subscription the Android app sells this plan as (both set, or neither)
    google_play_product_id: str | None = Field(None, max_length=100)
    google_play_base_plan_id: str | None = Field(None, max_length=63)

    @field_validator("google_play_product_id", "google_play_base_plan_id", mode="before")
    @classmethod
    def _blank_is_none(cls, v):
        return v.strip() or None if isinstance(v, str) else v

    @field_validator("google_play_product_id")
    @classmethod
    def _play_product(cls, v: str | None) -> str | None:
        if v is not None and not PLAY_PRODUCT_RE.match(v):
            raise ValueError("a Play product id: lower-case letters, digits, _ and . (e.g. restyle_pro)")
        return v

    @field_validator("google_play_base_plan_id")
    @classmethod
    def _play_base_plan(cls, v: str | None) -> str | None:
        if v is not None and not PLAY_BASE_PLAN_RE.match(v):
            raise ValueError("a base plan id: lower-case letters, digits and - (e.g. monthly)")
        return v

    @model_validator(mode="after")
    def _paid_trial(self):
        if not self.trial_enabled:
            return self
        if self.trial_price_minor < 100:
            raise ValueError("a trial needs a price of at least Rs 1 (there is no free trial)")
        if self.trial_price_minor >= self.price_minor:
            raise ValueError("the trial price must be less than the plan's price")
        return self

    @model_validator(mode="after")
    def _limits(self):
        if not self.unlimited:
            self.unlimited_videos = False
            self.window_hours = self.window_limit = self.daily_limit = None
        elif (self.window_hours is None) != (self.window_limit is None):
            raise ValueError("set both the hours and how many creations they allow, or neither")
        return self

    @model_validator(mode="after")
    def _play_both_or_neither(self):
        if (self.google_play_product_id is None) != (self.google_play_base_plan_id is None):
            raise ValueError("set both the Google Play product id and base plan id, or neither")
        return self


class PlanCreate(PlanFields):
    slug: str

    @field_validator("slug")
    @classmethod
    def _slug(cls, v: str) -> str:
        if not SLUG_RE.match(v):
            raise ValueError("slug: 1-64 lower-case letters, digits and dashes; no dash at the ends")
        return v


async def _check_play_ids_free(s: AsyncSession, app_id: UUID, body: PlanFields, plan_id: UUID | None = None):
    if body.google_play_product_id is None:
        return
    q = select(Plan.id).where(
        Plan.app_id == app_id,
        Plan.google_play_product_id == body.google_play_product_id,
        Plan.google_play_base_plan_id == body.google_play_base_plan_id,
    )
    if plan_id is not None:
        q = q.where(Plan.id != plan_id)
    if await s.scalar(q):
        raise ConflictError(
            "another plan is already sold as this Play subscription", "google_play_product_id"
        )


async def start_subscription(
    s: AsyncSession,
    user: AppUser,
    plan: Plan,
    *,
    provider: str,
    provider_ref: str | None = None,
    created_by: UUID | None = None,
    now: datetime | None = None,
    period_end: datetime | None = None,
) -> Subscription:
    """Add an active subscription and grant its first month, inside the caller's transaction (which
    holds the user's row lock and has checked there is no other active subscription). `period_end`
    defaults to one billing period from now."""
    now = now or datetime.now(UTC)
    end = period_end or period_after(now, plan)
    second = add_months(now, 1) if plan.billing_period != "week" else None
    sub = Subscription(
        id=uuid.uuid4(),
        app_user_id=user.id,
        plan_id=plan.id,
        status="active",
        provider=provider,
        provider_ref=provider_ref,
        current_period_start=now,
        current_period_end=end,
        next_credit_grant_at=second if second and second < end else None,
        created_by=created_by,
    )
    s.add(sub)
    await s.flush()
    if plan.credits_per_month:
        await apply_entry(
            s,
            app_id=user.app_id,
            app_user_id=user.id,
            delta=plan.credits_per_month,
            reason="subscription_grant",
            key=f"grant:{sub.id}:m0",
            subscription_id=sub.id,
            note=grant_note(plan, 1),
        )
    return sub


def canon_phone(raw: str | None) -> str | None:
    """Canonical E.164 phone for hashing: 10-digit Indian mobiles become +91<10 digits>."""
    digits = re.sub(r"\D", "", raw or "")
    if len(digits) == 10:
        return f"+91{digits}"
    if len(digits) == 12 and digits.startswith("91"):
        return f"+{digits}"
    if 8 <= len(digits) <= 15:
        return f"+{digits}"
    return None


def trial_identity_hash(app_id: UUID, kind: str, value: str) -> str:
    return hashlib.sha256(f"{app_id}:{kind}:{value}".encode()).hexdigest()


def user_trial_hashes(
    app_id: UUID,
    *,
    google_sub: str | None = None,
    email: str | None = None,
    phone: str | None = None,
) -> list[str]:
    hashes: list[str] = []
    if google_sub and google_sub.strip():
        hashes.append(trial_identity_hash(app_id, "google", google_sub.strip()))
    if email and email.strip():
        hashes.append(trial_identity_hash(app_id, "email", email.strip().lower()))
    cp = canon_phone(phone)
    if cp:
        hashes.append(trial_identity_hash(app_id, "phone", cp))
    return list(dict.fromkeys(hashes))


async def record_trial_claims(s: AsyncSession, app_id: UUID, hashes: list[str]) -> None:
    unique = [h for h in dict.fromkeys(hashes) if h]
    if not unique:
        return
    await s.execute(
        pg_insert(TrialClaim)
        .values([{"app_id": app_id, "identity_hash": h} for h in unique])
        .on_conflict_do_nothing(index_elements=["app_id", "identity_hash"])
    )


async def has_trial_claim(s: AsyncSession, app_id: UUID, hashes: list[str]) -> bool:
    unique = [h for h in dict.fromkeys(hashes) if h]
    if not unique:
        return False
    return bool(
        await s.scalar(
            select(TrialClaim.identity_hash)
            .where(TrialClaim.app_id == app_id, TrialClaim.identity_hash.in_(unique))
            .limit(1)
        )
    )


def paid_trial(plan: Plan) -> bool:
    """The plan's trial is bought (at checkout, with the plan's mandate), not started for free."""
    return bool(plan.trial_enabled and plan.trial_price_minor > 0)


async def had_trial(
    s: AsyncSession, user_id: UUID, *, app_id: UUID | None = None, hashes: list[str] | None = None
) -> bool:
    if await s.scalar(
        select(Subscription.id).where(Subscription.app_user_id == user_id, Subscription.is_trial.is_(True))
    ):
        return True
    if app_id is not None and hashes:
        return await has_trial_claim(s, app_id, hashes)
    return False


async def start_paid_trial(
    s: AsyncSession,
    user: AppUser,
    plan: Plan,
    *,
    provider: str,
    provider_ref: str | None,
    trial_end: datetime,
    now: datetime | None = None,
) -> Subscription:
    """A paid trial was bought: add an active subscription that runs to `trial_end` and grant the
    plan's `trial_credits`, inside the caller's transaction (holding the user's row lock, no other active
    subscription). No monthly grants until the first full payment converts it (`convert_trial`). It is
    the user's one trial (`is_trial`) unless they had one already (two trial checkouts at once)."""
    now = now or datetime.now(UTC)
    first = not await had_trial(s, user.id)
    if not first:
        log.warning("user %s bought a paid trial after already having a trial", user.id)
    sub = Subscription(
        id=uuid.uuid4(),
        app_user_id=user.id,
        plan_id=plan.id,
        status="active",
        provider=provider,
        provider_ref=provider_ref,
        current_period_start=now,
        current_period_end=trial_end,
        next_credit_grant_at=None,
        is_trial=first,
        trial_ends_at=trial_end,
    )
    s.add(sub)
    await s.flush()
    claims = user_trial_hashes(user.app_id, google_sub=user.google_sub, email=user.email, phone=user.phone)
    await record_trial_claims(s, user.app_id, claims)
    if plan.trial_credits:
        await apply_entry(
            s,
            app_id=user.app_id,
            app_user_id=user.id,
            delta=plan.trial_credits,
            reason="subscription_grant",
            key=f"trial:{sub.id}",
            subscription_id=sub.id,
            note=f"{plan.name}: trial",
        )
    return sub


async def convert_trial(s: AsyncSession, sub: Subscription, plan: Plan, user: AppUser) -> None:
    """The first full payment after a paid trial landed (the caller has extended `current_period_end`):
    the plan's months start where the trial ended, with month 1's credits now. Idempotent: the grant has
    the ledger key a regular subscription's first month uses."""
    if sub.trial_ends_at is None:
        return
    start = sub.trial_ends_at
    sub.trial_ends_at = None
    sub.current_period_start = start
    nxt = add_months(start, 1) if plan.billing_period != "week" else None
    sub.next_credit_grant_at = nxt if nxt and nxt < sub.current_period_end else None
    if plan.credits_per_month and user.deleted_at is None:
        await apply_entry(
            s,
            app_id=user.app_id,
            app_user_id=user.id,
            delta=plan.credits_per_month,
            reason="subscription_grant",
            key=f"grant:{sub.id}:m0",
            subscription_id=sub.id,
            note=grant_note(plan, 1),
        )


def grant_note(plan: Plan, n: int) -> str:
    return f"{plan.name}: {'week' if plan.billing_period == 'week' else 'month'} {n}"


def period_after(start: datetime, plan: Plan) -> datetime:
    if plan.billing_period == "week":
        return start + WEEK
    return add_months(start, 12 if plan.billing_period == "year" else 1)


async def next_grant_after_extension(
    s: AsyncSession, sub: Subscription, plan: Plan, now: datetime
) -> datetime | None:
    """When a paid period is extended: the grant to schedule next. The latest month boundary already
    passed (the sweep grants it if it hasn't; ledger keys make that idempotent), else the first one.

    A weekly plan's credits are never scheduled ahead of the payment: `current_period_end` includes the
    days a gateway keeps trying to collect, which would hand out most of an unpaid week. Each payment
    schedules one week, the one after the last granted."""
    if plan.billing_period == "week":
        granted = await s.scalar(
            select(func.count()).where(
                CreditEntry.subscription_id == sub.id, CreditEntry.idempotency_key.like(f"grant:{sub.id}:m%")
            )
        )
        due = sub.current_period_start + WEEK * max(granted or 0, 1)
        return due if due < sub.current_period_end else None
    months = max(_months_between(sub.current_period_start, now), 1)
    due = add_months(sub.current_period_start, months)
    return due if due < sub.current_period_end else None


def add_months(dt: datetime, n: int) -> datetime:
    month = dt.month - 1 + n
    year, month = dt.year + month // 12, month % 12 + 1
    return dt.replace(year=year, month=month, day=min(dt.day, calendar.monthrange(year, month)[1]))


class BillingService:
    def __init__(self, sessions: async_sessionmaker[AsyncSession]):
        self.db = sessions

    # ---- plans ----------------------------------------------------------------------------------
    async def plans(self, app_id: UUID, *, active_only: bool = False) -> list[Plan]:
        q = select(Plan).where(Plan.app_id == app_id).order_by(Plan.position, Plan.created_at)
        if active_only:
            q = q.where(Plan.status == "active")
        async with self.db() as s:
            return list((await s.scalars(q)).all())

    async def plan(self, app_id: UUID, plan_id: UUID) -> Plan:
        async with self.db() as s:
            p = await s.get(Plan, plan_id)
        if p is None or p.app_id != app_id:
            raise NotFoundError("plan not found")
        return p

    async def create_plan(self, app_id: UUID, body: PlanCreate) -> Plan:
        async with self.db.begin() as s:
            if await s.scalar(select(Plan.id).where(Plan.app_id == app_id, Plan.slug == body.slug)):
                raise ConflictError("this app already has a plan with this slug", "slug")
            position = await s.scalar(
                select(func.coalesce(func.max(Plan.position), -1) + 1).where(Plan.app_id == app_id)
            )
            await _check_play_ids_free(s, app_id, body)
            p = Plan(id=uuid.uuid4(), app_id=app_id, position=position, **body.model_dump())
            s.add(p)
        return await self.plan(app_id, p.id)

    async def update_plan(self, app_id: UUID, plan_id: UUID, body: PlanFields) -> Plan:
        """Changes apply from the next monthly grant; credits already granted stay."""
        await self.plan(app_id, plan_id)
        async with self.db.begin() as s:
            await _check_play_ids_free(s, app_id, body, plan_id)
            await s.execute(
                update(Plan).where(Plan.id == plan_id).values(**body.model_dump(), updated_at=func.now())
            )
        return await self.plan(app_id, plan_id)

    async def delete_plan(self, app_id: UUID, plan_id: UUID) -> None:
        """Delete a plan nobody ever subscribed to; archive it otherwise."""
        await self.plan(app_id, plan_id)
        async with self.db.begin() as s:
            used = await s.scalar(select(func.count()).where(Subscription.plan_id == plan_id))
            if used:
                await s.execute(
                    update(Plan).where(Plan.id == plan_id).values(status="archived", updated_at=func.now())
                )
            else:
                await s.delete(await s.get(Plan, plan_id))

    async def reorder_plans(self, app_id: UUID, plan_ids: list[UUID]) -> None:
        current = {p.id for p in await self.plans(app_id)}
        if set(plan_ids) != current or len(plan_ids) != len(current):
            raise ValidationFailed("list every plan of the app exactly once", "plan_ids")
        async with self.db.begin() as s:
            for i, pid in enumerate(plan_ids):
                await s.execute(update(Plan).where(Plan.id == pid).values(position=i))

    async def allowance(self, user_id: UUID) -> Allowance | None:
        """What the user's unlimited plan still allows; None when they aren't on one."""
        async with self.db() as s:
            return await allowance(s, user_id)

    # ---- subscriptions ------------------------------------------------------------------------------
    async def active_subscriptions(self, user_ids: list[UUID]) -> dict[UUID, tuple[Subscription, Plan]]:
        if not user_ids:
            return {}
        async with self.db() as s:
            rows = await s.execute(
                select(Subscription, Plan)
                .join(Plan, Plan.id == Subscription.plan_id)
                .where(Subscription.app_user_id.in_(user_ids), Subscription.status == "active")
            )
            return {sub.app_user_id: (sub, plan) for sub, plan in rows}

    async def subscriptions(self, user_id: UUID) -> list[tuple[Subscription, Plan]]:
        async with self.db() as s:
            rows = await s.execute(
                select(Subscription, Plan)
                .join(Plan, Plan.id == Subscription.plan_id)
                .where(Subscription.app_user_id == user_id)
                .order_by(Subscription.created_at.desc())
            )
            return [(a, b) for a, b in rows]

    async def grant_subscription(
        self,
        actor: User | None,
        user: AppUser,
        plan_id: UUID,
        *,
        provider: str = "manual",
        provider_ref: str | None = None,
        now: datetime | None = None,
    ) -> Subscription:
        """Start a subscription now and grant its first month of credits."""
        plan = await self.plan(user.app_id, plan_id)
        if plan.status != "active":
            raise ValidationFailed("this plan is archived", "plan_id")
        async with self.db.begin() as s:
            locked = await s.scalar(select(AppUser).where(AppUser.id == user.id).with_for_update())
            if locked is None or locked.deleted_at is not None:
                raise NotFoundError("user not found")
            if await s.scalar(
                select(Subscription.id).where(
                    Subscription.app_user_id == user.id, Subscription.status == "active"
                )
            ):
                raise ConflictError("this user already has an active subscription; cancel it first")
            return await start_subscription(
                s,
                locked,
                plan,
                provider=provider,
                provider_ref=provider_ref,
                created_by=actor.id if actor else None,
                now=now,
            )

    async def trial_users(self, user_ids: list[UUID]) -> set[UUID]:
        """Which of these users have already had their one trial (either on this account or on a
        previously deleted account with the same Google sub, email or phone)."""
        if not user_ids:
            return set()
        async with self.db() as s:
            rows = await s.scalars(
                select(Subscription.app_user_id).where(
                    Subscription.app_user_id.in_(user_ids), Subscription.is_trial.is_(True)
                )
            )
            found = set(rows.all())
            remaining = [uid for uid in user_ids if uid not in found]
            if not remaining:
                return found
            users = (
                await s.execute(
                    select(
                        AppUser.id, AppUser.app_id, AppUser.google_sub, AppUser.email, AppUser.phone
                    ).where(AppUser.id.in_(remaining))
                )
            ).all()
            by_pair: dict[tuple[UUID, str], list[UUID]] = {}
            for uid, app_id, gsub, email, phone in users:
                for h in user_trial_hashes(app_id, google_sub=gsub, email=email, phone=phone):
                    by_pair.setdefault((app_id, h), []).append(uid)
            if by_pair:
                matched = (
                    await s.execute(
                        select(TrialClaim.app_id, TrialClaim.identity_hash).where(
                            tuple_(TrialClaim.app_id, TrialClaim.identity_hash).in_(list(by_pair.keys()))
                        )
                    )
                ).all()
                for pair in matched:
                    found.update(by_pair.get((pair[0], pair[1]), ()))
            return found

    async def cancel_subscription(self, app_id: UUID, user_id: UUID, sub_id: UUID) -> None:
        """Stop it now: no further monthly grants. Credits already granted stay."""
        async with self.db.begin() as s:
            sub = await s.get(Subscription, sub_id, with_for_update=True)
            owner = await s.get(AppUser, user_id)
            if sub is None or owner is None or sub.app_user_id != user_id or owner.app_id != app_id:
                raise NotFoundError("subscription not found")
            if sub.status != "active":
                raise ConflictError("this subscription isn't active")
            sub.status = "cancelled"
            sub.next_credit_grant_at = None
            sub.updated_at = func.now()

    async def link_subscription(
        self, app_id: UUID, user_id: UUID, sub_id: UUID, provider: str, provider_ref: str | None
    ) -> tuple[Subscription, Plan]:
        """Record which payment-gateway subscription (Razorpay `sub_…`, PhonePe subscription id) this
        subscription is paid by, or set it back to `manual`. A gateway id links to one subscription only."""
        async with self.db.begin() as s:
            sub = await s.get(Subscription, sub_id, with_for_update=True)
            owner = await s.get(AppUser, user_id)
            if sub is None or owner is None or sub.app_user_id != user_id or owner.app_id != app_id:
                raise NotFoundError("subscription not found")
            if provider_ref and await s.scalar(
                select(Subscription.id).where(
                    Subscription.provider == provider,
                    Subscription.provider_ref == provider_ref,
                    Subscription.id != sub_id,
                )
            ):
                raise ConflictError(f"this {provider} subscription is already linked to another subscription")
            sub.provider = provider
            sub.provider_ref = provider_ref
            sub.updated_at = func.now()
            await s.flush()
            plan = await s.get(Plan, sub.plan_id)
            return sub, plan

    async def grant_due_credits(self, now: datetime | None = None) -> int:
        """Grant each active subscription's monthly credits that are due, and expire subscriptions
        whose period has ended. Safe to run from every worker at once. Returns grants made."""
        now = now or datetime.now(UTC)
        granted = 0
        for _ in range(240):  # bounded catch-up per call; the next sweep continues
            async with self.db.begin() as s:
                rows = (
                    await s.execute(
                        select(Subscription, Plan, AppUser)
                        .join(Plan, Plan.id == Subscription.plan_id)
                        .join(AppUser, AppUser.id == Subscription.app_user_id)
                        .where(Subscription.status == "active", Subscription.next_credit_grant_at <= now)
                        .order_by(Subscription.next_credit_grant_at)
                        .limit(100)
                        .with_for_update(of=Subscription, skip_locked=True)
                    )
                ).all()
                for sub, plan, user in rows:
                    due = sub.next_credit_grant_at
                    weekly = plan.billing_period == "week"
                    if plan.credits_per_month and user.deleted_at is None:
                        month = 1 + (
                            (due - sub.current_period_start) // WEEK
                            if weekly
                            else _months_between(sub.current_period_start, due)
                        )
                        if await apply_entry(
                            s,
                            app_id=user.app_id,
                            app_user_id=user.id,
                            delta=plan.credits_per_month,
                            reason="subscription_grant",
                            key=f"grant:{sub.id}:m{month - 1}",
                            subscription_id=sub.id,
                            note=grant_note(plan, month),
                        ):
                            granted += 1
                    # a weekly plan's next week is scheduled by its payment (next_grant_after_extension)
                    # counted from the start, not from `due`: a plan begun on the 31st would drift to the
                    # 28th after February and fit a 13th grant into its year
                    months = _months_between(sub.current_period_start, due) + 1
                    nxt = add_months(sub.current_period_start, months) if not weekly else None
                    sub.next_credit_grant_at = nxt if nxt and nxt < sub.current_period_end else None
                    sub.updated_at = func.now()
            if not rows:  # a subscription several months behind is due again after each pass
                break
        async with self.db.begin() as s:
            await s.execute(
                update(Subscription)
                .where(Subscription.status == "active", Subscription.current_period_end <= now)
                .values(status="expired", next_credit_grant_at=None, updated_at=func.now())
            )
        if granted:
            log.info("granted monthly credits to %d subscriptions", granted)
        return granted

    # ---- credits --------------------------------------------------------------------------------
    async def history(self, user_id: UUID, limit: int = 50) -> list[CreditEntry]:
        async with self.db() as s:
            q = (
                select(CreditEntry)
                .where(CreditEntry.app_user_id == user_id)
                .order_by(CreditEntry.created_at.desc())
                .limit(min(max(limit, 1), 200))
            )
            return list((await s.scalars(q)).all())

    async def history_page(
        self, user_id: UUID, limit: int = 50, offset: int = 0
    ) -> tuple[list[CreditEntry], int]:
        """One page of the user's credit history (every charge, refund, grant and adjustment), newest
        first, and the number of entries in all."""
        where = CreditEntry.app_user_id == user_id
        async with self.db() as s:
            total = await s.scalar(select(func.count()).select_from(CreditEntry).where(where))
            q = (
                select(CreditEntry)
                .where(where)
                .order_by(CreditEntry.created_at.desc(), CreditEntry.id)
                .limit(min(max(limit, 1), 200))
                .offset(max(offset, 0))
            )
            return list((await s.scalars(q)).all()), total or 0

    async def adjust(self, actor: User, user: AppUser, delta: int, note: str) -> int:
        """Add (or, with a negative delta, remove) credits by hand. Returns the new balance."""
        if delta == 0:
            raise ValidationFailed("the change can't be 0", "delta")
        try:
            async with self.db.begin() as s:
                if delta < 0:
                    await lock_balance(s, user.id, -delta)
                await apply_entry(
                    s,
                    app_id=user.app_id,
                    app_user_id=user.id,
                    delta=delta,
                    reason="admin_adjust",
                    key=f"adjust:{uuid.uuid4()}",
                    note=note.strip(),
                    created_by=actor.id,
                )
                return await s.scalar(select(AppUser.credits).where(AppUser.id == user.id))
        except (InsufficientCredits, IntegrityError) as e:
            raise ValidationFailed("the balance can't go below 0", "delta") from e


def _months_between(a: datetime, b: datetime) -> int:
    return (b.year - a.year) * 12 + (b.month - a.month)
