"""Buying a plan (app clients), autorev's webhooks, and the console's connection test.
See studio/endusers/payments.py."""

import json
from dataclasses import asdict
from uuid import UUID

from fastapi import APIRouter, Depends, Request

from studio.api.client_auth import me_out
from studio.api.schemas import (
    AppleNotificationIn,
    ApplePurchaseIn,
    AppUserOut,
    CheckoutIn,
    GooglePlayPurchaseIn,
    GooglePlayTestOut,
    PaymentOrderOut,
    PaymentTestOut,
    PlanRef,
    RazorpayCheckout,
    RazorpayPayment,
    ReconcileOut,
    TopUpIn,
    TopUpOut,
)
from studio.apps.service import AppPrincipal
from studio.deps import AppState, admin, get_state, public, signed_in_app_user

app_router = APIRouter(prefix="/v1/app", tags=["app clients: payments"])
hooks = APIRouter(tags=["payments: autorev webhooks"], dependencies=[Depends(public())])
admin_router = APIRouter(prefix="/v1/admin", tags=["admin"], dependencies=[Depends(admin)])


def order_out(order, plan, razorpay: dict | None = None) -> PaymentOrderOut:
    return PaymentOrderOut(
        id=order.id,
        status=order.status,
        gateway=order.gateway,
        plan=PlanRef(id=plan.id, slug=plan.slug, name=plan.name),
        amount_minor=order.amount_minor,
        currency=order.currency,
        trial_days=order.trial_days,
        error=order.error,
        razorpay=RazorpayCheckout(**razorpay) if razorpay else None,
        created_at=order.created_at,
    )


@app_router.post("/subscriptions", response_model=PaymentOrderOut, status_code=201)
async def checkout(
    body: CheckoutIn, a: AppPrincipal = Depends(signed_in_app_user), state: AppState = Depends(get_state)
):
    """Start buying a plan. With `razorpay` in the answer, open Razorpay Checkout with `key_id`,
    `order_id`, `customer_id` and `recurring: "1"`; when it closes, poll
    `GET /subscriptions/orders/{id}` until `status` is no longer `pending`. 409 `payments_unavailable` if
    the app takes no payments yet, 409 `conflict` if the user already has a subscription, 422 if the
    gateway needs a mobile number the account doesn't have (send `phone`)."""
    c = await state.payments.checkout(
        a.app,
        a.user,
        body.plan_id,
        method=body.method,
        name=body.name,
        email=body.email,
        phone=body.phone,
        play_external_transaction_token=body.play_external_transaction_token,
        skip_trial=body.skip_trial,
    )
    return order_out(c.order, c.plan, c.razorpay)


@app_router.post("/subscriptions/google-play", response_model=PaymentOrderOut)
async def google_play_purchase(
    body: GooglePlayPurchaseIn,
    a: AppPrincipal = Depends(signed_in_app_user),
    state: AppState = Depends(get_state),
):
    """After Play's purchase flow: send the purchase token. Studio checks the purchase with Google, starts
    the plan it bought (first month of credits) and acknowledges it. Send it again on every launch while
    Play still lists it unacknowledged; repeats return the same order. `status` `active`: refresh
    `GET /me`; `pending`: Play is still waiting for the payment (e.g. cash); `failed`: `error` says why.
    409 `conflict` if another account bought it, 422 `invalid_purchase` if Google doesn't know the token,
    422 `validation_error` if no plan is sold as that Play subscription."""
    order, plan = await state.payments.play.purchase(a.app, a.user, body.purchase_token)
    return order_out(order, plan)


@app_router.post("/subscriptions/apple", response_model=PaymentOrderOut)
async def apple_subscription_purchase(
    body: ApplePurchaseIn,
    a: AppPrincipal = Depends(signed_in_app_user),
    state: AppState = Depends(get_state),
):
    """Verify a StoreKit 2 signed JWS transaction for a subscription and activate/grant coins idempotently."""
    order, plan = await state.payments.apple.purchase_subscription(a.app, a.user, body.signed_transaction)
    return order_out(order, plan)


@app_router.get("/subscriptions/orders/{order_id}", response_model=PaymentOrderOut)
async def checkout_status(
    order_id: UUID, a: AppPrincipal = Depends(signed_in_app_user), state: AppState = Depends(get_state)
):
    """A checkout's status. `active`: the subscription started and its first credits are granted (see
    `GET /me`); `failed`: nothing was charged, `error` says why."""
    order, plan = await state.payments.order(a.app, a.user, order_id)
    return order_out(order, plan)


@app_router.get("/subscriptions/orders", response_model=list[PaymentOrderOut])
async def checkouts(
    limit: int = 20, a: AppPrincipal = Depends(signed_in_app_user), state: AppState = Depends(get_state)
):
    """The user's checkouts, newest first."""
    return [order_out(o, p) for o, p in await state.payments.orders(a.app, a.user, limit)]


@app_router.post("/subscriptions/current/cancel", response_model=AppUserOut)
async def cancel_subscription(
    a: AppPrincipal = Depends(signed_in_app_user), state: AppState = Depends(get_state)
):
    """Stop the paid subscription from renewing. It stays active, with its monthly credits, until
    `current_period_end` (`cancel_at_period_end` turns true). 404 if there is no paid subscription."""
    await state.payments.cancel(a.app, a.user)
    return await me_out(state, await state.endusers.get(a.app.id, a.user.id))


def topup_out(t, razorpay: dict | None = None) -> TopUpOut:
    return TopUpOut(
        id=t.id,
        status=t.status,
        credits=t.credits,
        amount_minor=t.amount_minor,
        currency=t.currency,
        error=t.error,
        razorpay=RazorpayPayment(**razorpay) if razorpay else None,
        created_at=t.created_at,
    )


@app_router.post("/topups", response_model=TopUpOut, status_code=201)
async def buy_credits(
    body: TopUpIn, a: AppPrincipal = Depends(signed_in_app_user), state: AppState = Depends(get_state)
):
    """Start a one-time purchase of credits (coins), offered in `GET /v1/app` as `payments.topup`. Open
    Razorpay Checkout with `razorpay`; when it closes, poll `GET /topups/{id}`. 409
    `payments_unavailable` if the app sells none, 422 for another amount, or an email or mobile number
    the account doesn't have."""
    topup, razorpay = await state.payments.topups.checkout(
        a.app, a.user, body.credits, name=body.name, email=body.email, phone=body.phone
    )
    return topup_out(topup, razorpay)


@app_router.post("/topups/apple", response_model=TopUpOut)
async def apple_topup_purchase(
    body: ApplePurchaseIn,
    a: AppPrincipal = Depends(signed_in_app_user),
    state: AppState = Depends(get_state),
):
    """Verify a StoreKit 2 signed JWS transaction for a consumable coin pack and grant coins idempotently."""
    return topup_out(await state.payments.apple.purchase_topup(a.app, a.user, body.signed_transaction))


@app_router.get("/topups/{topup_id}", response_model=TopUpOut)
async def topup_status(
    topup_id: UUID, a: AppPrincipal = Depends(signed_in_app_user), state: AppState = Depends(get_state)
):
    """A top-up's status. `paid`: the credits were added (see `GET /me`)."""
    return topup_out(await state.payments.topups.get(a.app, a.user, topup_id))


@app_router.get("/topups", response_model=list[TopUpOut])
async def topups(
    limit: int = 20, a: AppPrincipal = Depends(signed_in_app_user), state: AppState = Depends(get_state)
):
    """The user's top-ups, newest first."""
    return [topup_out(t) for t in await state.payments.topups.list(a.app, a.user, limit)]


@hooks.post("/v1/webhooks/autorev", status_code=200)
async def autorev_webhook(request: Request, state: AppState = Depends(get_state)):
    """autorev's events for an app (set this URL and its signing secret in autorev → Settings →
    Webhooks, and the secret in Studio's Payments settings). Signed with `X-Autorev-Signature`."""
    body = await request.body()
    outcome = await state.payments.handle_webhook({k.lower(): v for k, v in request.headers.items()}, body)
    return {"status": "ok", "outcome": outcome}


@hooks.post("/v1/webhooks/google-play", status_code=200)
async def google_play_notification(request: Request, token: str = "", state: AppState = Depends(get_state)):
    """Google Play's real-time developer notifications: a Pub/Sub push subscription to this URL with
    `?token=` the app's notifications token (App settings → Payments → Google Play). The message only
    tells Studio which purchase changed; Studio reads the purchase from Google."""
    try:
        envelope = json.loads(await request.body())
    except ValueError:
        envelope = {}
    outcome = await state.payments.play.handle_notification(token, envelope)
    return {"status": "ok", "outcome": outcome}


@hooks.post("/v1/webhooks/apple", status_code=200)
async def apple_notification(body: AppleNotificationIn, state: AppState = Depends(get_state)):
    """App Store Server Notifications v2 (`signedPayload` JWS): renewals, cancellations, grace periods,
    expiries and refunds."""
    outcome = await state.payments.apple.handle_notification(body.signedPayload)
    return {"status": "ok", "outcome": outcome}


@admin_router.post("/apps/{app_id}/google-play/test", response_model=GooglePlayTestOut)
async def test_google_play(app_id: UUID, state: AppState = Depends(get_state)):
    """Check the app's Google Play service account: it signs in and may read this app's purchases."""
    app = await state.apps.get(app_id)
    ok, detail = await state.payments.play.test_connection(app)
    return GooglePlayTestOut(ok=ok, detail=detail)


@admin_router.post("/apps/{app_id}/payments/test", response_model=PaymentTestOut)
async def test_payments(app_id: UUID, state: AppState = Depends(get_state)):
    """Check the app's autorev connection: the API key works, the gateway is switched on there and
    its keys are saved."""
    app = await state.apps.get(app_id)
    ok, detail, gateways = await state.payments.test_connection(app)
    return PaymentTestOut(ok=ok, detail=detail, gateways=gateways)


@admin_router.post("/payments/reconcile", response_model=ReconcileOut)
async def reconcile_payments(state: AppState = Depends(get_state)):
    """Run one reconciliation pass now: ask autorev about pending checkouts and renewals that are due,
    and apply what it reports. The worker does this every PAYMENTS_RECONCILE_INTERVAL_S anyway."""
    return ReconcileOut(**asdict(await state.payments.reconcile()))
