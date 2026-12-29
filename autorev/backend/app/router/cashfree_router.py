"""Cashfree integration routes: /api/v1/{app_id}/cashfree/*

Mirrors app.router.razorpay_router so AppJs Studio can dispatch identically to either gateway.
"""
import json
import logging
import time
from datetime import datetime, timedelta, timezone
from typing import Optional
from uuid import uuid4

from fastapi import APIRouter, Body, Depends, HTTPException, Request
from fastapi.responses import JSONResponse
from pydantic import BaseModel, EmailStr, Field, field_validator
from sqlalchemy.orm import Session

from app import cashfree_billing as billing
from app.api_handler.cashfree import CashfreeAPIHandler, CashfreeException, get_handler, rupees_to_paise
from app.database import get_db
from app.models import App, CashfreeApp, CashfreePayment, CashfreeSubscription, CashfreeTransaction
from app.router.razorpay_router import get_app

logger = logging.getLogger("autorev.cashfree")

router = APIRouter(prefix="/api/v1/{app_id}/cashfree", tags=["cashfree"])


def _get_cashfree_detail(app_id: str, db: Session) -> CashfreeApp:
    return db.query(CashfreeApp).filter(CashfreeApp.app_id == app_id).first()


class CashfreePayer(BaseModel):
    name: str
    email: EmailStr
    phone_number: str
    external_ref: Optional[str] = Field(None, max_length=200)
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
            if len(value) > 250:
                raise ValueError("note values must be at most 250 characters")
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


class CashfreeSetupPayload(CashfreePayer):
    amount: Optional[int] = None
    max_amount: int
    amount_type: Optional[str] = "FIXED"
    frequency: Optional[str] = "MONTHLY"
    method: Optional[str] = "upi"
    trail_days: Optional[int] = None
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
        if v not in {"FIXED", "VARIABLE"}:
            raise ValueError("amount_type must be FIXED or VARIABLE")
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
        if v not in {"upi", "emandate", "card"}:
            raise ValueError("method must be upi, emandate, or card")
        return v


class CashfreePaymentPayload(CashfreePayer):
    amount: int = Field(..., ge=100)


# ── Subscription Setup / Status / Revoke ──────────────────────────────────────

@router.post("/setup")
def setup_subscription(
    body: CashfreeSetupPayload = Body(...),
    app: App = Depends(get_app),
    db: Session = Depends(get_db),
):
    amount = body.amount
    if amount is None:
        raise HTTPException(status_code=400, detail="amount is required")
    if amount > body.max_amount:
        raise HTTPException(status_code=400, detail="amount must not exceed max_amount")
    if body.first_amount is not None and body.first_amount > body.max_amount:
        raise HTTPException(status_code=400, detail="first_amount must not exceed max_amount")
    if body.first_amount is not None and not body.trial_days:
        raise HTTPException(status_code=400, detail="first_amount needs trial_days")

    trail_days = body.trial_days or body.trail_days or 0
    first_amount = body.first_amount or amount
    now_dt = datetime.now(timezone.utc)
    expire_dt = (now_dt + timedelta(days=365 * 10)).astimezone(billing.IST).replace(microsecond=0)
    subscription_id = f"cfsub_{uuid4().hex[:18]}"

    detail = _get_cashfree_detail(app.id, db)
    handler = get_handler(detail)

    tags = billing.cashfree_tags(body.notes, app_id=app.id, subscription_id=subscription_id)
    plan_name = (body.notes or {}).get("plan") or f"{app.name} Plan"

    sub = CashfreeSubscription(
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
        expire_at=int(expire_dt.timestamp() * 1000),
        state="INITIATED",
    )

    try:
        resp = handler.create_subscription(
            subscription_id=subscription_id,
            name=body.name,
            email=body.email,
            phone=body.phone_number,
            max_amount_paise=body.max_amount,
            first_amount_paise=first_amount,
            expire_at_iso=expire_dt.isoformat(),
            plan_name=plan_name,
            method=body.method or "upi",
            notes=tags,
        )
    except CashfreeException as e:
        logger.error("cashfree create_subscription failed for app %s: %s", app.id, e)
        raise HTTPException(status_code=502, detail=f"Cashfree error: {e}")

    sub.cf_subscription_id = str(resp.get("cf_subscription_id")) if resp.get("cf_subscription_id") else None
    sub.subscription_session_id = resp.get("subscription_session_id")
    sub.state = "AUTHORIZATION_PENDING"
    db.add(sub)
    db.commit()

    return {
        "subscription_id": sub.id,
        "external_ref": sub.external_ref,
        "environment": handler.environment,
        "cf_subscription_id": sub.cf_subscription_id,
        "subscription_session_id": sub.subscription_session_id,
        "amount": first_amount,
        "currency": "INR",
    }


def _status_body(sub: CashfreeSubscription) -> dict:
    next_date = (
        billing.epoch_ms_to_date(sub.next_payment_date).isoformat()
        if sub.next_payment_date
        else None
    )
    return {
        "gateway": "cashfree",
        "subscription_id": sub.id,
        "external_ref": sub.external_ref,
        "state": sub.state,
        "amount": sub.amount,
        "max_amount": sub.max_amount,
        "frequency": sub.frequency,
        "method": sub.method,
        "next_payment_date": next_date,
        "subscription_validity_end_date": billing.validity_end_date(sub),
        "total_payments": sub.total_payments or 0,
        "last_payment_status": sub.last_payment_status,
        "cf_subscription_id": sub.cf_subscription_id,
        "trail_days": sub.trail_days or 0,
    }


@router.get("/status/{subscription_id}")
def subscription_status(
    subscription_id: str,
    app: App = Depends(get_app),
    db: Session = Depends(get_db),
):
    sub = (
        db.query(CashfreeSubscription)
        .filter(CashfreeSubscription.id == subscription_id, CashfreeSubscription.app_id == app.id)
        .first()
    )
    if not sub:
        raise HTTPException(status_code=404, detail="Subscription not found")

    if sub.state in billing.UNPAID_STATES:
        detail = _get_cashfree_detail(app.id, db)
        if detail and detail.cashfree_client_id and detail.cashfree_client_secret:
            handler = get_handler(detail)
            try:
                remote = handler.fetch_subscription(sub.id)
            except CashfreeException as e:
                logger.info("cashfree status poll failed for %s: %s", sub.id, e)
            else:
                changed = billing.apply_remote_subscription(sub, remote)
                db.commit()
                if changed:
                    billing.announce(db, changed=[sub])

    return _status_body(sub)


@router.post("/revoke/{subscription_id}")
def revoke_subscription(
    subscription_id: str,
    app: App = Depends(get_app),
    db: Session = Depends(get_db),
):
    sub = (
        db.query(CashfreeSubscription)
        .filter(CashfreeSubscription.id == subscription_id, CashfreeSubscription.app_id == app.id)
        .first()
    )
    if not sub:
        raise HTTPException(status_code=404, detail="Subscription not found")

    if sub.state == "CANCELLED":
        return _status_body(sub)

    detail = _get_cashfree_detail(app.id, db)
    handler = get_handler(detail)
    try:
        handler.cancel_subscription(sub.id)
    except CashfreeException as e:
        # Already cancelled/expired remotely is idempotent.
        if e.status_code not in (400, 404, 409):
            raise HTTPException(status_code=502, detail=f"Cashfree error: {e}")

    sub.state = "CANCELLED"
    db.commit()
    billing.announce(db, changed=[sub])
    return _status_body(sub)


# ── One-Time Payments (Top-Ups) ───────────────────────────────────────────────

@router.post("/payments")
def create_payment(
    body: CashfreePaymentPayload = Body(...),
    app: App = Depends(get_app),
    db: Session = Depends(get_db),
):
    payment_id = f"cfpay_{uuid4().hex[:18]}"
    detail = _get_cashfree_detail(app.id, db)
    handler = get_handler(detail)
    tags = billing.cashfree_tags(body.notes, app_id=app.id, payment_ref=payment_id)

    try:
        order = handler.create_order(
            order_id=payment_id,
            amount_paise=body.amount,
            customer_id=f"cust_{body.phone_number}",
            name=body.name,
            email=body.email,
            phone=body.phone_number,
            notes=tags,
        )
    except CashfreeException as e:
        logger.error("cashfree create_order failed for app %s: %s", app.id, e)
        raise HTTPException(status_code=502, detail=f"Cashfree error: {e}")

    payment = CashfreePayment(
        id=payment_id,
        app_id=app.id,
        phone_number=body.phone_number,
        name=body.name,
        email=body.email,
        external_ref=body.external_ref,
        notes=body.notes,
        amount=body.amount,
        state="PENDING",
        cf_order_id=str(order.get("cf_order_id")) if order.get("cf_order_id") else None,
        payment_session_id=order.get("payment_session_id"),
    )
    db.add(payment)
    db.commit()

    return {
        "payment_id": payment.id,
        "external_ref": payment.external_ref,
        "environment": handler.environment,
        "cf_order_id": payment.cf_order_id,
        "order_id": payment.id,
        "payment_session_id": payment.payment_session_id,
        "amount": payment.amount,
        "currency": "INR",
    }


def _payment_body(p: CashfreePayment) -> dict:
    return {
        "gateway": "cashfree",
        "payment_id": p.id,
        "external_ref": p.external_ref,
        "state": p.state,
        "amount": p.amount,
        "currency": "INR",
        "cf_order_id": p.cf_order_id,
        "cf_payment_id": p.cf_payment_id,
        "paid_at": p.paid_at.astimezone(billing.IST).isoformat() if p.paid_at else None,
    }


@router.get("/payments/{payment_id}")
def get_payment(
    payment_id: str,
    app: App = Depends(get_app),
    db: Session = Depends(get_db),
):
    p = (
        db.query(CashfreePayment)
        .filter(CashfreePayment.id == payment_id, CashfreePayment.app_id == app.id)
        .first()
    )
    if not p:
        raise HTTPException(status_code=404, detail="Payment not found")

    if p.state in ("PENDING", "FAILED", "EXPIRED"):
        detail = _get_cashfree_detail(app.id, db)
        if detail and detail.cashfree_client_id and detail.cashfree_client_secret:
            handler = get_handler(detail)
            try:
                order = handler.fetch_order(p.id)
                if (order.get("order_status") or "").upper() == "PAID":
                    items = handler.fetch_order_payments(p.id)
                    captured = next(
                        (str(i.get("cf_payment_id")) for i in items if (i.get("payment_status") or "").upper() in billing.CF_PAY_SUCCESS),
                        None,
                    )
                    if billing.settle_payment(p, cf_payment_id=captured):
                        db.commit()
                        billing.announce(db, paid=[p])
            except CashfreeException as e:
                logger.info("cashfree payment status poll failed for %s: %s", p.id, e)

    return _payment_body(p)


# ── Inbound Cashfree Webhook ──────────────────────────────────────────────────

@router.post("/webhook")
async def cashfree_webhook(app_id: str, request: Request, db: Session = Depends(get_db)):
    app = db.query(App).filter(App.id == app_id).first()
    if not app:
        raise HTTPException(status_code=404, detail="App not found")
    detail = _get_cashfree_detail(app.id, db)
    secret = (detail.cashfree_webhook_secret or detail.cashfree_client_secret) if detail else None
    if not secret:
        raise HTTPException(status_code=400, detail="Cashfree webhook secret not configured")

    raw_body = await request.body()
    timestamp = request.headers.get("x-webhook-timestamp", "")
    signature = request.headers.get("x-webhook-signature", "")
    if not CashfreeAPIHandler.verify_webhook_signature(raw_body, timestamp, signature, secret):
        raise HTTPException(status_code=401, detail="Invalid Cashfree webhook signature")

    try:
        payload = json.loads(raw_body.decode("utf-8"))
    except ValueError:
        raise HTTPException(status_code=400, detail="Invalid JSON payload")

    event_type = (payload.get("type") or "").upper()
    data = payload.get("data") or {}
    changed, advanced, failed, paid = [], [], [], []

    if event_type in ("SUBSCRIPTION_STATUS_CHANGED", "SUBSCRIPTION_AUTH_STATUS"):
        sub_details = data.get("subscription_details") or {}
        sub_id = sub_details.get("subscription_id")
        cf_sub_id = sub_details.get("cf_subscription_id")
        sub = None
        if sub_id:
            sub = db.query(CashfreeSubscription).filter(
                CashfreeSubscription.id == sub_id, CashfreeSubscription.app_id == app.id
            ).first()
        if not sub and cf_sub_id:
            sub = db.query(CashfreeSubscription).filter(
                CashfreeSubscription.cf_subscription_id == str(cf_sub_id), CashfreeSubscription.app_id == app.id
            ).first()
        if sub:
            remote_like = {
                "subscription_status": sub_details.get("subscription_status"),
                "cf_subscription_id": cf_sub_id,
                "authorization_details": data.get("authorization_details") or {},
            }
            if billing.apply_remote_subscription(sub, remote_like):
                db.commit()
                changed.append(sub)

    elif event_type in ("SUBSCRIPTION_PAYMENT_SUCCESS", "SUBSCRIPTION_PAYMENT_FAILED", "SUBSCRIPTION_PAYMENT_CANCELLED"):
        sub_details = data.get("subscription_details") or {}
        pay_details = data.get("payment_details") or {}
        sub_id = sub_details.get("subscription_id")
        pay_id = pay_details.get("payment_id")
        cf_pay_id = pay_details.get("cf_payment_id")

        txn = None
        if pay_id:
            txn = db.query(CashfreeTransaction).filter(CashfreeTransaction.id == pay_id).first()
        if not txn and cf_pay_id:
            txn = db.query(CashfreeTransaction).filter(CashfreeTransaction.cf_payment_id == str(cf_pay_id)).first()
        if txn and txn.subscription.app_id == app.id:
            prev_due = txn.subscription.next_payment_date
            prev_state = txn.subscription.state
            txn.response_payload = payload
            if event_type == "SUBSCRIPTION_PAYMENT_SUCCESS":
                billing.apply_success(txn, str(cf_pay_id) if cf_pay_id else None)
                db.commit()
                advanced.append((txn.subscription, prev_due))
                if prev_state != txn.subscription.state:
                    changed.append(txn.subscription)
            else:
                billing.apply_failure(txn)
                db.commit()
                failed.append(txn)
        elif sub_id and event_type == "SUBSCRIPTION_PAYMENT_SUCCESS":
            # Authorisation payment reported via SUBSCRIPTION_PAYMENT_SUCCESS before SUBSCRIPTION_STATUS_CHANGED
            sub = db.query(CashfreeSubscription).filter(
                CashfreeSubscription.id == sub_id, CashfreeSubscription.app_id == app.id
            ).first()
            if sub and sub.state in billing.ACTIVATABLE_STATES:
                amt = rupees_to_paise(pay_details.get("payment_amount")) if pay_details.get("payment_amount") is not None else None
                if billing.activate(
                    sub,
                    cf_subscription_id=sub_details.get("cf_subscription_id"),
                    first_payment_id=str(cf_pay_id or pay_id or f"cf_auth_{sub.id}"),
                    first_amount_paise=amt,
                ):
                    db.commit()
                    changed.append(sub)

    elif event_type in ("PAYMENT_SUCCESS_WEBHOOK", "PAYMENT_FAILED_WEBHOOK", "PAYMENT_USER_DROPPED_WEBHOOK"):
        order_details = data.get("order") or {}
        pay_details = data.get("payment") or {}
        order_id = order_details.get("order_id")
        cf_pay_id = pay_details.get("cf_payment_id")
        if order_id:
            p = db.query(CashfreePayment).filter(
                CashfreePayment.id == order_id, CashfreePayment.app_id == app.id
            ).first()
            if p:
                if event_type == "PAYMENT_SUCCESS_WEBHOOK":
                    if billing.settle_payment(p, cf_payment_id=str(cf_pay_id) if cf_pay_id else None):
                        db.commit()
                        paid.append(p)
                elif p.state == "PENDING":
                    p.state = "FAILED"
                    db.commit()

    billing.announce(db, changed=changed, advanced=advanced, failed=failed, paid=paid)
    return JSONResponse({"status": "ok", "event": event_type})
