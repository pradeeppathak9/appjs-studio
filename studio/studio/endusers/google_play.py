"""Google Play Billing for the Android app, and the user choice billing reports Play needs.

On Android an app installed from Google Play sells its plans as Play subscriptions. Each Studio plan
names the Play subscription product and base plan it is sold as (`plans.google_play_*`). In India Play
lets the user pick another billing system on its choice screen (user choice billing); the app then
takes the payment with Razorpay as on the web, and Studio reports that payment to Google.

  * purchase     the app sends the purchase token after Play's purchase flow
                 (POST /v1/app/subscriptions/google-play). Studio reads the purchase from the Play
                 Developer API (never trusting the app), checks it was bought by this user
                 (obfuscatedExternalAccountId = the app user's id), starts the subscription with its
                 first month of credits, and acknowledges it (Play refunds a purchase not acknowledged
                 within three days).
  * notification Play's real-time developer notifications (Pub/Sub push to
                 POST /v1/webhooks/google-play?token=…): renewals, cancellations, holds, expiries and
                 refunds. The message only names the purchase token; Studio re-reads the purchase and
                 applies its state, so a replayed or forged message changes nothing.
  * reconcile    PaymentService.reconcile also re-reads Play purchases that are pending, or whose paid
                 period ends soon or just ended, in case a notification was lost.
  * reports      a Razorpay payment made through Play's choice screen (its checkout carried Play's
                 external transaction token) is reported with `externalTransactions.create` within 24
                 hours, and so is each renewal. Rows wait in `play_external_transactions` until Google
                 accepts them; a failed report is retried on the next pass.

Dates. Play reports `expiryTime` per line item: access runs to it. While Play is still trying to
collect a renewal (grace period) it moves expiryTime forward itself; on hold it stops.
"""

from __future__ import annotations

import base64
import hmac
import json
import logging
import time
import uuid
from datetime import UTC, datetime, timedelta
from typing import TYPE_CHECKING
from urllib.parse import quote

import httpx
from google.auth import crypt
from google.auth import jwt as google_jwt
from sqlalchemy import func, select, update
from sqlalchemy.dialects.postgresql import insert
from sqlalchemy.exc import IntegrityError
from sqlalchemy.ext.asyncio import AsyncSession

from studio.db.tables import (
    App,
    AppUser,
    PaymentEvent,
    PaymentOrder,
    Plan,
    PlayExternalTransaction,
    Subscription,
)
from studio.endusers.billing import (
    convert_trial,
    next_grant_after_extension,
    start_paid_trial,
    start_subscription,
)
from studio.errors import ConflictError, ServiceError, ValidationFailed

if TYPE_CHECKING:
    from studio.endusers.payments import PaymentService, Reconciled

log = logging.getLogger(__name__)

API = "https://androidpublisher.googleapis.com/androidpublisher/v3/applications"
SCOPE = "https://www.googleapis.com/auth/androidpublisher"
TOKEN_URI = "https://oauth2.googleapis.com/token"
GATEWAY = "google_play"
# subscriptionsv2 states that give access (CANCELED: the user stopped renewal; access to expiryTime)
ACCESS_STATES = {
    "SUBSCRIPTION_STATE_ACTIVE",
    "SUBSCRIPTION_STATE_IN_GRACE_PERIOD",
    "SUBSCRIPTION_STATE_CANCELED",
}
RENEWING_STATES = {"SUBSCRIPTION_STATE_ACTIVE", "SUBSCRIPTION_STATE_IN_GRACE_PERIOD"}
PAUSED_STATES = {"SUBSCRIPTION_STATE_ON_HOLD", "SUBSCRIPTION_STATE_PAUSED"}
PENDING_STATES = {"SUBSCRIPTION_STATE_PENDING"}
REPORT_MAX_ATTEMPTS = 20
MICROS_PER_MINOR = 10_000  # 1 paise = 0.01 rupee = 10,000 micros


class PlayUnavailable(ServiceError):
    status, code = 409, "payments_unavailable"


class PlayError(ServiceError):
    status, code = 502, "payment_gateway_error"


class PlayPurchaseInvalid(ServiceError):
    status, code = 422, "invalid_purchase"


class PlayNotificationRejected(ServiceError):
    status, code = 401, "invalid_token"


# ---- the Play Developer API -------------------------------------------------------------------------

_tokens: dict[str, tuple[str, float]] = {}  # service account email -> (access token, expires at)


class GooglePlayClient:
    """The Play Developer API for one app, as its service account (a JSON key)."""

    def __init__(self, http: httpx.AsyncClient, package: str, account: dict, timeout: float):
        self.http, self.package, self.account, self.timeout = http, package, account, timeout

    async def _access_token(self) -> str:
        email = self.account["client_email"]
        cached = _tokens.get(email)
        if cached and cached[1] > time.time() + 60:
            return cached[0]
        token_uri = self.account.get("token_uri") or TOKEN_URI
        now = int(time.time())
        try:
            signer = crypt.RSASigner.from_service_account_info(self.account)
        except (ValueError, KeyError) as e:
            raise PlayUnavailable("the saved Google Play service account key can't be used") from e
        assertion = google_jwt.encode(
            signer,
            {"iss": email, "scope": SCOPE, "aud": token_uri, "iat": now, "exp": now + 3600},
        )
        try:
            r = await self.http.post(
                token_uri,
                data={"grant_type": "urn:ietf:params:oauth:grant-type:jwt-bearer", "assertion": assertion},
                timeout=self.timeout,
            )
        except httpx.HTTPError as e:
            raise PlayError("Google can't be reached; try again in a moment") from e
        if r.status_code >= 400:
            log.warning("google play: token for %s refused (%s %s)", email, r.status_code, r.text[:200])
            raise PlayUnavailable("Google refused the saved service account key")
        body = r.json()
        _tokens[email] = (body["access_token"], time.time() + float(body.get("expires_in", 3600)))
        return body["access_token"]

    async def _call(
        self, method: str, path: str, body: dict | None = None, params: dict | None = None
    ) -> dict:
        url = f"{API}/{self.package}{path}"
        try:
            r = await self.http.request(
                method,
                url,
                json=body,
                params=params,
                headers={"Authorization": f"Bearer {await self._access_token()}"},
                timeout=self.timeout,
            )
        except httpx.HTTPError as e:
            log.warning("google play %s %s failed: %s", method, path.split("/tokens/")[0], e)
            raise PlayError("Google Play can't be reached; try again in a moment") from e
        if r.status_code >= 400:
            try:
                err = r.json().get("error") or {}
            except ValueError:
                err = {}
            message = str(err.get("message") or f"Google Play error ({r.status_code})")
            log.warning(
                "google play %s %s -> %s %s", method, path.split("/tokens/")[0], r.status_code, message
            )
            if r.status_code in (401, 403):
                _tokens.pop(self.account["client_email"], None)
                raise PlayUnavailable(
                    "Google Play refused the service account: give it access to this app in Play Console "
                    "(Users and permissions)"
                )
            if r.status_code in (400, 404, 410):
                raise PlayPurchaseInvalid(message)
            if r.status_code == 409:
                raise ConflictError(message)
            raise PlayError(message)
        return r.json() if r.content else {}

    async def subscription(self, purchase_token: str) -> dict:
        return await self._call("GET", f"/purchases/subscriptionsv2/tokens/{quote(purchase_token, safe='')}")

    async def acknowledge(self, product_id: str, purchase_token: str) -> None:
        await self._call(
            "POST",
            f"/purchases/subscriptions/{quote(product_id, safe='')}/tokens/{quote(purchase_token, safe='')}"
            ":acknowledge",
            {},
        )

    async def cancel(self, product_id: str, purchase_token: str) -> None:
        await self._call(
            "POST",
            f"/purchases/subscriptions/{quote(product_id, safe='')}/tokens/{quote(purchase_token, safe='')}"
            ":cancel",
        )

    async def report_external_transaction(self, transaction_id: str, body: dict) -> dict:
        return await self._call(
            "POST", "/externalTransactions", body, {"externalTransactionId": transaction_id}
        )


def parse_time(value: str | None) -> datetime | None:
    """Play's RFC 3339 timestamps ("2026-12-16T10:00:00.123Z")."""
    if not value:
        return None
    try:
        return datetime.fromisoformat(value.replace("Z", "+00:00"))
    except ValueError:
        return None


def line_item(purchase: dict) -> dict:
    """The purchase's subscription line item (Restyle sells one product per purchase)."""
    items = purchase.get("lineItems") or []
    if not items:
        raise PlayPurchaseInvalid("the purchase has no subscription in it")
    return max(items, key=lambda i: i.get("expiryTime") or "")


def expiry(purchase: dict) -> datetime | None:
    return parse_time(line_item(purchase).get("expiryTime"))


def in_trial_phase(purchase: dict) -> bool:
    """The purchase is in an introductory offer phase (the plan's paid trial, e.g. Rs 49 for 1 week, set
    up in Play Console as an introductory offer on the base plan) or a free-trial phase."""
    phase = line_item(purchase).get("offerPhase") or {}
    return "introductoryPrice" in phase or "freeTrial" in phase


def auto_renewing(purchase: dict) -> bool:
    return bool((line_item(purchase).get("autoRenewingPlan") or {}).get("autoRenewEnabled"))


def money(amount_minor: int, currency: str) -> dict:
    return {"priceMicros": str(amount_minor * MICROS_PER_MINOR), "currency": currency}


def split_tax(amount_minor: int, tax_percent: float) -> tuple[int, int]:
    """A tax-inclusive price as (pre-tax, tax), in minor units."""
    pre = round(amount_minor * 100 / (100 + tax_percent))
    return pre, amount_minor - pre


# ---- the service ------------------------------------------------------------------------------------


class GooglePlayBilling:
    """Part of PaymentService (it shares its settings, sessions and HTTP client)."""

    def __init__(self, payments: PaymentService):
        self.payments = payments
        self.settings, self.db, self.http, self.apps = (
            payments.settings,
            payments.db,
            payments.http,
            payments.apps,
        )

    def enabled(self, app: App) -> bool:
        return bool(
            app.google_play_enabled and app.google_play_package and app.google_play_service_account_enc
        )

    def client(self, app: App) -> GooglePlayClient:
        account = self.apps.google_play_service_account(app) if app.google_play_package else None
        if not app.google_play_enabled or account is None:
            raise PlayUnavailable("Google Play Billing isn't set up for this app")
        return GooglePlayClient(
            self.http, app.google_play_package, account, self.settings.google_play_timeout_s
        )

    # ---- the app sends a purchase ---------------------------------------------------------------------
    async def purchase(self, app: App, user: AppUser, purchase_token: str) -> tuple[PaymentOrder, Plan]:
        """Verify a Play purchase with Google and start (or return) the subscription it bought."""
        client = self.client(app)
        async with self.db() as s:
            order = await s.scalar(
                select(PaymentOrder).where(PaymentOrder.play_purchase_token == purchase_token)
            )
        if order is not None and (order.app_id != app.id or order.app_user_id != user.id):
            raise ConflictError("this purchase belongs to another account")

        purchase = await client.subscription(purchase_token)
        owner = (purchase.get("externalAccountIdentifiers") or {}).get("obfuscatedExternalAccountId")
        if owner and owner != str(user.id):
            raise ConflictError("this purchase was made by another account")
        item = line_item(purchase)
        product_id = str(item.get("productId") or "")
        base_plan = str((item.get("offerDetails") or {}).get("basePlanId") or "")
        if order is None:
            async with self.db() as s:
                plan = await s.scalar(
                    select(Plan).where(
                        Plan.app_id == app.id,
                        Plan.google_play_product_id == product_id,
                        Plan.google_play_base_plan_id == base_plan,
                    )
                )
            if plan is None:
                raise ValidationFailed(
                    f"no plan is sold as the Play subscription {product_id} ({base_plan})", "purchase_token"
                )
            try:
                async with self.db.begin() as s:
                    order = PaymentOrder(
                        id=uuid.uuid4(),
                        app_id=app.id,
                        app_user_id=user.id,
                        plan_id=plan.id,
                        gateway=GATEWAY,
                        amount_minor=plan.price_minor,
                        currency=plan.currency,
                        gateway_order_id=(purchase.get("latestOrderId") or None),
                        play_purchase_token=purchase_token,
                        status="pending",
                    )
                    s.add(order)
            except IntegrityError:  # the same token sent twice at once
                async with self.db() as s:
                    order = await s.scalar(
                        select(PaymentOrder).where(PaymentOrder.play_purchase_token == purchase_token)
                    )
                if order.app_user_id != user.id:
                    raise ConflictError("this purchase belongs to another account") from None

        await self.apply(app, purchase_token, purchase, client=client, buyer=user)
        async with self.db() as s:
            order = await s.get(PaymentOrder, order.id)
            plan = await s.get(Plan, order.plan_id)
        return order, plan

    # ---- applying Play's state ------------------------------------------------------------------------
    async def apply(
        self,
        app: App,
        purchase_token: str,
        purchase: dict,
        *,
        client: GooglePlayClient | None = None,
        buyer: AppUser | None = None,
    ) -> str:
        """Bring Studio in line with a Play purchase (from the app, a notification or reconcile)."""
        state = purchase.get("subscriptionState") or ""
        async with self.db() as s:
            order = await s.scalar(
                select(PaymentOrder).where(PaymentOrder.play_purchase_token == purchase_token)
            )
            sub = await s.scalar(
                select(Subscription)
                .where(Subscription.provider == GATEWAY, Subscription.provider_ref == purchase_token)
                .order_by(Subscription.created_at.desc())
                .limit(1)
            )
        if sub is None:
            if order is None:
                return "unknown purchase"  # the app hasn't sent it yet; it will
            if state in PENDING_STATES:
                return "pending"
            if state not in ACCESS_STATES:
                await self._set_order(order.id, "failed", "the purchase didn't complete or has already ended")
                return "failed"
            if buyer is None:
                async with self.db() as s:
                    buyer = await s.get(AppUser, order.app_user_id)
            await self._replace_paid_razorpay(app, buyer)
            outcome = await self._activate(order, purchase)
        else:
            outcome = await self._sync(sub, purchase)

        if purchase.get("acknowledgementState") == "ACKNOWLEDGEMENT_STATE_PENDING" and state in ACCESS_STATES:
            try:
                await (client or self.client(app)).acknowledge(
                    line_item(purchase)["productId"], purchase_token
                )
            except ServiceError as e:  # retried on the next pass; Play allows three days
                log.warning("google play: acknowledging %s… failed (%s)", purchase_token[:12], e.message)
        return outcome

    async def _replace_paid_razorpay(self, app: App, user: AppUser) -> None:
        """A Play purchase while a Razorpay subscription still renews: stop the Razorpay one, so the
        user isn't charged twice. (The app doesn't offer a purchase while subscribed; this is the
        backstop.)"""
        async with self.db() as s:
            renewing = await s.scalar(
                select(Subscription.id).where(
                    Subscription.app_user_id == user.id,
                    Subscription.status == "active",
                    Subscription.provider.in_(("razorpay", "cashfree")),
                    Subscription.cancel_at_period_end.is_(False),
                )
            )
        if renewing:
            log.warning(
                "google play: user %s bought on Play while paying by Razorpay; stopping Razorpay", user.id
            )
            await self.payments.cancel(app, user)

    async def _activate(self, order: PaymentOrder, purchase: dict) -> str:
        now = datetime.now(UTC)
        end = expiry(purchase)
        linked = purchase.get("linkedPurchaseToken")
        async with self.db.begin() as s:
            order = await s.get(PaymentOrder, order.id, with_for_update=True)
            if order.status == "active":
                return "already active"
            user = await s.scalar(select(AppUser).where(AppUser.id == order.app_user_id).with_for_update())
            plan = await s.get(Plan, order.plan_id)
            # the Play purchase is paid for: it replaces whatever runs now (a trial, a subscription that
            # won't renew, or the Play purchase it upgraded or resubscribed from)
            others = (
                await s.scalars(
                    select(Subscription).where(
                        Subscription.app_user_id == user.id, Subscription.status == "active"
                    )
                )
            ).all()
            for other in others:
                if not (
                    other.provider == "trial"
                    or other.cancel_at_period_end
                    or (other.provider == GATEWAY and other.provider_ref == linked)
                ):
                    log.error(
                        "google play: user %s had a renewing %s subscription; replacing it",
                        user.id,
                        other.provider,
                    )
                other.status = "cancelled"
                other.next_credit_grant_at = None
                other.updated_at = func.now()
            await s.flush()
            if in_trial_phase(purchase) and end and end > now:
                # Play's introductory offer is the plan's trial: trial credits until the base price renews
                sub = await start_paid_trial(
                    s,
                    user,
                    plan,
                    provider=GATEWAY,
                    provider_ref=order.play_purchase_token,
                    trial_end=end,
                    now=now,
                )
            else:
                sub = await start_subscription(
                    s,
                    user,
                    plan,
                    provider=GATEWAY,
                    provider_ref=order.play_purchase_token,
                    now=now,
                    period_end=end if end and end > now else None,
                )
            sub.cancel_at_period_end = (
                purchase.get("subscriptionState") not in RENEWING_STATES
            ) or not auto_renewing(purchase)
            order.status, order.subscription_id, order.error = "active", sub.id, None
            order.updated_at = func.now()
        log.info("google play: subscription %s started", sub.id)
        return "activated"

    async def _sync(self, sub: Subscription, purchase: dict) -> str:
        """Renewed, cancelled, on hold, recovered, expired or refunded: follow Play's state."""
        state = purchase.get("subscriptionState") or ""
        end = expiry(purchase)
        now = datetime.now(UTC)
        async with self.db.begin() as s:
            sub = await s.get(Subscription, sub.id, with_for_update=True)
            if sub.status == "cancelled":
                return "replaced"
            if state in ACCESS_STATES and end is not None:
                if end > sub.current_period_end:
                    sub.current_period_end = end
                    if sub.status == "expired":  # recovered from a hold, or paid after a lapse
                        sub.status = "active"
                    if sub.trial_ends_at is not None and not in_trial_phase(purchase):
                        # the first renewal at the base price after the introductory offer
                        plan = await s.get(Plan, sub.plan_id)
                        user = await s.get(AppUser, sub.app_user_id)
                        await convert_trial(s, sub, plan, user)
                    elif sub.next_credit_grant_at is None:
                        plan = await s.get(Plan, sub.plan_id)
                        sub.next_credit_grant_at = await next_grant_after_extension(s, sub, plan, now)
                sub.cancel_at_period_end = state not in RENEWING_STATES or not auto_renewing(purchase)
                outcome = "renewing" if not sub.cancel_at_period_end else "ends at period end"
            elif state in PAUSED_STATES:
                # access stops now; a recovered payment extends it again (above)
                self._cut(sub, min(now, end) if end else now)
                outcome = "on hold"
            elif state == "SUBSCRIPTION_STATE_EXPIRED":
                self._cut(sub, min(now, end) if end else now)
                sub.cancel_at_period_end = True
                outcome = "expired"
            else:
                return "unchanged"
            sub.updated_at = func.now()
        return outcome

    @staticmethod
    def _cut(sub: Subscription, end: datetime) -> None:
        if end < sub.current_period_end:
            sub.current_period_end = end
            if sub.next_credit_grant_at and sub.next_credit_grant_at >= end:
                sub.next_credit_grant_at = None

    async def _set_order(self, order_id, status: str, error: str | None) -> None:
        async with self.db.begin() as s:
            await s.execute(
                update(PaymentOrder)
                .where(PaymentOrder.id == order_id, PaymentOrder.status == "pending")
                .values(status=status, error=error, updated_at=func.now())
            )

    # ---- the user cancels, or deletes their account -------------------------------------------------
    async def cancel(self, app: App, sub: Subscription) -> None:
        """Stop a Play subscription renewing; it runs to the end of the paid period."""
        if not sub.cancel_at_period_end:
            async with self.db() as s:
                plan = await s.get(Plan, sub.plan_id)
            product = plan.google_play_product_id
            if product is None:
                purchase = await self.client(app).subscription(sub.provider_ref)
                product = line_item(purchase)["productId"]
            try:
                await self.client(app).cancel(product, sub.provider_ref)
            except PlayPurchaseInvalid as e:  # already expired at Google
                log.info("google play: cancel of an ended purchase (%s)", e.message)
        async with self.db.begin() as s:
            locked = await s.get(Subscription, sub.id, with_for_update=True)
            locked.cancel_at_period_end = True
            locked.updated_at = func.now()

    # ---- real-time developer notifications ------------------------------------------------------------
    async def handle_notification(self, token: str, envelope: dict) -> str:
        """One Pub/Sub push. Raising makes Pub/Sub retry it."""
        message = envelope.get("message") or {}
        try:
            data = json.loads(base64.b64decode(message.get("data") or ""))
        except ValueError as e:
            raise ValidationFailed("message.data is not base64 JSON") from e
        app = await self.apps.by_google_play_package(str(data.get("packageName") or ""))
        expected = self.apps.google_play_rtdn_token(app) if app else None
        if app is None or not expected or not hmac.compare_digest(expected, token or ""):
            raise PlayNotificationRejected("unknown package, or the token doesn't match")
        if "testNotification" in data:
            return "test"
        note = data.get("subscriptionNotification") or data.get("voidedPurchaseNotification") or {}
        purchase_token = str(note.get("purchaseToken") or "")
        if not purchase_token:
            return "ignored"
        message_id = str(message.get("messageId") or message.get("message_id") or uuid.uuid4().hex)
        try:
            async with self.db.begin() as s:
                s.add(
                    PaymentEvent(
                        id=uuid.uuid4(),
                        app_id=app.id,
                        delivery_id=f"play:{message_id}"[:64],
                        event=f"google_play.{note.get('notificationType', 'voided')}",
                        payload=data,
                    )
                )
        except IntegrityError:
            return "duplicate"
        purchase = await self.client(app).subscription(purchase_token)
        return await self.apply(app, purchase_token, purchase)

    # ---- reconciliation (inside PaymentService.reconcile's lock) ------------------------------------
    async def reconcile(self, now: datetime, result: Reconciled) -> None:
        cfg = self.settings
        async with self.db() as s:
            orders = (
                await s.scalars(
                    select(PaymentOrder)
                    .where(
                        PaymentOrder.gateway == GATEWAY,
                        PaymentOrder.status == "pending",
                        PaymentOrder.created_at < now - timedelta(seconds=cfg.payments_reconcile_grace_s),
                    )
                    .limit(cfg.payments_reconcile_batch)
                )
            ).all()
            subs = (
                await s.execute(
                    select(Subscription, AppUser.app_id)
                    .join(AppUser, AppUser.id == Subscription.app_user_id)
                    .where(
                        Subscription.provider == GATEWAY,
                        Subscription.status.in_(("active", "expired")),
                        Subscription.current_period_end
                        < now + timedelta(hours=cfg.payments_reconcile_lookahead_h),
                        Subscription.current_period_end
                        > now - timedelta(days=cfg.payments_reconcile_lookback_d),
                    )
                    .order_by(Subscription.current_period_end)
                    .limit(cfg.payments_reconcile_batch)
                )
            ).all()
            app_ids = {o.app_id for o in orders} | {a for _, a in subs}
            apps = {a.id: a for a in (await s.scalars(select(App).where(App.id.in_(app_ids)))).all()}

        for order in orders:
            result.orders_checked += 1
            try:
                app = apps[order.app_id]
                purchase = await self.client(app).subscription(order.play_purchase_token)
                await self.apply(app, order.play_purchase_token, purchase)
                async with self.db() as s:
                    after = await s.get(PaymentOrder, order.id)
                if after.status == "active":
                    result.orders_activated += 1
                elif after.status == "failed":
                    result.orders_failed += 1
            except Exception:
                result.errors += 1
                log.exception("reconcile: google play order %s failed", order.id)
        for sub, app_id in subs:
            result.subscriptions_checked += 1
            try:
                purchase = await self.client(apps[app_id]).subscription(sub.provider_ref)
                before = sub.current_period_end
                outcome = await self._sync(sub, purchase)
                async with self.db() as s:
                    after = await s.get(Subscription, sub.id)
                if after.current_period_end > before:
                    result.subscriptions_renewed += 1
                elif outcome in ("expired", "on hold") and after.current_period_end < before:
                    result.subscriptions_stopped += 1
            except Exception:
                result.errors += 1
                log.exception("reconcile: google play subscription %s failed", sub.id)
        await self.report_pending(result=result)

    # ---- reporting Razorpay payments made through Play's choice screen ------------------------------
    @staticmethod
    async def queue_initial(s: AsyncSession, order: PaymentOrder, sub: Subscription) -> None:
        """In the activation's transaction: the first payment of a checkout that carried Play's token."""
        if not order.play_external_transaction_token:
            return
        await s.execute(
            insert(PlayExternalTransaction)
            .values(
                id=uuid.uuid4().hex,
                app_id=order.app_id,
                subscription_id=sub.id,
                period_key=f"{sub.id}:initial",
                kind="initial",
                external_transaction_token=order.play_external_transaction_token,
                amount_minor=order.amount_minor,
                currency=order.currency,
                transaction_time=datetime.now(UTC),
            )
            .on_conflict_do_nothing(index_elements=["period_key"])
        )

    @staticmethod
    async def queue_renewal(s: AsyncSession, sub: Subscription, paid_until: datetime) -> None:
        """In the renewal's transaction: a renewal of a subscription whose first payment was reported."""
        initial = await s.scalar(
            select(PlayExternalTransaction).where(
                PlayExternalTransaction.subscription_id == sub.id, PlayExternalTransaction.kind == "initial"
            )
        )
        if initial is None:
            return
        plan = await s.get(Plan, sub.plan_id)
        await s.execute(
            insert(PlayExternalTransaction)
            .values(
                id=uuid.uuid4().hex,
                app_id=initial.app_id,
                subscription_id=sub.id,
                period_key=f"{sub.id}:{paid_until.date().isoformat()}",
                kind="renewal",
                initial_id=initial.id,
                amount_minor=plan.price_minor,
                currency=plan.currency,
                transaction_time=datetime.now(UTC),
            )
            .on_conflict_do_nothing(index_elements=["period_key"])
        )

    def report_body(self, t: PlayExternalTransaction) -> dict:
        pre, tax = split_tax(t.amount_minor, self.settings.google_play_tax_percent)
        recurring: dict = {"externalSubscription": {"subscriptionType": "RECURRING"}}
        if t.kind == "initial":
            recurring["externalTransactionToken"] = t.external_transaction_token
        else:
            recurring["initialExternalTransactionId"] = t.initial_id
        return {
            "originalPreTaxAmount": money(pre, t.currency),
            "originalTaxAmount": money(tax, t.currency),
            "transactionTime": t.transaction_time.astimezone(UTC).isoformat().replace("+00:00", "Z"),
            "recurringTransaction": recurring,
            "userTaxAddress": {"regionCode": self.settings.google_play_tax_region},
        }

    async def report_pending(self, result: Reconciled | None = None) -> int:
        """Send every waiting report to Google. Returns how many Google accepted."""
        async with self.db() as s:
            rows = (
                await s.execute(
                    select(PlayExternalTransaction, App)
                    .join(App, App.id == PlayExternalTransaction.app_id)
                    .where(PlayExternalTransaction.status == "pending")
                    .order_by(
                        PlayExternalTransaction.kind, PlayExternalTransaction.created_at
                    )  # initial first
                    .limit(self.settings.payments_reconcile_batch)
                )
            ).all()
        sent = 0
        for t, app in rows:
            if t.kind == "renewal":
                async with self.db() as s:
                    first = await s.get(PlayExternalTransaction, t.initial_id)
                if first is None or first.status != "reported":
                    continue  # Google must know the first one before a renewal can point at it
            try:
                await self.client(app).report_external_transaction(t.id, self.report_body(t))
            except ConflictError:  # already reported (an earlier attempt landed)
                pass
            except ServiceError as e:
                failed = isinstance(e, PlayPurchaseInvalid) or t.attempts + 1 >= REPORT_MAX_ATTEMPTS
                async with self.db.begin() as s:
                    await s.execute(
                        update(PlayExternalTransaction)
                        .where(PlayExternalTransaction.id == t.id)
                        .values(
                            attempts=PlayExternalTransaction.attempts + 1,
                            error=e.message[:1000],
                            status="failed" if failed else "pending",
                        )
                    )
                (log.error if failed else log.warning)("google play: report %s failed (%s)", t.id, e.message)
                if result is not None:
                    result.errors += 1
                continue
            async with self.db.begin() as s:
                await s.execute(
                    update(PlayExternalTransaction)
                    .where(PlayExternalTransaction.id == t.id)
                    .values(
                        status="reported",
                        error=None,
                        attempts=PlayExternalTransaction.attempts + 1,
                        reported_at=func.now(),
                    )
                )
            sent += 1
        return sent

    # ---- console ------------------------------------------------------------------------------------
    async def test_connection(self, app: App) -> tuple[bool, str]:
        """The service account can sign in and see the app (a lookup of a made-up purchase token: Google
        answers 'not found' only when it let us ask)."""
        try:
            await self.client(app).subscription("studio-connection-test")
        except PlayPurchaseInvalid:
            return True, f"connected to Google Play for {app.google_play_package}"
        except ServiceError as e:
            return False, e.message
        return True, f"connected to Google Play for {app.google_play_package}"
