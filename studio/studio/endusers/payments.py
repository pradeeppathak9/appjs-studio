"""App users buying plans, through autorev (../autorev).

autorev holds the gateway credentials, sets up the payer's mandate and collects every cycle. Studio
starts a checkout through it, then turns what autorev reports into subscriptions and credits:

  * checkout     create a `payment_orders` row, ask autorev to set up the mandate, and hand the client
                 what its gateway SDK needs (Razorpay Checkout: key id, order id, customer id)
  * order        the client polls this after checkout; while pending it asks autorev, so activation
                 works even where autorev's webhooks can't reach Studio (local development)
  * webhook      autorev's signed events: activated / next_payment_updated / halted / revoked /
                 payment_failed. Each delivery is applied once (payment_events.delivery_id).
  * cancel       revoke the mandate at autorev; the subscription runs to the end of the paid period
  * top-ups      one-time purchases of credits (studio/endusers/topups.py)
  * reconcile    a periodic sweep (the worker, `studio payments reconcile`, or the admin endpoint) that
                 asks autorev about what its webhooks should have told us: orders still pending, and
                 subscriptions whose paid period is ending or just ended. Abandoned checkouts become
                 `cancelled`; a late authorisation still activates them.

Only Razorpay is wired for now (autorev's PhonePe flow has no checkout here yet).

Dates. autorev reports `subscription_validity_end_date` (YYYY-MM-DD, IST): the day the payer is paid
up to, plus a grace period while it is still collecting. The Studio subscription's
`current_period_end` follows it (end of that day, IST), so access matches autorev's gate.
"""

from __future__ import annotations

import hashlib
import hmac
import json
import logging
import re
import time
import uuid
from dataclasses import dataclass
from datetime import UTC, date, datetime, timedelta, timezone
from uuid import UUID

import httpx
from sqlalchemy import and_, exists, func, or_, select, text, update
from sqlalchemy.exc import IntegrityError
from sqlalchemy.ext.asyncio import AsyncSession, async_sessionmaker
from sqlalchemy.orm import aliased

from studio.apps.service import AppService
from studio.config import Settings
from studio.db.tables import App, AppUser, PaymentEvent, PaymentOrder, Plan, Subscription
from studio.endusers.billing import (
    BillingService,
    convert_trial,
    had_trial,
    next_grant_after_extension,
    paid_trial,
    start_paid_trial,
    start_subscription,
    user_trial_hashes,
)
from studio.endusers.google_play import GATEWAY as GOOGLE_PLAY
from studio.endusers.google_play import GooglePlayBilling
from studio.endusers.topups import CreditTopUps
from studio.errors import ConflictError, NotFoundError, ServiceError, ValidationFailed

log = logging.getLogger(__name__)

IST = timezone(timedelta(hours=5, minutes=30))
EMAIL_RE = re.compile(r"^[^@\s]+@[^@\s]+\.[^@\s]+$")
# People who signed up by phone have no email, and Razorpay won't collect a renewal without one: theirs is
# made from the mobile number on our own domain, so nobody else ever gets their receipts.
PHONE_PAYER_EMAIL = "user-{mobile}@appjs.tech"
WEBHOOK_MAX_AGE_S = 60 * 60  # autorev retries for hours, but each attempt is signed afresh
REF_PREFIX = "studio:"
AUTOREV_GATEWAYS = ("razorpay", "cashfree")
RECONCILE_LOCK = 0x5A7D_0001  # pg advisory lock: one reconciliation at a time across workers


# Why an order that was paid after all started nothing (a subscription, an earlier trial or a deleted account
# is in the way). Its mandate must not go on charging: it is revoked at autorev, and until that works the
# order says UNUSED_REVOKING, which `reconcile` looks for.
UNUSED = "the user already has an active subscription"
UNUSED_REVOKING = "the user already has an active subscription; this payment's autopay is being cancelled"


class PaymentsUnavailable(ServiceError):
    status, code = 409, "payments_unavailable"


class GatewayError(ServiceError):
    status, code = 502, "payment_gateway_error"


class WebhookRejected(ServiceError):
    status, code = 401, "invalid_signature"


# ---- autorev ------------------------------------------------------------------------------------


class AutorevClient:
    """autorev's API for one autorev app (`Authorization: Bearer <api key>`)."""

    def __init__(self, http: httpx.AsyncClient, base_url: str, app_id: str, api_key: str, timeout: float):
        self.http, self.base, self.app_id, self.api_key, self.timeout = (
            http,
            base_url.rstrip("/"),
            app_id,
            api_key,
            timeout,
        )

    async def _call(self, method: str, path: str, body: dict | None = None) -> dict:
        url = f"{self.base}/api/v1/{self.app_id}{path}"
        try:
            r = await self.http.request(
                method,
                url,
                json=body,
                headers={"Authorization": f"Bearer {self.api_key}"},
                timeout=self.timeout,
            )
        except httpx.HTTPError as e:
            log.warning("autorev %s %s failed: %s", method, path, e)
            raise GatewayError("the payment service can't be reached; try again in a moment") from e
        if r.status_code >= 400:
            try:
                detail = r.json().get("detail")
            except ValueError:
                detail = None
            log.warning("autorev %s %s -> %s %s", method, path, r.status_code, detail)
            if r.status_code in (401, 404):
                raise PaymentsUnavailable("payments aren't set up for this app (autorev rejected its key)")
            raise GatewayError(str(detail or f"payment service error ({r.status_code})"))
        return r.json()

    async def config(self) -> dict:
        return await self._call("GET", "/config")

    async def setup(self, gateway: str, body: dict) -> dict:
        return await self._call("POST", f"/{gateway}/setup", body)

    async def status(self, gateway: str, subscription_id: str) -> dict:
        return await self._call("GET", f"/{gateway}/status/{subscription_id}")

    async def revoke(self, gateway: str, subscription_id: str) -> dict:
        return await self._call("POST", f"/{gateway}/revoke/{subscription_id}")

    async def payment(self, gateway: str, body: dict) -> dict:
        return await self._call("POST", f"/{gateway}/payments", body)

    async def payment_status(self, gateway: str, payment_id: str) -> dict:
        return await self._call("GET", f"/{gateway}/payments/{payment_id}")

    async def razorpay_setup(self, body: dict) -> dict:
        return await self.setup("razorpay", body)

    async def razorpay_status(self, subscription_id: str) -> dict:
        return await self.status("razorpay", subscription_id)

    async def razorpay_revoke(self, subscription_id: str) -> dict:
        return await self.revoke("razorpay", subscription_id)

    async def razorpay_payment(self, body: dict) -> dict:
        return await self.payment("razorpay", body)

    async def razorpay_payment_status(self, payment_id: str) -> dict:
        return await self.payment_status("razorpay", payment_id)


# autorev's collection cycles for a plan's billing period
FREQUENCY = {"week": "WEEKLY", "month": "MONTHLY", "year": "YEARLY"}

# How long before a trial's end to extend it while its first full payment is on the way (`_hold_trial`):
# several sweeps, and short enough that `current_period_end` is the trial's end until then.
TRIAL_HOLD_AHEAD = timedelta(hours=1)


def sign(secret: str, body: bytes) -> str:
    """autorev's X-Autorev-Signature: sha256=<HMAC-SHA256 of the raw body>."""
    return "sha256=" + hmac.new(secret.encode(), body, hashlib.sha256).hexdigest()


def validity_end(value: str | None) -> datetime | None:
    """autorev's paid-until date (YYYY-MM-DD, IST) as the end of that day."""
    if not value:
        return None
    try:
        d = date.fromisoformat(value)
    except ValueError:
        return None
    return datetime(d.year, d.month, d.day, tzinfo=IST) + timedelta(days=1)


def indian_mobile(raw: str | None) -> str | None:
    """10 digits starting 6-9 from "+91 98765 43210", "919876543210" or "9876543210"; else None."""
    digits = re.sub(r"\D", "", raw or "")
    if len(digits) == 12 and digits.startswith("91"):
        digits = digits[2:]
    return digits if re.fullmatch(r"[6-9]\d{9}", digits) else None


def payer_details(
    user: AppUser, name: str | None, email: str | None, phone: str | None
) -> tuple[str, str, str]:
    """The name, email and 10-digit mobile Razorpay needs: what the client sent, else the account's.
    With no email at all, `PHONE_PAYER_EMAIL` stands in (it is never saved on the account)."""
    name = (name or user.name or "").strip() or "Customer"
    mobile = indian_mobile(phone or user.phone)
    if mobile is None:
        raise ValidationFailed("enter your 10-digit mobile number", "phone")
    email = (email or user.email or "").strip() or PHONE_PAYER_EMAIL.format(mobile=mobile)
    if not EMAIL_RE.match(email):
        raise ValidationFailed("enter a valid email address", "email")
    return name, email, mobile


@dataclass
class Reconciled:
    """What one reconciliation pass did (for the log, the CLI and the admin endpoint)."""

    orders_checked: int = 0
    orders_activated: int = 0
    orders_failed: int = 0
    orders_abandoned: int = 0
    subscriptions_checked: int = 0
    subscriptions_renewed: int = 0
    subscriptions_stopped: int = 0
    mandates_revoked: int = 0  # revokes that had failed before
    topups_checked: int = 0
    topups_paid: int = 0
    topups_abandoned: int = 0
    errors: int = 0
    skipped: bool = False  # another worker holds the lock

    def changed(self) -> bool:
        return bool(
            self.orders_activated
            or self.orders_failed
            or self.orders_abandoned
            or self.subscriptions_renewed
            or self.subscriptions_stopped
            or self.mandates_revoked
            or self.topups_paid
            or self.topups_abandoned
            or self.errors
        )


@dataclass
class Checkout:
    order: PaymentOrder
    plan: Plan
    razorpay: dict | None = None
    cashfree: dict | None = None


def replaces(old: Subscription, old_plan: Plan, new_plan: Plan) -> bool:
    """A user on a paid plan can move up to an unlimited one without cancelling first. Only from a plan
    whose mandate we can end (Play manages its own)."""
    return new_plan.unlimited and not old_plan.unlimited and old.provider in (*AUTOREV_GATEWAYS, "manual")


# ---- the service --------------------------------------------------------------------------------


class PaymentService:
    def __init__(
        self,
        settings: Settings,
        sessions: async_sessionmaker[AsyncSession],
        http: httpx.AsyncClient,
        apps: AppService,
        billing: BillingService,
    ):
        self.settings, self.db, self.http, self.apps, self.billing = settings, sessions, http, apps, billing
        self.play = GooglePlayBilling(self)
        self.topups = CreditTopUps(self)

    def client(self, app: App) -> AutorevClient:
        creds = self.apps.autorev_credentials(app)
        if creds is None:
            raise PaymentsUnavailable("payments aren't set up for this app yet")
        return AutorevClient(self.http, self.settings.autorev_url, *creds, self.settings.autorev_timeout_s)

    # ---- checkout ---------------------------------------------------------------------------------
    async def checkout(
        self,
        app: App,
        user: AppUser,
        plan_id: UUID,
        *,
        method: str = "upi",
        name: str | None = None,
        email: str | None = None,
        phone: str | None = None,
        play_external_transaction_token: str | None = None,
        skip_trial: bool = False,
        replace_plan: bool = False,
    ) -> Checkout:
        """`replace_plan`: the user is on a paid plan and moves up to this unlimited one, at its full price.
        The old plan runs until the new one is paid, then ends and its mandate is revoked.

        `play_external_transaction_token`: the user picked Razorpay on Play's billing choice screen
        in the Play-installed app; the payment is reported to Google with it once it goes through."""
        if app.payment_provider not in AUTOREV_GATEWAYS:
            raise PaymentsUnavailable("payments aren't available in this app yet")
        gateway = app.payment_provider
        client = self.client(app)
        plan = await self.billing.plan(app.id, plan_id)
        if plan.status != "active":
            raise ValidationFailed("this plan is archived", "plan_id")
        if plan.price_minor <= 0:
            raise ValidationFailed("this plan is free; there is nothing to pay", "plan_id")

        name, email, mobile = payer_details(user, name, email, phone)

        async with self.db.begin() as s:
            active_cond = [
                Subscription.app_user_id == user.id,
                Subscription.status == "active",
                Subscription.provider != "trial",  # a free trial is replaced by what they buy
                Subscription.cancel_at_period_end.is_(False),
            ]
            if skip_trial:
                # upgrading early from a paid trial is allowed; the old mandate is revoked once this activates
                active_cond.append(Subscription.trial_ends_at.is_(None))
            running = (
                await s.execute(
                    select(Subscription, Plan)
                    .join(Plan, Plan.id == Subscription.plan_id)
                    .where(*active_cond)
                    .limit(1)
                )
            ).first()
            if running is not None:
                if not (replace_plan and replaces(*running, plan)):
                    raise ConflictError("you already have a subscription")
                skip_trial = True
            # a paid trial, once per sign-in identity (even after account deletion)
            account_hashes = user_trial_hashes(
                app.id, google_sub=user.google_sub, email=user.email, phone=user.phone
            )
            trial_days = (
                plan.trial_days
                if not skip_trial
                and paid_trial(plan)
                and not await had_trial(s, user.id, app_id=app.id, hashes=account_hashes)
                else None
            )
            amount = plan.trial_price_minor if trial_days else plan.price_minor
            order = PaymentOrder(
                id=uuid.uuid4(),
                app_id=app.id,
                app_user_id=user.id,
                plan_id=plan.id,
                gateway=gateway,
                amount_minor=amount,
                currency=plan.currency,
                status="pending",
                play_external_transaction_token=play_external_transaction_token,
                trial_days=trial_days,
            )
            s.add(order)

        try:
            setup = await client.setup(
                gateway,
                {
                    "name": name,
                    "email": email,
                    "phone_number": mobile,
                    "amount": plan.price_minor,
                    "max_amount": plan.price_minor,
                    "amount_type": "FIXED",
                    "frequency": FREQUENCY[plan.billing_period],
                    # a paid trial: the authorisation payment is the trial price, and the first
                    # collection of `amount` is due `trial_days` later
                    **({"first_amount": amount, "trial_days": trial_days} if trial_days else {}),
                    "method": method,
                    "external_ref": f"{REF_PREFIX}{order.id}",
                    # shown on the gateway dashboard with the customer, order and every charge
                    "notes": {
                        "app": app.slug,
                        "app_name": app.name[:256],
                        "plan": plan.slug,
                        "studio_order": str(order.id),
                        "studio_user": str(user.id),
                    },
                },
            )
        except ServiceError as e:
            await self._set_order(order.id, status="failed", error=e.message)
            raise

        if gateway == "cashfree":
            session_id = setup.get("subscription_session_id")
            if not session_id or not setup.get("subscription_id"):
                await self._set_order(order.id, status="failed", error="autorev returned no checkout details")
                raise GatewayError("the payment service returned no checkout details")
            order = await self._set_order(
                order.id,
                autorev_subscription_id=setup["subscription_id"],
                gateway_order_id=setup.get("cf_subscription_id") or setup["subscription_id"],
            )
            return Checkout(
                order=order,
                plan=plan,
                cashfree={
                    "environment": (setup.get("environment") or "SANDBOX").upper(),
                    "subscription_id": setup["subscription_id"],
                    "subscription_session_id": session_id,
                    "amount": int(setup.get("amount") or amount),
                    "currency": setup.get("currency") or plan.currency,
                    "name": name,
                    "email": email,
                    "phone": mobile,
                },
            )

        key_id = setup.get("razorpay_key_id")
        if not key_id or not setup.get("razorpay_order_id"):
            await self._set_order(order.id, status="failed", error="autorev returned no checkout details")
            raise GatewayError("the payment service returned no checkout details")
        order = await self._set_order(
            order.id,
            autorev_subscription_id=setup["subscription_id"],
            gateway_order_id=setup["razorpay_order_id"],
        )
        return Checkout(
            order=order,
            plan=plan,
            razorpay={
                "key_id": key_id,
                "order_id": setup["razorpay_order_id"],
                "customer_id": setup.get("razorpay_customer_id") or "",
                "amount": int(setup.get("amount") or amount),
                "currency": setup.get("currency") or plan.currency,
                "name": name,
                "email": email,
                "phone": mobile,
                "method": method,
            },
        )

    async def _set_order(self, order_id: UUID, **values) -> PaymentOrder:
        async with self.db.begin() as s:
            order = await s.get(PaymentOrder, order_id, with_for_update=True)
            for k, v in values.items():
                setattr(order, k, v)
            order.updated_at = func.now()
        async with self.db() as s:
            return await s.get(PaymentOrder, order_id)

    # ---- following an order -------------------------------------------------------------------------
    async def order(self, app: App, user: AppUser, order_id: UUID) -> tuple[PaymentOrder, Plan]:
        """The order, asking autorev first while it is pending."""
        async with self.db() as s:
            order = await s.get(PaymentOrder, order_id)
        if order is None or order.app_user_id != user.id or order.app_id != app.id:
            raise NotFoundError("order not found")
        if order.status == "pending" and order.autorev_subscription_id and order.gateway in AUTOREV_GATEWAYS:
            try:
                status = await self.client(app).status(order.gateway, order.autorev_subscription_id)
            except ServiceError as e:
                log.info("order %s: autorev status unavailable (%s)", order.id, e.message)
            else:
                await self._apply_state(app, order.autorev_subscription_id, status)
            async with self.db() as s:
                order = await s.get(PaymentOrder, order_id)
        async with self.db() as s:
            plan = await s.get(Plan, order.plan_id)
        return order, plan

    async def orders(self, app: App, user: AppUser, limit: int = 20) -> list[tuple[PaymentOrder, Plan]]:
        async with self.db() as s:
            rows = await s.execute(
                select(PaymentOrder, Plan)
                .join(Plan, Plan.id == PaymentOrder.plan_id)
                .where(PaymentOrder.app_user_id == user.id, PaymentOrder.app_id == app.id)
                .order_by(PaymentOrder.created_at.desc())
                .limit(min(max(limit, 1), 100))
            )
            return [(o, p) for o, p in rows]

    # ---- cancelling ---------------------------------------------------------------------------------
    async def cancel(self, app: App, user: AppUser) -> Subscription:
        """Stop renewing: revoke the mandate at autorev. The subscription (and its monthly credits)
        lasts to the end of the period already paid for."""
        async with self.db() as s:
            sub = await s.scalar(
                select(Subscription).where(
                    Subscription.app_user_id == user.id,
                    Subscription.status == "active",
                    Subscription.provider.in_((*AUTOREV_GATEWAYS, GOOGLE_PLAY)),
                )
            )
        if sub is None:
            raise NotFoundError("you have no paid subscription to cancel")
        if sub.provider == GOOGLE_PLAY:
            await self.play.cancel(app, sub)
        elif not sub.cancel_at_period_end and sub.provider_ref:
            try:
                await self.client(app).revoke(sub.provider, sub.provider_ref)
            except GatewayError as e:
                if "already" not in e.message:  # autorev: 409 "Subscription is already CANCELLED"
                    raise
        async with self.db.begin() as s:
            locked = await s.get(Subscription, sub.id, with_for_update=True)
            locked.cancel_at_period_end = True
            locked.updated_at = func.now()
        async with self.db() as s:
            return await s.get(Subscription, sub.id)

    async def stop_for_deleted_account(self, app: App, user: AppUser) -> None:
        """Before an account is deleted: revoke every mandate at autorev so nothing more is charged.
        A renewing subscription stops renewing (it ends with the account anyway), and an open checkout
        is revoked and cancelled, so a late authorisation can't start one. If autorev can't be reached
        this raises, and the account stays: deleting it while the mandate lives would keep charging."""
        async with self.db() as s:
            sub = await s.scalar(
                select(Subscription).where(
                    Subscription.app_user_id == user.id,
                    Subscription.status == "active",
                    Subscription.provider.in_((*AUTOREV_GATEWAYS, GOOGLE_PLAY)),
                    Subscription.cancel_at_period_end.is_(False),
                )
            )
            pending = (
                await s.scalars(
                    select(PaymentOrder).where(
                        PaymentOrder.app_user_id == user.id,
                        PaymentOrder.status == "pending",
                        PaymentOrder.gateway.in_(AUTOREV_GATEWAYS),
                        PaymentOrder.autorev_subscription_id.is_not(None),
                    )
                )
            ).all()
        if sub is not None:
            await self.cancel(app, user)
        for order in pending:
            try:
                await self.client(app).revoke(order.gateway, order.autorev_subscription_id)
            except GatewayError as e:
                if "already" not in e.message:
                    raise
            async with self.db.begin() as s:
                await s.execute(
                    update(PaymentOrder)
                    .where(PaymentOrder.id == order.id, PaymentOrder.status == "pending")
                    .values(status="cancelled", error="account deleted", updated_at=func.now())
                )

    # ---- autorev's webhooks -----------------------------------------------------------------------
    async def handle_webhook(self, headers: dict[str, str], body: bytes) -> str:
        """Verify, record and apply one delivery. Returns what happened, for the log."""
        try:
            envelope = json.loads(body)
        except ValueError as e:
            raise ValidationFailed("body is not JSON") from e
        app = await self.apps.by_autorev_app(str(envelope.get("app_id") or ""))
        secret = self.apps.autorev_webhook_secret(app) if app else None
        if app is None or not secret:
            raise WebhookRejected("unknown autorev app, or no webhook secret saved for it")
        if not hmac.compare_digest(sign(secret, body), headers.get("x-autorev-signature", "")):
            raise WebhookRejected("signature mismatch")
        try:
            sent_at = int(headers.get("x-autorev-timestamp", "0"))
        except ValueError:
            sent_at = 0
        if abs(time.time() - sent_at) > WEBHOOK_MAX_AGE_S:
            raise WebhookRejected("stale or missing timestamp")

        event = str(envelope.get("event") or headers.get("x-autorev-event") or "")
        delivery_id = str(envelope.get("delivery_id") or headers.get("x-autorev-delivery") or "")
        if not delivery_id:
            raise ValidationFailed("delivery id missing")
        try:
            async with self.db.begin() as s:
                s.add(
                    PaymentEvent(
                        id=uuid.uuid4(), app_id=app.id, delivery_id=delivery_id, event=event, payload=envelope
                    )
                )
        except IntegrityError:
            return "duplicate"

        data = envelope.get("data") or {}
        if event == "webhook.test" or data.get("gateway", "razorpay") not in AUTOREV_GATEWAYS:
            return "ignored"
        sub_id = str(data.get("subscription_id") or "")
        try:
            if event in ("subscription.activated", "subscription.halted", "subscription.revoked"):
                await self._apply_state(app, sub_id, data)
            elif event == "subscription.next_payment_updated":
                await self._renew(sub_id, data)
            elif event == "payment.succeeded":
                await self.topups.apply(app, data)
            elif event == "subscription.payment_failed":
                log.info("autorev: a payment attempt failed for %s", sub_id)
            return event
        except Exception as e:
            log.exception("autorev webhook %s (%s) failed", event, delivery_id)
            async with self.db.begin() as s:
                await s.execute(
                    update(PaymentEvent).where(PaymentEvent.delivery_id == delivery_id).values(error=str(e))
                )
            raise

    # ---- applying autorev's state -------------------------------------------------------------------
    async def _apply_state(self, app: App, autorev_sub_id: str, data: dict) -> None:
        """Bring Studio in line with an autorev subscription's state (from a webhook or a status poll)."""
        state = data.get("state")
        if state == "ACTIVE":
            await self._activate(app, autorev_sub_id, data)
        elif state in ("HALTED", "CANCELLED"):
            await self._stop_renewing(autorev_sub_id, data)
        elif state == "FAILED":
            await self._fail_order(autorev_sub_id, "the payment wasn't authorised")

    async def _activate(self, app: App, autorev_sub_id: str, data: dict) -> None:
        replaced: Subscription | None = None
        unused: PaymentOrder | None = None
        async with self.db.begin() as s:
            order = await s.scalar(
                select(PaymentOrder)
                .where(PaymentOrder.autorev_subscription_id == autorev_sub_id)
                .with_for_update()
            )
            if order is None:
                log.warning("autorev: activation for unknown subscription %s", autorev_sub_id)
                return
            if order.status == "active" or order.error in (UNUSED, UNUSED_REVOKING):
                return  # already applied (webhook and poll both report it)
            # `cancelled` = abandoned checkout (see reconcile), `failed` = its first tries didn't go
            # through: a late authorisation still counts, since autorev has taken the first payment
            user = await s.scalar(select(AppUser).where(AppUser.id == order.app_user_id).with_for_update())
            plan = await s.get(Plan, order.plan_id)
            now = datetime.now(UTC)
            # a paid plan replaces a running free trial
            await s.execute(
                update(Subscription)
                .where(
                    Subscription.app_user_id == user.id,
                    Subscription.status == "active",
                    Subscription.provider == "trial",
                )
                .values(status="cancelled", next_credit_grant_at=None, updated_at=func.now())
            )
            other = await s.scalar(
                select(Subscription).where(
                    Subscription.app_user_id == user.id, Subscription.status == "active"
                )
            )
            upgrade = other is not None and not order.trial_days
            if upgrade and other.trial_ends_at is None:
                upgrade = replaces(other, await s.get(Plan, other.plan_id), plan)
            if (
                user.deleted_at is not None
                or (other is not None and not other.cancel_at_period_end and not upgrade)
                or (order.trial_days and await had_trial(s, user.id))  # one trial per user
            ):
                order.status, order.error = "failed", UNUSED_REVOKING
                order.updated_at = func.now()
                unused = order
            else:
                if other is not None:
                    if (
                        other.provider in AUTOREV_GATEWAYS
                        and other.provider_ref
                        and not other.cancel_at_period_end
                    ):
                        replaced = other  # `cancel_at_period_end` turns true once its mandate is revoked
                    other.status = "cancelled"
                    other.next_credit_grant_at = None
                    other.updated_at = func.now()
                end = validity_end(data.get("subscription_validity_end_date"))
                provider = order.gateway if order.gateway in AUTOREV_GATEWAYS else "razorpay"
                if order.trial_days:
                    # access runs to the end of the trial; the first full payment extends and converts it
                    sub = await start_paid_trial(
                        s,
                        user,
                        plan,
                        provider=provider,
                        provider_ref=autorev_sub_id,
                        trial_end=now + timedelta(days=order.trial_days),
                        now=now,
                    )
                else:
                    sub = await start_subscription(
                        s,
                        user,
                        plan,
                        provider=provider,
                        provider_ref=autorev_sub_id,
                        now=now,
                        period_end=end if end and end > now else None,
                    )
                order.status, order.subscription_id, order.error = "active", sub.id, None
                order.updated_at = func.now()
                await GooglePlayBilling.queue_initial(s, order, sub)
        if unused is not None:
            log.error(
                "autorev %s was paid but user %s has a subscription, had a trial or is gone: refund it",
                autorev_sub_id,
                unused.app_user_id,
            )
            await self._revoke_unused(app, unused)
            return
        log.info("autorev %s: subscription %s started", autorev_sub_id, sub.id)
        if replaced is not None:
            await self._revoke_replaced(app, replaced)
        await self._report_to_play()

    async def _revoke_quietly(self, app: App, ref: str, gateway: str = "razorpay") -> bool:
        """Revoke a mandate nobody should be charged on. False if it may still be live: `reconcile`
        tries again."""
        try:
            await self.client(app).revoke(gateway, ref)
        except ServiceError as e:
            if "already" not in e.message:  # autorev: 409 "Subscription is already CANCELLED"
                log.error("autorev %s (%s): not revoked, will retry: %s", ref, gateway, e.message)
                return False
        return True

    async def _revoke_replaced(self, app: App, sub: Subscription) -> bool:
        """The trial or plan an upgrade replaced: end its mandate, or the user is charged for both."""
        gw = sub.provider if sub.provider in AUTOREV_GATEWAYS else "razorpay"
        if not await self._revoke_quietly(app, sub.provider_ref, gw):
            return False
        async with self.db.begin() as s:
            await s.execute(
                update(Subscription)
                .where(Subscription.id == sub.id)
                .values(cancel_at_period_end=True, updated_at=func.now())
            )
        return True

    async def _revoke_unused(self, app: App, order: PaymentOrder) -> bool:
        """A checkout paid when it could no longer start anything (see UNUSED)."""
        gw = order.gateway if order.gateway in AUTOREV_GATEWAYS else "razorpay"
        if not await self._revoke_quietly(app, order.autorev_subscription_id, gw):
            return False
        await self._set_order(order.id, error=UNUSED)
        return True

    async def _renew(self, autorev_sub_id: str, data: dict) -> None:
        end = validity_end(data.get("subscription_validity_end_date"))
        if end is None:
            return
        now = datetime.now(UTC)
        async with self.db.begin() as s:
            sub = await s.scalar(
                select(Subscription)
                .where(
                    Subscription.provider.in_(AUTOREV_GATEWAYS), Subscription.provider_ref == autorev_sub_id
                )
                .order_by(Subscription.created_at.desc())
                .limit(1)
                .with_for_update()
            )
            if sub is None:
                log.warning("autorev: renewal for unknown subscription %s", autorev_sub_id)
                return
            if sub.status == "cancelled":
                return
            extended = end > sub.current_period_end
            if extended:
                sub.current_period_end = end
            if sub.status == "expired":  # the payment landed after access had run out
                sub.status = "active"
            sub.cancel_at_period_end = False
            if sub.trial_ends_at is not None and end > sub.trial_ends_at:
                # the first full payment after a paid trial
                plan = await s.get(Plan, sub.plan_id)
                user = await s.get(AppUser, sub.app_user_id)
                await convert_trial(s, sub, plan, user)
            elif sub.next_credit_grant_at is None:
                plan = await s.get(Plan, sub.plan_id)
                sub.next_credit_grant_at = await next_grant_after_extension(s, sub, plan, now)
            sub.updated_at = func.now()
            if extended:
                await GooglePlayBilling.queue_renewal(s, sub, end)
        if extended:
            await self._report_to_play()

    async def _report_to_play(self) -> None:
        """Report Razorpay payments made through Play's choice screen now; reconcile retries failures."""
        try:
            await self.play.report_pending()
        except Exception:
            log.exception("google play: reporting external transactions failed; reconcile will retry")

    async def _hold_trial(self, subscription_id: UUID, until: datetime) -> None:
        """The first full payment lands a few hours after the trial ends. Keep the subscription active
        until then (at most autorev's grace), so the user isn't asked to subscribe, and pay, twice."""
        async with self.db.begin() as s:
            await s.execute(
                update(Subscription)
                .where(
                    Subscription.id == subscription_id,
                    Subscription.status == "active",
                    Subscription.trial_ends_at.is_not(None),
                    Subscription.cancel_at_period_end.is_(False),
                    Subscription.current_period_end < until,
                )
                .values(current_period_end=until, updated_at=func.now())
            )

    async def _stop_renewing(self, autorev_sub_id: str, data: dict) -> None:
        """Halted (collection gave up) or revoked: no more renewals; access to the paid-up date."""
        await self._fail_order(autorev_sub_id, "the payment was cancelled before it went through")
        end = validity_end(data.get("subscription_validity_end_date"))
        async with self.db.begin() as s:
            sub = await s.scalar(
                select(Subscription)
                .where(
                    Subscription.provider.in_(AUTOREV_GATEWAYS),
                    Subscription.provider_ref == autorev_sub_id,
                    Subscription.status == "active",
                )
                .with_for_update()
            )
            if sub is None:
                return
            sub.cancel_at_period_end = True
            if end is not None and end < sub.current_period_end:
                sub.current_period_end = end
                if sub.next_credit_grant_at and sub.next_credit_grant_at >= end:
                    sub.next_credit_grant_at = None
            sub.updated_at = func.now()

    async def _fail_order(self, autorev_sub_id: str, error: str) -> None:
        async with self.db.begin() as s:
            await s.execute(
                update(PaymentOrder)
                .where(
                    PaymentOrder.autorev_subscription_id == autorev_sub_id, PaymentOrder.status == "pending"
                )
                .values(status="failed", error=error, updated_at=func.now())
            )

    # ---- reconciliation -----------------------------------------------------------------------------
    async def reconcile(self, now: datetime | None = None) -> Reconciled:
        """Ask autorev about everything its webhooks should have settled, and apply what it says.

        * pending orders older than `payments_reconcile_grace_s` (the webhook usually lands first):
          activated or failed as autorev reports; after `payment_order_ttl_h` still unauthorised,
          marked `cancelled` (abandoned).
        * renewing subscriptions whose paid period ends within `payments_reconcile_lookahead_h`, or
          ended (`expired`) in the last `payments_reconcile_lookback_d` days: extended if autorev
          collected, stopped if autorev halted or the mandate was revoked.
        * mandates that should be gone (a trial or plan replaced by an upgrade, a checkout paid for
          nothing) whose revoke failed: revoked again, until it works.

        Idempotent and safe to run on every worker: the handlers lock rows and check state, and an
        advisory lock keeps concurrent passes from doubling autorev calls."""
        now = now or datetime.now(UTC)
        result = Reconciled()
        cfg = self.settings
        async with self.db.begin() as lock:
            if not await lock.scalar(text("SELECT pg_try_advisory_xact_lock(:k)"), {"k": RECONCILE_LOCK}):
                result.skipped = True
                return result
            async with self.db() as s:
                orders = (
                    await s.scalars(
                        select(PaymentOrder)
                        .where(
                            PaymentOrder.gateway.in_(AUTOREV_GATEWAYS),
                            PaymentOrder.status == "pending",
                            PaymentOrder.created_at < now - timedelta(seconds=cfg.payments_reconcile_grace_s),
                        )
                        .order_by(PaymentOrder.created_at)
                        .limit(cfg.payments_reconcile_batch)
                    )
                ).all()
                subs = (
                    await s.scalars(
                        select(Subscription)
                        .where(
                            Subscription.provider.in_(AUTOREV_GATEWAYS),
                            Subscription.provider_ref.is_not(None),
                            Subscription.cancel_at_period_end.is_(False),
                            or_(
                                and_(
                                    Subscription.status == "active",
                                    or_(
                                        Subscription.current_period_end
                                        < now + timedelta(hours=cfg.payments_reconcile_lookahead_h),
                                        # held past its trial (`_hold_trial`): the payment is due
                                        Subscription.trial_ends_at < now,
                                    ),
                                ),
                                and_(
                                    Subscription.status == "expired",
                                    Subscription.current_period_end
                                    > now - timedelta(days=cfg.payments_reconcile_lookback_d),
                                ),
                            ),
                        )
                        .order_by(Subscription.current_period_end)
                        .limit(cfg.payments_reconcile_batch)
                    )
                ).all()
                newer = aliased(Subscription)
                replaced = (
                    await s.scalars(
                        select(Subscription)
                        .where(
                            Subscription.provider.in_(AUTOREV_GATEWAYS),
                            Subscription.provider_ref.is_not(None),
                            Subscription.status == "cancelled",
                            Subscription.cancel_at_period_end.is_(False),
                            exists().where(
                                newer.app_user_id == Subscription.app_user_id,
                                newer.provider.in_(AUTOREV_GATEWAYS),
                                newer.created_at > Subscription.created_at,
                                or_(
                                    Subscription.trial_ends_at.is_not(None),
                                    exists().where(Plan.id == newer.plan_id, Plan.unlimited.is_(True)),
                                ),
                            ),
                        )
                        .order_by(Subscription.updated_at)
                        .limit(cfg.payments_reconcile_batch)
                    )
                ).all()
                unused = (
                    await s.scalars(
                        select(PaymentOrder)
                        .where(PaymentOrder.status == "failed", PaymentOrder.error == UNUSED_REVOKING)
                        .order_by(PaymentOrder.updated_at)
                        .limit(cfg.payments_reconcile_batch)
                    )
                ).all()
                user_ids = [x.app_user_id for x in (*subs, *replaced)]
                owners = select(AppUser.id, AppUser.app_id).where(AppUser.id.in_(user_ids))
                user_app = dict((await s.execute(owners)).all())
                app_ids = {o.app_id for o in (*orders, *unused)} | set(user_app.values())
                apps = {a.id: a for a in (await s.scalars(select(App).where(App.id.in_(app_ids)))).all()}

            for order in orders:
                result.orders_checked += 1
                try:
                    await self._reconcile_order(apps[order.app_id], order, now, result)
                except Exception:
                    result.errors += 1
                    log.exception("reconcile: order %s failed", order.id)
            for sub in subs:
                result.subscriptions_checked += 1
                try:
                    await self._reconcile_subscription(apps[user_app[sub.app_user_id]], sub, now, result)
                except Exception:
                    result.errors += 1
                    log.exception("reconcile: subscription %s failed", sub.id)
            for sub in replaced:
                if await self._revoke_replaced(apps[user_app[sub.app_user_id]], sub):
                    result.mandates_revoked += 1
                else:
                    result.errors += 1
            for order in unused:
                if await self._revoke_unused(apps[order.app_id], order):
                    result.mandates_revoked += 1
                else:
                    result.errors += 1
            await self.topups.reconcile(now, result)
            await self.play.reconcile(now, result)
        if result.changed():
            log.info("payments reconciled: %s", result)
        return result

    async def _reconcile_order(self, app: App, order: PaymentOrder, now: datetime, r: Reconciled) -> None:
        abandoned = order.created_at < now - timedelta(hours=self.settings.payment_order_ttl_h)
        if order.autorev_subscription_id is None:
            # the setup call never answered; nothing exists at autorev to pay
            if abandoned or order.created_at < now - timedelta(hours=1):
                await self._set_order(order.id, status="failed", error="the payment couldn't be started")
                r.orders_failed += 1
            return
        try:
            status = await self.client(app).status(order.gateway, order.autorev_subscription_id)
        except ServiceError as e:
            log.warning("reconcile: order %s, autorev status unavailable (%s)", order.id, e.message)
            r.errors += 1
            return
        await self._apply_state(app, order.autorev_subscription_id, status)
        async with self.db() as s:
            after = await s.get(PaymentOrder, order.id)
        if after.status == "active":
            r.orders_activated += 1
        elif after.status == "failed":
            r.orders_failed += 1
        elif abandoned:
            async with self.db.begin() as s:
                done = await s.execute(
                    update(PaymentOrder)
                    .where(PaymentOrder.id == order.id, PaymentOrder.status == "pending")
                    .values(
                        status="cancelled",
                        error="the checkout wasn't completed",
                        updated_at=func.now(),
                    )
                )
            r.orders_abandoned += done.rowcount

    async def _reconcile_subscription(
        self, app: App, sub: Subscription, now: datetime, r: Reconciled
    ) -> None:
        try:
            status = await self.client(app).status(sub.provider, sub.provider_ref)
        except ServiceError as e:
            log.warning("reconcile: subscription %s, autorev status unavailable (%s)", sub.id, e.message)
            r.errors += 1
            return
        state = status.get("state")
        if state == "ACTIVE":
            end = validity_end(status.get("subscription_validity_end_date"))
            if sub.trial_ends_at is not None and status.get("last_payment_status") != "SUCCESS":
                # the date is autorev's grace, not a payment: no plan month and no credits yet
                if end is not None and sub.trial_ends_at < now + TRIAL_HOLD_AHEAD:
                    await self._hold_trial(sub.id, end)
            elif end is not None and end > sub.current_period_end:
                await self._renew(sub.provider_ref, status)
                r.subscriptions_renewed += 1
        elif state in ("HALTED", "CANCELLED"):
            if sub.status == "active":
                await self._stop_renewing(sub.provider_ref, status)
            else:  # already expired: just stop looking for a renewal
                async with self.db.begin() as s:
                    await s.execute(
                        update(Subscription)
                        .where(Subscription.id == sub.id)
                        .values(cancel_at_period_end=True, updated_at=func.now())
                    )
            r.subscriptions_stopped += 1

    # ---- console ------------------------------------------------------------------------------------
    async def test_connection(self, app: App) -> tuple[bool, str, dict]:
        try:
            config = await self.client(app).config()
        except ServiceError as e:
            return False, e.message, {}
        gateways = config.get("gateways") or {}
        if app.payment_provider != "none" and app.payment_provider not in gateways:
            return (
                False,
                f"connected, but {app.payment_provider} isn't switched on for this app in autorev",
                gateways,
            )
        gw = gateways.get(app.payment_provider) or {}
        if app.payment_provider != "none" and not gw.get("ready"):
            detail = f"connected, but {app.payment_provider}'s keys aren't saved in autorev yet"
            return False, detail, gateways
        mode = gw.get("environment")
        detail = f"connected to autorev app {config.get('name')}" + (f" ({mode})" if mode else "")
        return True, detail, gateways
