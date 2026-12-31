import time
import logging
from datetime import datetime, timezone
from typing import Optional
from uuid import uuid4

from fastapi import APIRouter, Body, Depends, Header, HTTPException, Path, Request
from fastapi.exceptions import HTTPException as FastAPIHTTPException
from fastapi.responses import JSONResponse
from pydantic import BaseModel, EmailStr, Field, field_validator
from sqlalchemy.orm import Session

from app.database import get_db
from app.models import App, RazorpayApp, RazorpayPayment, RazorpaySubscription, RazorpayTransaction
from app.api_handler.razorpay import RazorpayAPIHandler, RazorpayException, get_handler
from app import razorpay_billing as billing
from app import webhooks

logger = logging.getLogger("autorev")

router = APIRouter(prefix="/api/v1/{app_id}/razorpay", tags=["razorpay"])

# ── Auth / app resolution ──────────────────────────────────────────────────────

def get_app(
    app_id: str = Path(...),
    authorization: str = Header(...),
    db: Session = Depends(get_db),
) -> App:
    if not authorization.startswith("Bearer "):
        raise HTTPException(status_code=401, detail="Bearer token required")
    api_key = authorization[len("Bearer "):]
    app = db.query(App).filter(App.id == app_id).first()
    if not app:
        raise HTTPException(status_code=404, detail="App not found")
    if app.api_key != api_key:
        raise HTTPException(status_code=401, detail="Invalid API key")
    return app


def _get_razorpay_detail(app_id: str, db: Session) -> RazorpayApp:
    return db.query(RazorpayApp).filter(RazorpayApp.app_id == app_id).first()


# Activation, collection and settlement live in app.razorpay_billing, shared
# with the Celery worker that collects every subscription as it comes due.

# ── Request schema ─────────────────────────────────────────────────────────────

class RazorpayPayer(BaseModel):
    """What every checkout says about who is paying, and the integration's own labels."""

    name: str
    # Required: Razorpay will not create a recurring payment without the
    # customer's email, so a subscription set up without one could be
    # authorised and then never collected.
    email: EmailStr
    phone_number: str
    # The integration's own reference, echoed in status responses and webhooks.
    external_ref: Optional[str] = Field(None, max_length=200)
    # Labels shown on the Razorpay dashboard with every customer, order and payment of
    # this subscription (e.g. {"app": "restyle-ai", "plan": "monthly"}).
    notes: Optional[dict[str, str]] = None

    @field_validator("notes")
    @classmethod
    def validate_notes(cls, v):
        if not v:
            return None
        if len(v) > billing.MAX_EXTRA_NOTES:
            raise ValueError(f"at most {billing.MAX_EXTRA_NOTES} notes")
        for key, value in v.items():
            if not key or len(key) > 40:
                raise ValueError("note keys must be 1-40 characters")
            if key in billing.RESERVED_NOTES:
                raise ValueError(f"note key {key!r} is reserved")
            if len(value) > 256:
                raise ValueError("note values must be at most 256 characters")
        return v

    @field_validator("name")
    @classmethod
    def validate_name(cls, v):
        if not v or not v.strip():
            raise ValueError("name must not be empty")
        return v.strip()

    @field_validator("phone_number")
    @classmethod
    def validate_phone(cls, v):
        if not v.isdigit() or len(v) != 10:
            raise ValueError("Phone number must be exactly 10 digits")
        return v


class RazorpaySetupPayload(RazorpayPayer):
    amount: Optional[int] = None
    max_amount: int
    amount_type: Optional[str] = "VARIABLE"
    frequency: Optional[str] = "ON_DEMAND"
    method: Optional[str] = "upi"          # upi | emandate | card
    trail_days: Optional[int] = None
    # A paid trial (e.g. Rs 49 for 7 days, then Rs 499 monthly): the authorisation payment charges
    # `first_amount` instead of `amount`, and the first collection of `amount` is due `trial_days`
    # after setup. Revoking during the trial means `amount` is never charged.
    first_amount: Optional[int] = Field(None, ge=100)
    trial_days: Optional[int] = Field(None, ge=1, le=365)

    @field_validator("amount")
    @classmethod
    def validate_amount(cls, v):
        if v is not None and v <= 0:
            raise ValueError("Amount must be greater than 0")
        return v

    @field_validator("max_amount")
    @classmethod
    def validate_max_amount(cls, v):
        if v <= 0:
            raise ValueError("Amount must be greater than 0")
        return v

    @field_validator("amount_type")
    @classmethod
    def validate_amount_type(cls, v):
        allowed = {"FIXED", "VARIABLE"}
        if v not in allowed:
            raise ValueError(f"amount_type must be one of {allowed}")
        return v

    @field_validator("frequency")
    @classmethod
    def validate_frequency(cls, v):
        allowed = {"DAILY", "WEEKLY", "MONTHLY", "FORTNIGHTLY", "BIMONTHLY", "QUARTERLY", "HALFYEARLY", "YEARLY", "ON_DEMAND"}
        if v not in allowed:
            raise ValueError(f"frequency must be one of {allowed}")
        return v

    @field_validator("method")
    @classmethod
    def validate_method(cls, v):
        allowed = {"upi", "emandate", "card"}
        if v not in allowed:
            raise ValueError(f"method must be one of {allowed}")
        return v


class RazorpayPaymentPayload(RazorpayPayer):
    amount: int = Field(..., ge=100)       # paise; Razorpay's minimum is Rs 1


# ── Endpoints ──────────────────────────────────────────────────────────────────

@router.post("/setup")
def setup_subscription(
    body: RazorpaySetupPayload = Body(...),
    app: App = Depends(get_app),
    db: Session = Depends(get_db),
):
    amount = body.amount
    if amount is None:
        raise HTTPException(status_code=400, detail="amount is required")
    if amount > body.max_amount:
        # Razorpay refuses a UPI authorisation order larger than the token's max_amount,
        # and every later collection charges `amount` against that same ceiling.
        raise HTTPException(status_code=400, detail="amount must not exceed max_amount")

    if body.first_amount is not None and body.first_amount > body.max_amount:
        raise HTTPException(status_code=400, detail="first_amount must not exceed max_amount")
    if body.first_amount is not None and not body.trial_days:
        # without a trial the authorisation payment pays the first cycle, so it must be `amount`
        raise HTTPException(status_code=400, detail="first_amount needs trial_days")
    trail_days = body.trial_days or body.trail_days or 0
    first_amount = body.first_amount or amount

    now_s = int(time.time())
    ten_years_s = 10 * 365 * 24 * 60 * 60

    subscription_id = uuid4().hex[:24]

    detail = _get_razorpay_detail(app.id, db)
    handler = get_handler(detail)

    try:
        customer = handler.create_customer(
            name=body.name,
            contact=f"+91{body.phone_number}",
            email=body.email,
            notes=billing.razorpay_notes(body.notes, app_id=app.id, subscription_id=subscription_id),
        )
    except RazorpayException as e:
        logger.error(f"razorpay create_customer failed for app {app.id}: {e}")
        raise HTTPException(status_code=502, detail=f"Razorpay error: {e}")

    customer_id = customer.get("id")

    token_params = {
        "max_amount": body.max_amount,
        "expire_at": now_s + ten_years_s,
    }
    if body.method == "upi":
        # NPCI allows only one debit per cycle on fixed-frequency UPI mandates (e.g. monthly).
        # A paid trial debits first_amount at setup and collects amount days later in the same
        # cycle, so trial mandates must register as_presented while autorev schedules the cycle.
        token_params["frequency"] = (
            "as_presented" if trail_days > 0 else billing.UPI_TOKEN_FREQUENCY[body.frequency]
        )

    sub = RazorpaySubscription(
        id=subscription_id,
        app_id=app.id,
        phone_number=body.phone_number,
        name=body.name,
        email=body.email,
        amount=amount,
        max_amount=body.max_amount,
        amount_type=body.amount_type,
        frequency=body.frequency,
        method=body.method,
        trail_days=trail_days,
        external_ref=body.external_ref,
        notes=body.notes,
        expire_at=(now_s + ten_years_s) * 1000,
        razorpay_customer_id=customer_id,
        state="INITIATED",
    )

    try:
        order = handler.create_authorization_order(
            customer_id=customer_id,
            amount=first_amount,
            method=body.method,
            token_params=token_params,
            notes=billing.razorpay_notes(body.notes, app_id=app.id, subscription_id=subscription_id),
        )
        sub.razorpay_order_id = order.get("id")
        sub.state = "AUTHORIZATION_PENDING"
        db.add(sub)
        db.commit()
        return {
            "subscription_id": sub.id,
            "external_ref": sub.external_ref,
            # public: what Razorpay Checkout on the device opens the order with
            "razorpay_key_id": detail.razorpay_key_id if detail else None,
            "razorpay_customer_id": customer_id,
            "razorpay_order_id": order.get("id"),
            "amount": order.get("amount", first_amount),
            "currency": order.get("currency", "INR"),
        }
    except FastAPIHTTPException:
        raise
    except RazorpayException as e:
        db.rollback()
        logger.error(f"setup_subscription failed for app {app.id}: {e}")
        raise HTTPException(status_code=502, detail=f"Razorpay error: {e}")
    except Exception as e:
        db.rollback()
        logger.error(f"setup_subscription unexpected error: {e}")
        raise HTTPException(status_code=500, detail="Payment setup failed")


@router.get("/status/{subscription_id}")
def subscription_status(
    subscription_id: str,
    app: App = Depends(get_app),
    db: Session = Depends(get_db),
):
    sub = db.query(RazorpaySubscription).filter(
        RazorpaySubscription.id == subscription_id,
        RazorpaySubscription.app_id == app.id,
    ).first()
    if not sub:
        raise HTTPException(status_code=404, detail="Subscription not found")

    handler = get_handler(_get_razorpay_detail(app.id, db))
    try:
        order = handler.fetch_order(sub.razorpay_order_id) if sub.razorpay_order_id else {}
    except RazorpayException as e:
        raise HTTPException(status_code=502, detail=str(e))

    before = sub.state
    if order.get("status") == "paid" and not sub.razorpay_token_id:
        try:
            token_id = billing.token_for_order(handler, sub)
            if token_id:
                billing.activate(sub, token_id)
        except RazorpayException as e:
            logger.error(f"razorpay token lookup failed for {sub.id}: {e}")
    db.commit()
    if sub.state != before:
        billing.announce(db, changed=[sub])

    return JSONResponse(content={
        "subscription_id": sub.id,
        "external_ref": sub.external_ref,
        "state": sub.state,
        "razorpay_order_status": order.get("status"),
        "razorpay_token_id": sub.razorpay_token_id,
        **_paid_up(sub),
    })


def _paid_up(sub: RazorpaySubscription) -> dict:
    """The fields an integration gates access on."""
    return {
        "next_payment_date": billing.epoch_ms_to_date(sub.next_payment_date).isoformat() if sub.next_payment_date else None,
        "last_payment_status": sub.last_payment_status,
        "subscription_validity_end_date": billing.validity_end_date(sub),
    }


# ── One-time payments ──────────────────────────────────────────────────────────

@router.post("/payments")
def create_payment(
    body: RazorpayPaymentPayload = Body(...),
    app: App = Depends(get_app),
    db: Session = Depends(get_db),
):
    """Start a one-time payment: a Razorpay order the payer pays once in Checkout. No mandate."""
    detail = _get_razorpay_detail(app.id, db)
    handler = get_handler(detail)
    payment_id = uuid4().hex[:24]
    try:
        order = handler.create_payment_order(
            amount=body.amount,
            notes=billing.razorpay_notes(body.notes, app_id=app.id, payment_ref=payment_id),
        )
    except RazorpayException as e:
        logger.error(f"razorpay create_payment_order failed for app {app.id}: {e}")
        raise HTTPException(status_code=502, detail=f"Razorpay error: {e}")
    payment = RazorpayPayment(
        id=payment_id,
        app_id=app.id,
        phone_number=body.phone_number,
        name=body.name,
        email=body.email,
        external_ref=body.external_ref,
        notes=body.notes,
        amount=body.amount,
        state="PENDING",
        razorpay_order_id=order["id"],
    )
    db.add(payment)
    db.commit()
    return {**webhooks.razorpay_payment_payload(payment), "razorpay_key_id": detail.razorpay_key_id}


@router.get("/payments/{payment_id}")
def payment_status(
    payment_id: str,
    app: App = Depends(get_app),
    db: Session = Depends(get_db),
):
    """A one-time payment's state; while PENDING, Razorpay is asked first."""
    payment = db.query(RazorpayPayment).filter(
        RazorpayPayment.id == payment_id, RazorpayPayment.app_id == app.id
    ).first()
    if not payment:
        raise HTTPException(status_code=404, detail="Payment not found")
    if payment.state == "PENDING":
        handler = get_handler(_get_razorpay_detail(app.id, db))
        try:
            order = handler.fetch_order(payment.razorpay_order_id)
            if order.get("status") == "paid":
                items = handler.fetch_order_payments(payment.razorpay_order_id).get("items", [])
                captured = next((i.get("id") for i in items if i.get("status") == "captured"), None)
                _mark_paid(db, payment, captured)
        except RazorpayException as e:
            raise HTTPException(status_code=502, detail=f"Razorpay error: {e}")
    return webhooks.razorpay_payment_payload(payment)


def _mark_paid(db: Session, payment: RazorpayPayment, razorpay_payment_id: Optional[str]) -> None:
    """Record the capture and announce it. Safe to repeat: the webhook claim is unique."""
    if payment.state != "PAID":
        payment.state = "PAID"
        payment.paid_at = datetime.now(timezone.utc)
    if razorpay_payment_id and not payment.razorpay_payment_id:
        payment.razorpay_payment_id = razorpay_payment_id
    db.commit()
    billing.announce(db, paid=[payment])


@router.get("/{phone_number}/subscriptions")
def user_subscriptions(
    phone_number: str,
    app: App = Depends(get_app),
    db: Session = Depends(get_db),
):
    subs = (
        db.query(RazorpaySubscription)
        .filter(RazorpaySubscription.app_id == app.id, RazorpaySubscription.phone_number == phone_number)
        .order_by(RazorpaySubscription.created_at.desc())
        .all()
    )
    if not subs:
        raise HTTPException(status_code=404, detail="No subscriptions found")

    sub_ids = [s.id for s in subs]
    txns = (
        db.query(RazorpayTransaction)
        .filter(RazorpayTransaction.subscription_id.in_(sub_ids))
        .all()
    )
    txns_by_sub = {}
    for t in txns:
        txns_by_sub.setdefault(t.subscription_id, []).append({
            "id": t.id,
            "amount": t.amount,
            "state": t.state,
            "razorpay_payment_id": t.razorpay_payment_id,
            "created_at": t.created_at.isoformat(),
        })

    result = []
    for s in subs:
        result.append({
            "id": s.id,
            "phone_number": s.phone_number,
            "name": s.name,
            "email": s.email,
            "external_ref": s.external_ref,
            "amount": s.amount,
            "frequency": s.frequency,
            "state": s.state,
            "next_payment_date": s.next_payment_date,
            "total_payments": s.total_payments,
            "created_at": s.created_at.isoformat(),
            "txns": txns_by_sub.get(s.id, []),
        })
    return JSONResponse(content={"subscriptions": result})


# When a number holds several subscriptions, the one that answers "is this
# customer paid up?": a collecting one first, then one that stopped collecting
# (its paid period may not have run out), then the newest of the rest.
_STATUS_PREFERENCE = {"ACTIVE": 0, "HALTED": 1, "CANCELLED": 2}


@router.get("/{phone_number}/status")
def user_subscription_status(
    phone_number: str,
    app: App = Depends(get_app),
    db: Session = Depends(get_db),
):
    subs = (
        db.query(RazorpaySubscription)
        .filter(RazorpaySubscription.app_id == app.id, RazorpaySubscription.phone_number == phone_number)
        .order_by(RazorpaySubscription.created_at.desc())
        .limit(50)
        .all()
    )
    if not subs:
        return JSONResponse(content={"state": "NOT_FOUND"})
    sub = min(subs, key=lambda s: _STATUS_PREFERENCE.get(s.state, 3))  # stable: newest within a rank
    return JSONResponse(content={"subscription_id": sub.id, "state": sub.state, **_paid_up(sub)})


_COLLECTION_WITHDRAWN = (
    "AutoRev collects Razorpay subscriptions itself as they come due. "
    "Use GET /status/{subscription_id} or GET /{phone_number}/status to follow one."
)


@router.post("/notify-redemption/{subscription_id}", deprecated=True)
def notify_redemption(subscription_id: str, app: App = Depends(get_app)):
    logger.warning(f"app={app.id} called withdrawn razorpay notify-redemption for {subscription_id}")
    raise HTTPException(status_code=410, detail=_COLLECTION_WITHDRAWN)


@router.post("/execute-redemption/{merchant_order_id}", deprecated=True)
def execute_redemption(merchant_order_id: str, app: App = Depends(get_app)):
    logger.warning(f"app={app.id} called withdrawn razorpay execute-redemption for {merchant_order_id}")
    raise HTTPException(status_code=410, detail=_COLLECTION_WITHDRAWN)


@router.get("/redemption-order-status/{merchant_order_id}")
def redemption_order_status(
    merchant_order_id: str,
    app: App = Depends(get_app),
    db: Session = Depends(get_db),
):
    txn = (
        db.query(RazorpayTransaction)
        .join(RazorpaySubscription)
        .filter(RazorpayTransaction.id == merchant_order_id, RazorpaySubscription.app_id == app.id)
        .first()
    )
    if not txn:
        raise HTTPException(status_code=404, detail="Transaction not found")
    return JSONResponse(content={"state": txn.state, "razorpay_payment_id": txn.razorpay_payment_id})


@router.post("/revoke/{subscription_id}")
def revoke_subscription(
    subscription_id: str,
    app: App = Depends(get_app),
    db: Session = Depends(get_db),
):
    """Cancel the subscription's token at Razorpay. Terminal: nothing more can be collected."""
    sub = db.query(RazorpaySubscription).filter(
        RazorpaySubscription.id == subscription_id,
        RazorpaySubscription.app_id == app.id,
    ).first()
    if not sub:
        raise HTTPException(status_code=404, detail="Subscription not found")
    # A failed checkout can still be paid late, so it can be closed too; a rejected mandate can't
    if sub.state == "CANCELLED" or (sub.state == "FAILED" and sub.razorpay_token_id):
        raise HTTPException(status_code=409, detail=f"Subscription is already {sub.state}")

    if sub.razorpay_token_id:
        handler = get_handler(_get_razorpay_detail(app.id, db))
        try:
            handler.cancel_token(sub.razorpay_customer_id, sub.razorpay_token_id, sub.method)
        except RazorpayException as e:
            raise HTTPException(status_code=502, detail=f"Razorpay error: {e}")
    # Without a token there is no mandate yet; cancelling only stops the setup.
    sub.state = "CANCELLED"
    db.commit()
    billing.announce(db, changed=[sub])
    return JSONResponse(content={"subscription_id": sub.id, "external_ref": sub.external_ref, "state": sub.state})


# ── Webhook ────────────────────────────────────────────────────────────────────

@router.post("/webhook")
async def razorpay_webhook(
    app_id: str = Path(...),
    x_razorpay_signature: str = Header(None, alias="X-Razorpay-Signature"),
    request: Request = None,
    db: Session = Depends(get_db),
):
    """Razorpay's events for this app's Razorpay account. Every branch is idempotent:
    Razorpay redelivers, and an event that changes nothing is acknowledged all the same.

    Razorpay webhooks belong to the account, not to an app, so one registered webhook (any
    one app's URL) serves every app using the same key id: events are matched against all
    of those apps' subscriptions, by the order or token they name, and each change is
    announced to the app that owns the subscription. Registering several apps' URLs on one
    account still works; the second delivery of an event changes nothing."""
    app = db.query(App).filter(App.id == app_id).first()
    if not app:
        raise HTTPException(status_code=404, detail="App not found")
    detail = _get_razorpay_detail(app.id, db)
    secret = detail.razorpay_webhook_secret if detail else None
    if not secret:
        raise HTTPException(status_code=400, detail="Razorpay webhook secret not configured for this app")

    raw_body = await request.body()
    if not RazorpayAPIHandler.verify_webhook_signature(raw_body, x_razorpay_signature, secret):
        raise HTTPException(status_code=401, detail="Invalid webhook signature")
    account_apps = _account_app_ids(db, app.id, detail)

    event = await request.json()
    event_type = event.get("event")
    payload = event.get("payload", {})
    payment = payload.get("payment", {}).get("entity", {})
    order_id = payment.get("order_id") or payload.get("order", {}).get("entity", {}).get("id")

    one_time = db.query(RazorpayPayment).filter(
        RazorpayPayment.app_id.in_(account_apps), RazorpayPayment.razorpay_order_id == order_id
    ).first() if order_id else None
    if one_time:
        # authorized is followed by captured (orders auto-capture); after failed the payer can retry
        if event_type in ("payment.captured", "order.paid"):
            _mark_paid(db, one_time, payment.get("id"))

    elif event_type in ("payment.authorized", "order.paid", "payment.captured", "payment.failed") and order_id:
        txn = (
            db.query(RazorpayTransaction)
            .join(RazorpaySubscription)
            .filter(RazorpaySubscription.app_id.in_(account_apps), RazorpayTransaction.razorpay_order_id == order_id)
            .first()
        )
        announcement = {}
        if txn:
            if event_type in ("payment.captured", "order.paid"):
                sub = txn.subscription
                announcement = {"advanced": [(sub, sub.next_payment_date)], "changed": [sub]}
                billing.apply_success(txn, payment.get("id"))
            elif event_type == "payment.failed":
                billing.apply_failure(txn)
                announcement = {"failed": [txn]}
            # payment.authorized alone changes nothing: charge orders auto-capture.
        elif event_type != "payment.failed":
            # Not a collection: the customer's authorisation payment for a new mandate.
            sub = db.query(RazorpaySubscription).filter(
                RazorpaySubscription.app_id.in_(account_apps),
                RazorpaySubscription.razorpay_order_id == order_id,
            ).first()
            if sub:
                billing.record_first_payment(sub, payment)
            if sub and sub.state in billing.ACTIVATABLE_STATES:
                token_id = payment.get("token_id")
                if not token_id:
                    try:
                        token_id = billing.token_for_order(get_handler(_get_razorpay_detail(sub.app_id, db)), sub)
                    except RazorpayException as e:
                        logger.error(f"webhook token lookup failed for {sub.id}: {e}")
                if billing.can_activate(sub, token_id):
                    billing.activate(sub, token_id)
                    announcement = {"changed": [sub]}
        db.commit()
        if announcement:
            billing.announce(db, **announcement)

    elif event_type in ("token.confirmed", "token.rejected", "token.cancelled", "token.paused"):
        token = payload.get("token", {}).get("entity", {})
        sub = _sub_for_token(db, account_apps, token)
        if sub:
            if event_type == "token.confirmed" and billing.can_activate(sub, token["id"]):
                billing.activate(sub, token["id"])
            elif event_type in ("token.paused", "token.confirmed"):
                # Paused by the customer in their UPI app; Razorpay sends confirmed again on resuming.
                if sub.state == "ACTIVE" and sub.razorpay_token_id == token["id"]:
                    billing.record_paused(sub, event_type == "token.paused")
            elif event_type == "token.rejected" and sub.state != "CANCELLED":
                sub.state = "FAILED"
                sub.razorpay_token_id = token["id"]  # so a late report of its payment can't activate it
            elif event_type == "token.cancelled":
                # Cancelled by the customer in their UPI app, at the bank, or by us.
                sub.state = "CANCELLED"
            db.commit()
            billing.announce(db, changed=[sub])

    return JSONResponse(content={"status": "ok"})


def _account_app_ids(db: Session, app_id: str, detail) -> list[str]:
    """This app and every other app on the same Razorpay account (same key id)."""
    if not detail or not detail.razorpay_key_id:
        return [app_id]
    ids = [
        r.app_id for r in db.query(RazorpayApp.app_id)
        .filter(RazorpayApp.razorpay_key_id == detail.razorpay_key_id).all()
    ]
    return ids or [app_id]


def _sub_for_token(db: Session, app_ids: list[str], token: dict) -> Optional[RazorpaySubscription]:
    """The subscription a token.* event is about: the one holding the token, else the only
    subscription of that customer still waiting for authorisation.

    Razorpay customers are per account (created with fail_existing=0), so the same person
    signing up in two apps on one account is one customer. When more than one signup of
    that customer is pending there is no telling which the token is for: answer None
    rather than guess. The payment event, which names the order, activates the right one."""
    token_id, customer_id = token.get("id"), token.get("customer_id")
    if not token_id:
        return None
    sub = db.query(RazorpaySubscription).filter(
        RazorpaySubscription.app_id.in_(app_ids),
        RazorpaySubscription.razorpay_token_id == token_id,
    ).first()
    if sub or not customer_id:
        return sub
    pending = (
        db.query(RazorpaySubscription)
        .filter(
            RazorpaySubscription.app_id.in_(app_ids),
            RazorpaySubscription.razorpay_customer_id == customer_id,
            # expired and failed ones too: they can still be paid, so they count when telling signups apart
            RazorpaySubscription.state.in_(billing.ACTIVATABLE_STATES),
        )
        .limit(2)
        .all()
    )
    return pending[0] if len(pending) == 1 else None
