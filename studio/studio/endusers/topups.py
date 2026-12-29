"""Coin top-ups: a user buys credits with a one-time payment, through autorev.

Users see credits as coins; the API and the ledger call them credits. An app sells top-ups in multiples
of `apps.topup_step` credits up to `topup_max`, at `topup_credit_price_minor` each (step 0 = not sold).

  * checkout   create a `credit_topups` row and ask autorev for a one-time Razorpay order
  * paid       autorev says the payment was captured (its `payment.succeeded` webhook, the client polling
               the top-up, or reconcile): the credits are added once (ledger key `topup:<id>`)

Any signed-in user can buy, on a plan or not, and buying doesn't start or change a plan. Refunds are
made by hand in the Razorpay dashboard; take the credits back with an adjustment in the console."""

from __future__ import annotations

import logging
import uuid
from dataclasses import dataclass
from datetime import datetime, timedelta
from typing import TYPE_CHECKING
from uuid import UUID

from sqlalchemy import func, select, update

from studio.db.tables import App, AppUser, CreditTopUp
from studio.endusers.credits import apply_entry
from studio.errors import NotFoundError, ServiceError, ValidationFailed

if TYPE_CHECKING:
    from studio.endusers.payments import PaymentService, Reconciled

log = logging.getLogger(__name__)
REF_PREFIX = "studio-topup:"


@dataclass(frozen=True)
class TopUpOffer:
    """What an app sells: `step`, 2 x `step`, ... up to `max` credits."""

    step: int
    max: int
    credit_price_minor: int
    currency: str = "INR"


def topup_offer(app: App) -> TopUpOffer | None:
    """The app's top-ups, or None when it sells none (switched off, or it can't take payments)."""
    if (
        app.payment_provider not in ("razorpay", "cashfree")
        or not app.autorev_app_id
        or not app.autorev_api_key_enc
    ):
        return None
    if app.topup_step <= 0 or app.topup_max < app.topup_step:
        return None
    return TopUpOffer(
        app.topup_step, app.topup_max // app.topup_step * app.topup_step, app.topup_credit_price_minor
    )


class CreditTopUps:
    def __init__(self, payments: PaymentService):
        self.payments, self.db = payments, payments.db

    async def checkout(
        self,
        app: App,
        user: AppUser,
        credits: int,
        *,
        name: str | None = None,
        email: str | None = None,
        phone: str | None = None,
    ) -> tuple[CreditTopUp, dict | None, dict | None]:
        """Start buying `credits`. Returns `(topup, razorpay_dict, cashfree_dict)`."""
        from studio.endusers.payments import GatewayError, PaymentsUnavailable, payer_details

        offer = topup_offer(app)
        if offer is None:
            raise PaymentsUnavailable("coins aren't on sale in this app yet")
        if credits % offer.step or not offer.step <= credits <= offer.max:
            raise ValidationFailed(
                f"choose a multiple of {offer.step} coins, from {offer.step} to {offer.max}", "credits"
            )
        gateway = app.payment_provider
        name, email, mobile = payer_details(user, name, email, phone)
        client = self.payments.client(app)
        async with self.db.begin() as s:
            topup = CreditTopUp(
                id=uuid.uuid4(),
                app_id=app.id,
                app_user_id=user.id,
                gateway=gateway,
                credits=credits,
                amount_minor=credits * offer.credit_price_minor,
                currency=offer.currency,
                status="pending",
            )
            s.add(topup)
        try:
            setup = await client.payment(
                gateway,
                {
                    "name": name,
                    "email": email,
                    "phone_number": mobile,
                    "amount": topup.amount_minor,
                    "external_ref": f"{REF_PREFIX}{topup.id}",
                    "notes": {
                        "app": app.slug,
                        "app_name": app.name[:256],
                        "coins": str(credits),
                        "studio_topup": str(topup.id),
                        "studio_user": str(user.id),
                    },
                },
            )
            if gateway == "cashfree":
                if not all(setup.get(k) for k in ("payment_id", "payment_session_id", "order_id")):
                    raise GatewayError("the payment service returned no checkout details")
            else:
                if not all(setup.get(k) for k in ("payment_id", "razorpay_key_id", "razorpay_order_id")):
                    raise GatewayError("the payment service returned no checkout details")
        except ServiceError as e:
            await self._set(topup.id, status="failed", error=e.message)
            raise
        if gateway == "cashfree":
            topup = await self._set(
                topup.id,
                autorev_payment_id=setup["payment_id"],
                gateway_order_id=setup.get("cf_order_id") or setup["order_id"],
            )
            return (
                topup,
                None,
                {
                    "environment": (setup.get("environment") or "SANDBOX").upper(),
                    "order_id": setup["order_id"],
                    "payment_session_id": setup["payment_session_id"],
                    "amount": topup.amount_minor,
                    "currency": topup.currency,
                    "name": name,
                    "email": email,
                    "phone": mobile,
                },
            )
        topup = await self._set(
            topup.id, autorev_payment_id=setup["payment_id"], gateway_order_id=setup["razorpay_order_id"]
        )
        return (
            topup,
            {
                "key_id": setup["razorpay_key_id"],
                "order_id": setup["razorpay_order_id"],
                "amount": topup.amount_minor,
                "currency": topup.currency,
                "name": name,
                "email": email,
                "phone": mobile,
            },
            None,
        )

    async def _set(self, topup_id: UUID, **values) -> CreditTopUp:
        async with self.db.begin() as s:
            await s.execute(
                update(CreditTopUp).where(CreditTopUp.id == topup_id).values(**values, updated_at=func.now())
            )
        async with self.db() as s:
            return await s.get(CreditTopUp, topup_id)

    async def get(self, app: App, user: AppUser, topup_id: UUID) -> CreditTopUp:
        """The top-up, asking autorev first while it isn't settled."""
        async with self.db() as s:
            topup = await s.get(CreditTopUp, topup_id)
        if topup is None or topup.app_user_id != user.id or topup.app_id != app.id:
            raise NotFoundError("top-up not found")
        if topup.status in ("pending", "cancelled") and topup.autorev_payment_id:
            try:
                gw = topup.gateway or "razorpay"
                await self.apply(
                    app, await self.payments.client(app).payment_status(gw, topup.autorev_payment_id)
                )
            except ServiceError as e:
                log.info("top-up %s: autorev status unavailable (%s)", topup.id, e.message)
            async with self.db() as s:
                topup = await s.get(CreditTopUp, topup_id)
        return topup

    async def list(self, app: App, user: AppUser, limit: int = 20) -> list[CreditTopUp]:
        async with self.db() as s:
            rows = await s.scalars(
                select(CreditTopUp)
                .where(CreditTopUp.app_user_id == user.id, CreditTopUp.app_id == app.id)
                .order_by(CreditTopUp.created_at.desc())
                .limit(min(max(limit, 1), 100))
            )
            return [*rows.all()]

    async def apply(self, app: App, data: dict) -> bool:
        """Apply autorev's view of a payment (webhook or poll). True if it added credits now."""
        if data.get("state") != "PAID":
            return False
        ref = str(data.get("payment_id") or "")
        async with self.db.begin() as s:
            topup = await s.scalar(
                select(CreditTopUp)
                .where(CreditTopUp.autorev_payment_id == ref, CreditTopUp.app_id == app.id)
                .with_for_update()
            )
            if topup is None:
                log.warning("autorev: payment %s matches no top-up", ref)
                return False
            if topup.status == "paid":
                return False
            if data.get("amount") != topup.amount_minor:
                log.error("top-up %s: paid %s, expected %s", topup.id, data.get("amount"), topup.amount_minor)
                return False
            user = await s.get(AppUser, topup.app_user_id)
            if user.deleted_at is not None:
                log.error("top-up %s was paid after its account was deleted: refund it", topup.id)
                topup.status, topup.error = "paid", "the account was deleted; no coins were added"
                topup.updated_at = func.now()
                return False
            await apply_entry(
                s,
                app_id=topup.app_id,
                app_user_id=topup.app_user_id,
                delta=topup.credits,
                reason="topup",
                key=f"topup:{topup.id}",
                note=f"{topup.credits} coins bought",
            )
            topup.status, topup.error, topup.updated_at = "paid", None, func.now()
        log.info("top-up %s: %d credits added", topup.id, topup.credits)
        return True

    async def reconcile(self, now: datetime, r: Reconciled) -> None:
        """Pending top-ups whose webhook never came; abandoned ones become `cancelled`."""
        cfg = self.payments.settings
        async with self.db() as s:
            rows = (
                await s.execute(
                    select(CreditTopUp, App)
                    .join(App, App.id == CreditTopUp.app_id)
                    .where(
                        CreditTopUp.status == "pending",
                        CreditTopUp.created_at < now - timedelta(seconds=cfg.payments_reconcile_grace_s),
                    )
                    .order_by(CreditTopUp.created_at)
                    .limit(cfg.payments_reconcile_batch)
                )
            ).all()
        for topup, app in rows:
            r.topups_checked += 1
            try:
                if topup.autorev_payment_id:
                    client = self.payments.client(app)
                    gw = topup.gateway or "razorpay"
                    status = await client.payment_status(gw, topup.autorev_payment_id)
                    if await self.apply(app, status):
                        r.topups_paid += 1
                if topup.created_at < now - timedelta(hours=cfg.payment_order_ttl_h):
                    async with self.db.begin() as s:
                        done = await s.execute(
                            update(CreditTopUp)
                            .where(CreditTopUp.id == topup.id, CreditTopUp.status == "pending")
                            .values(
                                status="cancelled",
                                error="the checkout wasn't completed",
                                updated_at=func.now(),
                            )
                        )
                    r.topups_abandoned += done.rowcount
            except Exception:
                r.errors += 1
                log.exception("reconcile: top-up %s failed", topup.id)
