"""Apple StoreKit 2 In-App Purchases and App Store Server Notifications v2.

On iOS, Rangpix sells auto-renewable subscriptions and fixed consumable coin packs through Apple
StoreKit 2. StoreKit 2 hands the app a signed JWS transaction (`VerificationResult.jwsRepresentation`),
which the app sends to Studio:

  * POST /v1/app/subscriptions/apple  verifies the StoreKit 2 JWS (ES256 + x5c chain to Apple Root CA - G3),
                                      starts the subscription or paid trial, and grants coins idempotently.
  * POST /v1/app/topups/apple         verifies the StoreKit 2 JWS for a consumable coin pack and grants
                                      coins idempotently (unique per transactionId).
  * POST /v1/webhooks/apple           receives App Store Server Notifications v2 (`signedPayload`) for
                                      renewals (`DID_RENEW`), cancellations (`DID_CHANGE_RENEWAL_STATUS`),
                                      grace periods (`DID_FAIL_TO_RENEW`), and expiries/refunds.

For local Simulator testing with Xcode's `.storekit` configuration file (which signs transactions
using Xcode's local self-signed test cert), set `APPLE_IAP_ALLOW_UNVERIFIED_DEV=true` in local dev only.
"""

from __future__ import annotations

import base64
import json
import logging
import uuid
from datetime import UTC, datetime, timedelta
from typing import TYPE_CHECKING

from cryptography import x509
from cryptography.exceptions import InvalidSignature
from cryptography.hazmat.primitives import hashes
from cryptography.hazmat.primitives.asymmetric import ec, utils
from sqlalchemy import func, select, update
from sqlalchemy.dialects.postgresql import insert as pg_insert
from sqlalchemy.exc import IntegrityError

from studio.db.tables import App, AppUser, CreditTopUp, PaymentEvent, PaymentOrder, Plan, Subscription
from studio.endusers.billing import (
    convert_trial,
    next_grant_after_extension,
    record_trial_claims,
    start_paid_trial,
    start_subscription,
    user_trial_hashes,
)
from studio.endusers.credits import apply_entry
from studio.errors import ConflictError, ServiceError, ValidationFailed

if TYPE_CHECKING:
    from studio.endusers.payments import PaymentService

log = logging.getLogger(__name__)

GATEWAY = "apple_iap"
# SHA-256 fingerprint of Apple Root CA - G3 (DER), used to anchor App Store JWS x5c chains.
APPLE_ROOT_CA_G3_SHA256 = "63343abfb89a6a03ebb57e9b3f5fa7be7c4f5c756f3017b3a8c488c3653e9179"


class AppleIAPUnavailable(ServiceError):
    status, code = 409, "payments_unavailable"


class ApplePurchaseInvalid(ServiceError):
    status, code = 422, "invalid_purchase"


class AppleNotificationRejected(ServiceError):
    status, code = 401, "invalid_signature"


def _b64url_decode(segment: str) -> bytes:
    padded = segment + "=" * (-len(segment) % 4)
    return base64.urlsafe_b64decode(padded)


def _ms_to_dt(ms: int | float | None) -> datetime | None:
    if ms is None:
        return None
    return datetime.fromtimestamp(float(ms) / 1000.0, tz=UTC)


def verify_apple_jws(
    signed_jws: str,
    *,
    allow_unverified_dev: bool = False,
    expected_root_sha256: str | None = APPLE_ROOT_CA_G3_SHA256,
) -> dict:
    """Verify an Apple StoreKit 2 / App Store Server Notifications v2 compact JWS (ES256 + x5c)."""
    parts = signed_jws.split(".")
    if len(parts) != 3:
        raise ApplePurchaseInvalid("the Apple signed payload is malformed")
    try:
        header = json.loads(_b64url_decode(parts[0]))
        payload = json.loads(_b64url_decode(parts[1]))
        raw_sig = _b64url_decode(parts[2])
    except (ValueError, UnicodeDecodeError) as e:
        raise ApplePurchaseInvalid("the Apple signed payload could not be decoded") from e

    x5c = header.get("x5c")
    if allow_unverified_dev and (not x5c or payload.get("environment") == "Xcode"):
        log.warning("apple_iap: accepting unverified local Xcode StoreKit payload (dev mode)")
        return payload

    if header.get("alg") != "ES256":
        raise ApplePurchaseInvalid("the Apple signed payload uses an unsupported algorithm")
    if not isinstance(x5c, list) or len(x5c) < 2:
        raise ApplePurchaseInvalid("the Apple signed payload is missing its certificate chain")

    try:
        certs = [x509.load_der_x509_certificate(base64.b64decode(c)) for c in x5c]
    except Exception as e:
        raise ApplePurchaseInvalid("the Apple certificate chain could not be parsed") from e

    # Verify each certificate in the chain is signed by the next one.
    for child, parent in zip(certs, certs[1:], strict=False):
        try:
            parent_pub = parent.public_key()
            if isinstance(parent_pub, ec.EllipticCurvePublicKey):
                parent_pub.verify(
                    child.signature, child.tbs_certificate_bytes, ec.ECDSA(child.signature_hash_algorithm)
                )
            else:
                raise ApplePurchaseInvalid("unexpected key type in Apple certificate chain")
        except InvalidSignature as e:
            raise ApplePurchaseInvalid("the Apple certificate chain signature is invalid") from e

    if expected_root_sha256:
        root_fp = certs[-1].fingerprint(hashes.SHA256()).hex().lower()
        if root_fp != expected_root_sha256.lower():
            raise ApplePurchaseInvalid("the Apple certificate chain does not anchor to Apple Root CA")

    # Convert raw IEEE P1363 ES256 signature (64 bytes: r || s) to ASN.1 DER for cryptography.
    if len(raw_sig) != 64:
        raise ApplePurchaseInvalid("the Apple JWS signature length is invalid")
    r = int.from_bytes(raw_sig[:32], "big")
    s = int.from_bytes(raw_sig[32:], "big")
    der_sig = utils.encode_dss_signature(r, s)

    leaf_pub = certs[0].public_key()
    if not isinstance(leaf_pub, ec.EllipticCurvePublicKey):
        raise ApplePurchaseInvalid("the Apple leaf certificate is not an EC key")
    signing_input = f"{parts[0]}.{parts[1]}".encode("ascii")
    try:
        leaf_pub.verify(der_sig, signing_input, ec.ECDSA(hashes.SHA256()))
    except InvalidSignature as e:
        raise ApplePurchaseInvalid("the Apple JWS signature is invalid") from e

    return payload


class AppleIAPService:
    def __init__(self, payments: PaymentService):
        self.payments = payments
        self.db = payments.db
        self.settings = payments.settings

    def _require_enabled(self, app: App) -> str:
        if not app.apple_iap_enabled or not app.apple_bundle_id:
            raise AppleIAPUnavailable("Apple In-App Purchase isn't enabled for this app")
        return app.apple_bundle_id

    async def purchase_subscription(
        self, app: App, user: AppUser, signed_transaction: str
    ) -> tuple[PaymentOrder, Plan]:
        bundle_id = self._require_enabled(app)
        tx = verify_apple_jws(
            signed_transaction,
            allow_unverified_dev=self.settings.apple_iap_allow_unverified_dev,
        )
        if tx.get("bundleId") != bundle_id:
            raise ApplePurchaseInvalid("this Apple purchase belongs to another app")

        account_token = tx.get("appAccountToken")
        if account_token and account_token.lower() != str(user.id).lower():
            raise ConflictError("this Apple purchase belongs to another account")

        product_id = tx.get("productId")
        txn_id = str(tx.get("transactionId") or "")
        orig_txn_id = str(tx.get("originalTransactionId") or txn_id)
        if not product_id or not txn_id:
            raise ApplePurchaseInvalid("the Apple transaction is missing productId or transactionId")

        expires_at = _ms_to_dt(tx.get("expiresDate"))
        is_intro_trial = tx.get("offerType") == 1

        async with self.db.begin() as s:
            plan = await s.scalar(
                select(Plan).where(Plan.app_id == app.id, Plan.apple_product_id == product_id)
            )
            if plan is None:
                raise ValidationFailed(f"no plan matches Apple product {product_id!r}", "signed_transaction")

            existing = await s.scalar(
                select(PaymentOrder).where(
                    PaymentOrder.app_id == app.id,
                    PaymentOrder.gateway == GATEWAY,
                    PaymentOrder.gateway_order_id == txn_id,
                )
            )
            if existing is not None:
                if existing.app_user_id != user.id:
                    raise ConflictError("this Apple purchase belongs to another account")
                return existing, plan

            locked_user = await s.scalar(select(AppUser).where(AppUser.id == user.id).with_for_update())
            now = datetime.now(UTC)

            existing_sub = await s.scalar(
                select(Subscription).where(
                    Subscription.provider == GATEWAY, Subscription.provider_ref == orig_txn_id
                )
            )
            if existing_sub is not None:
                if existing_sub.app_user_id != user.id:
                    raise ConflictError("this Apple subscription belongs to another account")
                sub = existing_sub
                if expires_at and expires_at > sub.current_period_end:
                    await s.execute(
                        update(Subscription)
                        .where(Subscription.id == sub.id)
                        .values(
                            status="active",
                            current_period_end=expires_at,
                            cancel_at_period_end=False,
                            updated_at=func.now(),
                        )
                    )
            else:
                # Cancel any prior free/expired trial row before starting Apple subscription
                await s.execute(
                    update(Subscription)
                    .where(
                        Subscription.app_user_id == locked_user.id,
                        Subscription.status == "active",
                        Subscription.provider == "trial",
                    )
                    .values(status="cancelled", next_credit_grant_at=None, updated_at=func.now())
                )
                if is_intro_trial and plan.trial_enabled:
                    trial_end = expires_at or (now + timedelta(days=plan.trial_days))
                    sub = await start_paid_trial(
                        s,
                        locked_user,
                        plan,
                        provider=GATEWAY,
                        provider_ref=orig_txn_id,
                        now=now,
                        trial_end=trial_end,
                    )
                    await record_trial_claims(
                        s,
                        app.id,
                        user_trial_hashes(
                            app.id,
                            google_sub=locked_user.google_sub,
                            apple_sub=locked_user.apple_sub,
                            email=locked_user.email,
                            phone=locked_user.phone,
                        ),
                    )
                else:
                    sub = await start_subscription(
                        s,
                        locked_user,
                        plan,
                        provider=GATEWAY,
                        provider_ref=orig_txn_id,
                        now=now,
                        period_end=expires_at,
                    )

            amount_minor = (
                plan.trial_price_minor if (is_intro_trial and plan.trial_enabled) else plan.price_minor
            )
            order = PaymentOrder(
                id=uuid.uuid4(),
                app_id=app.id,
                app_user_id=user.id,
                plan_id=plan.id,
                gateway=GATEWAY,
                amount_minor=amount_minor,
                currency=plan.currency,
                gateway_order_id=txn_id,
                trial_days=plan.trial_days if (is_intro_trial and plan.trial_enabled) else None,
                status="active",
                subscription_id=sub.id,
            )
            s.add(order)
            await s.flush()
            return order, plan

    async def purchase_topup(self, app: App, user: AppUser, signed_transaction: str) -> CreditTopUp:
        bundle_id = self._require_enabled(app)
        tx = verify_apple_jws(
            signed_transaction,
            allow_unverified_dev=self.settings.apple_iap_allow_unverified_dev,
        )
        if tx.get("bundleId") != bundle_id:
            raise ApplePurchaseInvalid("this Apple purchase belongs to another app")

        account_token = tx.get("appAccountToken")
        if account_token and account_token.lower() != str(user.id).lower():
            raise ConflictError("this Apple purchase belongs to another account")

        product_id = tx.get("productId")
        txn_id = str(tx.get("transactionId") or "")
        if not product_id or not txn_id:
            raise ApplePurchaseInvalid("the Apple transaction is missing productId or transactionId")

        packs = app.apple_iap_topup_packs or []
        pack = next((p for p in packs if p.get("product_id") == product_id), None)
        if pack is None:
            raise ValidationFailed(f"no coin pack matches Apple product {product_id!r}", "signed_transaction")

        credits = int(pack["credits"])
        amount_minor = int(pack.get("price_minor") or credits * app.topup_credit_price_minor)
        currency = str(pack.get("currency") or "INR")

        async with self.db.begin() as s:
            existing = await s.scalar(
                select(CreditTopUp).where(
                    CreditTopUp.app_id == app.id,
                    CreditTopUp.gateway == GATEWAY,
                    CreditTopUp.provider_transaction_id == txn_id,
                )
            )
            if existing is not None:
                if existing.app_user_id != user.id:
                    raise ConflictError("this Apple purchase belongs to another account")
                return existing

            topup = CreditTopUp(
                id=uuid.uuid4(),
                app_id=app.id,
                app_user_id=user.id,
                gateway=GATEWAY,
                credits=credits,
                amount_minor=amount_minor,
                currency=currency,
                gateway_order_id=txn_id,
                provider_transaction_id=txn_id,
                status="paid",
            )
            s.add(topup)
            await s.flush()
            await apply_entry(
                s,
                app_id=app.id,
                app_user_id=user.id,
                delta=credits,
                reason="topup",
                key=f"apple_topup:{txn_id}",
                note=f"Apple IAP top-up ({product_id})",
            )
            return topup

    async def handle_notification(self, signed_payload: str) -> str:
        """Process an App Store Server Notifications v2 webhook (`signedPayload`)."""
        try:
            outer = verify_apple_jws(
                signed_payload,
                allow_unverified_dev=self.settings.apple_iap_allow_unverified_dev,
            )
        except ApplePurchaseInvalid as e:
            raise AppleNotificationRejected(e.message) from e

        notification_uuid = outer.get("notificationUUID")
        notification_type = outer.get("notificationType") or "UNKNOWN"
        subtype = outer.get("subtype")
        data = outer.get("data") or {}
        bundle_id = data.get("bundleId")
        if not notification_uuid or not bundle_id:
            raise AppleNotificationRejected("notification is missing notificationUUID or bundleId")

        async with self.db() as s:
            app = await s.scalar(
                select(App).where(App.apple_bundle_id == bundle_id, App.deleted_at.is_(None))
            )
        if app is None:
            log.warning("apple webhook: unknown bundleId %s", bundle_id)
            return notification_type

        delivery_id = f"apple:{notification_uuid}"
        async with self.db.begin() as s:
            try:
                await s.execute(
                    pg_insert(PaymentEvent)
                    .values(
                        id=uuid.uuid4(),
                        app_id=app.id,
                        delivery_id=delivery_id,
                        event=f"{notification_type}:{subtype}" if subtype else notification_type,
                        payload=outer,
                    )
                    .on_conflict_do_nothing(index_elements=["delivery_id"])
                )
                ev = await s.scalar(select(PaymentEvent).where(PaymentEvent.delivery_id == delivery_id))
                if ev is None:
                    return notification_type
            except IntegrityError:
                return notification_type

        signed_tx = data.get("signedTransactionInfo")
        signed_renewal = data.get("signedRenewalInfo")
        tx = (
            verify_apple_jws(signed_tx, allow_unverified_dev=self.settings.apple_iap_allow_unverified_dev)
            if signed_tx
            else {}
        )
        renewal = (
            verify_apple_jws(
                signed_renewal, allow_unverified_dev=self.settings.apple_iap_allow_unverified_dev
            )
            if signed_renewal
            else {}
        )
        orig_txn_id = str(tx.get("originalTransactionId") or "")
        if not orig_txn_id:
            return notification_type

        async with self.db.begin() as s:
            sub = await s.scalar(
                select(Subscription)
                .where(Subscription.provider == GATEWAY, Subscription.provider_ref == orig_txn_id)
                .with_for_update()
            )
            if sub is None:
                return notification_type
            user = await s.scalar(select(AppUser).where(AppUser.id == sub.app_user_id).with_for_update())
            plan = await s.get(Plan, sub.plan_id)
            expires_at = _ms_to_dt(tx.get("expiresDate"))

            if notification_type == "DID_RENEW" and expires_at:
                if sub.trial_ends_at is not None:
                    await convert_trial(s, user, sub, plan, expires_at)
                elif expires_at > sub.current_period_end:
                    txn_id = str(tx.get("transactionId") or expires_at.isoformat())
                    await s.execute(
                        update(Subscription)
                        .where(Subscription.id == sub.id)
                        .values(
                            status="active",
                            current_period_end=expires_at,
                            cancel_at_period_end=False,
                            next_credit_grant_at=next_grant_after_extension(sub, expires_at),
                            updated_at=func.now(),
                        )
                    )
                    if plan and plan.credits_per_month:
                        await apply_entry(
                            s,
                            app_id=user.app_id,
                            app_user_id=user.id,
                            delta=plan.credits_per_month,
                            reason="subscription_grant",
                            key=f"apple_renew:{sub.id}:{txn_id}",
                            subscription_id=sub.id,
                            note=f"{plan.name}: renewal",
                        )
            elif notification_type == "DID_CHANGE_RENEWAL_STATUS":
                auto_renew = renewal.get("autoRenewStatus")
                await s.execute(
                    update(Subscription)
                    .where(Subscription.id == sub.id)
                    .values(cancel_at_period_end=(auto_renew == 0), updated_at=func.now())
                )
            elif notification_type in ("EXPIRED", "REVOKE", "REFUND"):
                new_status = "expired" if notification_type == "EXPIRED" else "cancelled"
                await s.execute(
                    update(Subscription)
                    .where(Subscription.id == sub.id)
                    .values(status=new_status, next_credit_grant_at=None, updated_at=func.now())
                )
            elif notification_type == "DID_FAIL_TO_RENEW" and subtype == "GRACE_PERIOD":
                grace_end = _ms_to_dt(renewal.get("gracePeriodExpiresDate"))
                if grace_end and grace_end > sub.current_period_end:
                    await s.execute(
                        update(Subscription)
                        .where(Subscription.id == sub.id)
                        .values(current_period_end=grace_end, updated_at=func.now())
                    )
        return notification_type
