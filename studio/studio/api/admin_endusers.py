"""Admin dashboard for an app's end users: plans, users, credits and (manual) subscriptions.
Sign-in settings are part of the app itself (PUT /v1/admin/apps/{app_id})."""

from datetime import UTC, date, datetime
from typing import Literal
from uuid import UUID

from fastapi import APIRouter, Depends, Query, Response

from studio.api.client_auth import entry_out, subscription_out, user_fields
from studio.api.schemas import (
    AppSummaryOut,
    AppUserAdminOut,
    AppUserDetail,
    AppUserPage,
    AppUserStatusIn,
    ContentReportAdminOut,
    ContentReportPage,
    ContentReportStatusIn,
    CreditAdjustIn,
    CreditBalance,
    CreditEntryPage,
    PlanAdminOut,
    PlanOrderIn,
    SubscriptionAdminOut,
    SubscriptionGrantIn,
    SubscriptionLinkIn,
    SubscriptionOut,
)
from studio.auth.service import Principal
from studio.deps import AppState, admin, get_state
from studio.endusers.billing import PlanCreate, PlanFields
from studio.endusers.summary import app_summary
from studio.errors import ValidationFailed

router = APIRouter(prefix="/v1/admin/apps/{app_id}", tags=["admin: app users"], dependencies=[Depends(admin)])


def plan_admin_out(p) -> PlanAdminOut:
    return PlanAdminOut.model_validate(p, from_attributes=True)


def user_admin_out(u, active, trial_used: bool = False, generations_count: int = 0) -> AppUserAdminOut:
    return AppUserAdminOut(
        **user_fields(u, active, trial_used),
        status=u.status,
        last_seen_at=u.last_seen_at,
        generations_count=generations_count,
    )


def subscription_admin_out(sub, plan) -> SubscriptionAdminOut:
    return SubscriptionAdminOut(
        **subscription_out(sub, plan).model_dump(),
        provider_ref=sub.provider_ref,
    )


async def user_detail(state: AppState, u) -> AppUserDetail:
    subs = await state.billing.subscriptions(u.id)
    active = next(((s, p) for s, p in subs if s.status == "active"), None)
    gen_counts = await state.endusers.generation_counts(u.app_id, [u.id])
    return AppUserDetail(
        **user_admin_out(u, active, any(s.is_trial for s, _ in subs), gen_counts.get(u.id, 0)).model_dump(),
        subscriptions=[subscription_admin_out(s, p) for s, p in subs],
        ledger=[entry_out(e) for e in await state.billing.history(u.id, 100)],
    )


# ---- summary -------------------------------------------------------------------------------------------


@router.get("/summary", response_model=AppSummaryOut)
async def get_summary(
    app_id: UUID,
    start_date: date | None = Query(None, description="inclusive start date (YYYY-MM-DD, IST)"),
    end_date: date | None = Query(None, description="inclusive end date (YYYY-MM-DD, IST)"),
    state: AppState = Depends(get_state),
):
    """Per-app end-user summary over an IST date window, plus live subscription counts."""
    if start_date and end_date and start_date > end_date:
        raise ValidationFailed("start_date must not be after end_date", "start_date")
    await state.apps.get(app_id)
    return await app_summary(state.db, app_id, start_date, end_date)


# ---- plans --------------------------------------------------------------------------------------------


@router.get("/plans", response_model=list[PlanAdminOut])
async def list_plans(app_id: UUID, state: AppState = Depends(get_state)):
    await state.apps.get(app_id)
    return [plan_admin_out(p) for p in await state.billing.plans(app_id)]


@router.post("/plans", response_model=PlanAdminOut, status_code=201)
async def create_plan(app_id: UUID, body: PlanCreate, state: AppState = Depends(get_state)):
    await state.apps.get(app_id)
    return plan_admin_out(await state.billing.create_plan(app_id, body))


@router.put("/plans/order", status_code=204)
async def order_plans(app_id: UUID, body: PlanOrderIn, state: AppState = Depends(get_state)):
    await state.billing.reorder_plans(app_id, body.plan_ids)
    return Response(status_code=204)


@router.put("/plans/{plan_id}", response_model=PlanAdminOut)
async def update_plan(app_id: UUID, plan_id: UUID, body: PlanFields, state: AppState = Depends(get_state)):
    """Price and credit changes apply from the next monthly grant."""
    return plan_admin_out(await state.billing.update_plan(app_id, plan_id, body))


@router.delete("/plans/{plan_id}", status_code=204)
async def delete_plan(app_id: UUID, plan_id: UUID, state: AppState = Depends(get_state)):
    """Deletes a plan nobody subscribed to; archives it otherwise."""
    await state.billing.delete_plan(app_id, plan_id)
    return Response(status_code=204)


# ---- users ---------------------------------------------------------------------------------------------


@router.get("/users", response_model=AppUserPage)
async def list_users(
    app_id: UUID,
    q: str | None = Query(None, max_length=200, description="search name, email, phone, or a user id"),
    limit: int = Query(25, ge=1, le=200),
    offset: int = Query(0, ge=0),
    state: AppState = Depends(get_state),
):
    """The app's users, newest first, a page at a time, with the total that match."""
    await state.apps.get(app_id)
    users, total = await state.endusers.page(app_id, q, limit, offset)
    user_ids = [u.id for u in users]
    active = await state.billing.active_subscriptions(user_ids)
    trials = await state.billing.trial_users(user_ids)
    gen_counts = await state.endusers.generation_counts(app_id, user_ids)
    return AppUserPage(
        items=[user_admin_out(u, active.get(u.id), u.id in trials, gen_counts.get(u.id, 0)) for u in users],
        total=total,
        limit=limit,
        offset=offset,
    )


@router.get("/users/{user_id}", response_model=AppUserDetail)
async def get_user(app_id: UUID, user_id: UUID, state: AppState = Depends(get_state)):
    return await user_detail(state, await state.endusers.get(app_id, user_id))


@router.get("/users/{user_id}/credits", response_model=CreditEntryPage)
async def credit_history(
    app_id: UUID,
    user_id: UUID,
    limit: int = Query(25, ge=1, le=200),
    offset: int = Query(0, ge=0),
    state: AppState = Depends(get_state),
):
    """The user's credit transactions (generations, refunds, plan grants, manual changes), newest first."""
    user = await state.endusers.get(app_id, user_id)
    entries, total = await state.billing.history_page(user.id, limit, offset)
    return CreditEntryPage(items=[entry_out(e) for e in entries], total=total, limit=limit, offset=offset)


@router.put("/users/{user_id}/status", response_model=AppUserDetail)
async def set_user_status(
    app_id: UUID, user_id: UUID, body: AppUserStatusIn, state: AppState = Depends(get_state)
):
    """Block (signs them out everywhere and refuses their calls) or unblock a user."""
    return await user_detail(state, await state.endusers.set_status(app_id, user_id, body.status))


@router.post("/users/{user_id}/credits", response_model=CreditBalance)
async def adjust_credits(
    app_id: UUID,
    user_id: UUID,
    body: CreditAdjustIn,
    p: Principal = Depends(admin),
    state: AppState = Depends(get_state),
):
    """Add or remove credits by hand, with a note (kept in the user's history)."""
    user = await state.endusers.get(app_id, user_id)
    return CreditBalance(credits=await state.billing.adjust(p.user, user, body.delta, body.note))


@router.post("/users/{user_id}/subscriptions", response_model=SubscriptionOut, status_code=201)
async def grant_subscription(
    app_id: UUID,
    user_id: UUID,
    body: SubscriptionGrantIn,
    p: Principal = Depends(admin),
    state: AppState = Depends(get_state),
):
    """Give a plan without payment (until payments are wired in): starts now and grants the first
    month's credits; later months are granted automatically."""
    user = await state.endusers.get(app_id, user_id)
    sub = await state.billing.grant_subscription(p.user, user, body.plan_id)
    return subscription_out(sub, await state.billing.plan(app_id, sub.plan_id))


@router.delete("/users/{user_id}/subscriptions/{subscription_id}", status_code=204)
async def cancel_subscription(
    app_id: UUID, user_id: UUID, subscription_id: UUID, state: AppState = Depends(get_state)
):
    """Stop now; no more monthly credits. Credits already granted stay."""
    await state.billing.cancel_subscription(app_id, user_id, subscription_id)
    return Response(status_code=204)


@router.put("/users/{user_id}/subscriptions/{subscription_id}/link", response_model=SubscriptionAdminOut)
async def link_subscription(
    app_id: UUID,
    user_id: UUID,
    subscription_id: UUID,
    body: SubscriptionLinkIn,
    state: AppState = Depends(get_state),
):
    """Link the subscription to its payment-gateway subscription (Razorpay or PhonePe id), or back to
    `manual`. Until payments are wired in, this records a subscription paid outside the app."""
    sub, plan = await state.billing.link_subscription(
        app_id, user_id, subscription_id, body.provider, body.provider_ref
    )
    return subscription_admin_out(sub, plan)


# ---- content reports ------------------------------------------------------------------------------------


@router.get("/reports", response_model=ContentReportPage)
async def list_reports(
    app_id: UUID,
    status: Literal["open", "resolved"] | None = None,
    limit: int = Query(50, ge=1, le=200),
    offset: int = Query(0, ge=0),
    state: AppState = Depends(get_state),
):
    """End users' reports of generated images, newest first (open first is the usual view)."""
    rows, total = await state.reports.list(app_id, status, limit, offset)
    items = [ContentReportAdminOut.model_validate(r, from_attributes=True) for r in rows]
    return ContentReportPage(items=items, total=total, limit=limit, offset=offset)


@router.put("/reports/{report_id}", response_model=ContentReportAdminOut)
async def set_report_status(
    app_id: UUID,
    report_id: UUID,
    body: ContentReportStatusIn,
    p: Principal = Depends(admin),
    state: AppState = Depends(get_state),
):
    r = await state.reports.set_status(app_id, report_id, body.status, p.user.id, datetime.now(UTC))
    return ContentReportAdminOut.model_validate(r, from_attributes=True)
