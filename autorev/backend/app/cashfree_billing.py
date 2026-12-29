"""Cashfree ON_DEMAND recurring billing: activation, collection, settlement, and expiry.

Mirrors app.razorpay_billing 1:1 so Studio receives identical states, dates, and outbound
webhooks (`gateway: "cashfree"`). All monetary values stored and returned here are in paise.
"""
import logging
from datetime import date, datetime, timedelta, timezone
from typing import Optional
from uuid import uuid4

from dateutil.relativedelta import relativedelta
from sqlalchemy.orm import Session

from app.api_handler.cashfree import CashfreeAPIHandler, CashfreeException, rupees_to_paise
from app.models import CashfreePayment, CashfreeSubscription, CashfreeTransaction

logger = logging.getLogger("autorev.cashfree")

IST = timezone(timedelta(hours=5, minutes=30))

COLLECT_AHEAD_DAYS = 1
TRIAL_CHARGE_LEAD = timedelta(hours=22)
MAX_ATTEMPTS_PER_CYCLE = 3
RETRY_AFTER = timedelta(hours=24)
IN_FLIGHT_WINDOW = timedelta(hours=72)
RECONCILE_AFTER = timedelta(hours=6)
ABANDONED_AFTER = timedelta(hours=1)
VALIDITY_GRACE_DAYS = 6

UNPAID_STATES = ("INITIATED", "AUTHORIZATION_PENDING")
ACTIVATABLE_STATES = (*UNPAID_STATES, "EXPIRED", "FAILED")
CHECKOUT_TTL = timedelta(hours=1)
FAILED_CHECKOUT_AFTER = timedelta(minutes=15)

# Cashfree remote subscription statuses
CF_ACTIVE_STATUSES = ("ACTIVE",)
CF_CANCELLED_STATUSES = ("CANCELLED", "CUSTOMER_CANCELLED", "EXPIRED", "COMPLETED")
CF_FAILED_STATUSES = ("BANK_APPROVAL_FAILED", "FAILED", "INITIALIZATION_FAILED")
CF_PAUSED_STATUSES = ("ON_HOLD", "PAUSED", "CUSTOMER_PAUSED")

# Cashfree remote payment statuses (both subscription charges and one-time orders)
CF_PAY_SUCCESS = ("SUCCESS", "CAPTURED")
CF_PAY_FAILED = ("FAILED", "CANCELLED", "USER_DROPPED", "VOID", "NOT_ATTEMPTED")
CF_PAY_IN_FLIGHT = ("PENDING", "INITIALIZED", "FORWARDED", "FLAGGED")

FREQUENCY_OFFSETS = {
    "DAILY": lambda d: d + timedelta(days=1),
    "WEEKLY": lambda d: d + timedelta(weeks=1),
    "FORTNIGHTLY": lambda d: d + timedelta(weeks=2),
    "MONTHLY": lambda d: d + relativedelta(months=1),
    "BIMONTHLY": lambda d: d + relativedelta(months=2),
    "QUARTERLY": lambda d: d + relativedelta(months=3),
    "HALFYEARLY": lambda d: d + relativedelta(months=6),
    "YEARLY": lambda d: d + relativedelta(years=1),
    "ON_DEMAND": lambda d: None,
}

MAX_EXTRA_NOTES = 7
RESERVED_NOTES = ("app_id", "subscription_id", "txn_id", "payment_ref")


def cashfree_tags(extra: Optional[dict], **ours: str) -> dict[str, str]:
    merged = {**(extra or {}), **ours}
    return {str(k): str(v)[:250] for k, v in list(merged.items())[:10]}


def get_next_payment_date(ref_date: date, frequency: str, trail_days: int = 0) -> Optional[date]:
    if trail_days > 0:
        return ref_date + timedelta(days=trail_days)
    fn = FREQUENCY_OFFSETS.get(frequency)
    if fn is None:
        raise ValueError(f"Unknown frequency: {frequency}")
    return fn(ref_date)


def date_to_epoch_ms(d: date) -> int:
    return int(datetime(d.year, d.month, d.day, tzinfo=timezone.utc).timestamp() * 1000)


def epoch_ms_to_date(ms: int) -> date:
    return datetime.fromtimestamp(ms / 1000, tz=timezone.utc).date()


def today_ist(now: Optional[datetime] = None) -> date:
    return (now or datetime.now(timezone.utc)).astimezone(IST).date()


def trial_end(sub: CashfreeSubscription) -> Optional[datetime]:
    start = sub.first_paid_at or sub.created_at
    if not sub.trail_days or sub.total_payments or not start:
        return None
    if start.tzinfo is None:
        start = start.replace(tzinfo=timezone.utc)
    return start + timedelta(days=sub.trail_days)


def validity_end_date(sub: CashfreeSubscription) -> Optional[str]:
    if not sub.next_payment_date:
        return None
    due = epoch_ms_to_date(sub.next_payment_date)
    if sub.state == "ACTIVE":
        return (due + timedelta(days=VALIDITY_GRACE_DAYS)).isoformat()
    if sub.state in ("HALTED", "CANCELLED"):
        return due.isoformat()
    return None


def announce(db: Session, *, changed=(), advanced=(), failed=(), paid=()) -> None:
    from app import webhooks

    try:
        if changed:
            webhooks.dispatch_state_changes(db, list(changed))
        moved = [(sub, prev) for sub, prev in advanced if sub.next_payment_date and sub.next_payment_date != prev]
        if moved:
            webhooks.dispatch_next_payment_updated(db, moved)
        failures = [t for t in failed if t.state == "FAILED"]
        if failures:
            webhooks.dispatch_payment_failed(db, failures)
        if paid:
            webhooks.dispatch_payment_succeeded(db, [p for p in paid if p.state == "PAID"])
    except Exception as e:
        db.rollback()
        logger.error("cashfree webhook dispatch failed: %s", e)


# ── Activation & First Payment ────────────────────────────────────────────────

def activate(
    sub: CashfreeSubscription,
    *,
    cf_subscription_id: Optional[str] = None,
    first_payment_id: Optional[str] = None,
    first_amount_paise: Optional[int] = None,
    paid_at: Optional[datetime] = None,
) -> bool:
    """Mark an authorised Cashfree subscription ACTIVE and schedule its next collection.
    Returns True if the state transitioned into ACTIVE now."""
    was_active = sub.state == "ACTIVE"
    if cf_subscription_id and not sub.cf_subscription_id:
        sub.cf_subscription_id = str(cf_subscription_id)
    if not sub.first_payment_id and first_payment_id:
        sub.first_payment_id = str(first_payment_id)
        sub.first_payment_amount = first_amount_paise or sub.first_payment_amount or sub.amount
        sub.first_paid_at = paid_at or datetime.now(timezone.utc)
    if sub.state in ACTIVATABLE_STATES:
        sub.state = "ACTIVE"
        if not sub.next_payment_date:
            start = sub.created_at.astimezone(IST).date() if sub.created_at else today_ist()
            next_date = get_next_payment_date(start, sub.frequency, sub.trail_days or 0)
            if next_date:
                sub.next_payment_date = date_to_epoch_ms(next_date)
    return not was_active and sub.state == "ACTIVE"


def _parse_cf_time(raw: Optional[str]) -> Optional[datetime]:
    if not raw:
        return None
    try:
        dt = datetime.fromisoformat(raw.replace("Z", "+00:00"))
        return dt if dt.tzinfo else dt.replace(tzinfo=IST)
    except ValueError:
        return None


def apply_remote_subscription(sub: CashfreeSubscription, remote: dict) -> bool:
    """Sync a CashfreeSubscription from a Cashfree GET /subscriptions/{id} payload.
    Returns True if sub.state changed."""
    prev_state = sub.state
    cf_status = (remote.get("subscription_status") or "").upper()
    cf_sub_id = remote.get("cf_subscription_id")
    if cf_sub_id and not sub.cf_subscription_id:
        sub.cf_subscription_id = str(cf_sub_id)

    auth = remote.get("authorization_details") or {}
    auth_status = (auth.get("authorization_status") or "").upper()
    auth_ref = auth.get("auth_reference") or (f"cf_auth_{cf_sub_id or sub.id}" if cf_status == "ACTIVE" else None)
    auth_amt = rupees_to_paise(auth.get("authorization_amount")) if auth.get("authorization_amount") is not None else None
    auth_time = _parse_cf_time(auth.get("authorization_time"))

    if cf_status in CF_ACTIVE_STATUSES or auth_status == "SUCCESS":
        if sub.state in ACTIVATABLE_STATES:
            activate(
                sub,
                cf_subscription_id=cf_sub_id,
                first_payment_id=auth_ref,
                first_amount_paise=auth_amt or sub.first_payment_amount or sub.amount,
                paid_at=auth_time,
            )
    elif cf_status in CF_CANCELLED_STATUSES:
        if sub.state in ("ACTIVE", "HALTED"):
            sub.state = "CANCELLED"
        elif sub.state in UNPAID_STATES:
            sub.state = "EXPIRED" if cf_status == "EXPIRED" else "FAILED"
    elif cf_status in CF_FAILED_STATUSES or auth_status == "FAILED":
        if sub.state in UNPAID_STATES:
            sub.state = "FAILED"

    return sub.state != prev_state


# ── Settlement ────────────────────────────────────────────────────────────────

def apply_success(txn: CashfreeTransaction, cf_payment_id: Optional[str]) -> None:
    if txn.state == "SUCCESS":
        return
    sub = txn.subscription
    txn.state = "SUCCESS"
    if cf_payment_id:
        txn.cf_payment_id = str(cf_payment_id)
    sub.total_payments = (sub.total_payments or 0) + 1
    sub.last_payment_status = "SUCCESS"
    paid_for = txn.payment_due_date or sub.next_payment_date
    if paid_for and paid_for == sub.next_payment_date:
        next_date = get_next_payment_date(epoch_ms_to_date(paid_for), sub.frequency, 0)
        if next_date:
            sub.next_payment_date = date_to_epoch_ms(next_date)
    if sub.state == "HALTED":
        sub.state = "ACTIVE"


def apply_failure(txn: CashfreeTransaction) -> None:
    if txn.state in ("SUCCESS", "FAILED"):
        return
    txn.state = "FAILED"
    txn.subscription.last_payment_status = "FAILED"


# ── Collection ────────────────────────────────────────────────────────────────

def _cycle_attempts(db: Session, sub: CashfreeSubscription) -> list[CashfreeTransaction]:
    return (
        db.query(CashfreeTransaction)
        .filter(
            CashfreeTransaction.subscription_id == sub.id,
            CashfreeTransaction.payment_due_date == sub.next_payment_date,
        )
        .order_by(CashfreeTransaction.created_at.desc())
        .all()
    )


def next_action(db: Session, sub: CashfreeSubscription, now: datetime) -> str:
    if sub.state != "ACTIVE" or not sub.next_payment_date:
        return "skip"
    due = epoch_ms_to_date(sub.next_payment_date)
    if due > today_ist(now) + timedelta(days=COLLECT_AHEAD_DAYS):
        return "skip"
    ends = trial_end(sub)
    if ends and now < ends - TRIAL_CHARGE_LEAD:
        return "skip"
    attempts = _cycle_attempts(db, sub)
    for a in attempts:
        if a.state == "SUCCESS":
            return "skip"
        created = a.created_at if a.created_at.tzinfo else a.created_at.replace(tzinfo=timezone.utc)
        if a.state in ("NOTIFIED", "INITIATED") and created > now - IN_FLIGHT_WINDOW:
            return "wait"
    failed = [a for a in attempts if a.state == "FAILED"]
    if len(failed) >= MAX_ATTEMPTS_PER_CYCLE:
        return "halt"
    if failed:
        last_created = failed[0].created_at if failed[0].created_at.tzinfo else failed[0].created_at.replace(tzinfo=timezone.utc)
        if last_created > now - RETRY_AFTER:
            return "wait"
    return "collect"


def compute_schedule_dt(now: datetime) -> datetime:
    """Compute a Cashfree UPI Autopay `payment_schedule_date` in IST that satisfies:
    1. Cashfree's 21:00 IST cut-off for T+1 UPI Autopay charges (with a 15-minute safety margin:
       from 20:45 IST onward on day T, schedule for T+2 at 09:00 IST).
    2. Mandatory 24h+ RBI Pre-Debit Notification window (at least 25 hours ahead).
    3. NPCI non-peak execution windows (before 10:00, 13:00–17:00, or after 21:30 IST).
    """
    now_ist = (now if now.tzinfo else now.replace(tzinfo=timezone.utc)).astimezone(IST)
    if now_ist.hour >= 21 or (now_ist.hour == 20 and now_ist.minute >= 45):
        target = now_ist.date() + timedelta(days=2)
        return datetime(target.year, target.month, target.day, 9, 0, 0, tzinfo=IST)

    earliest = (now_ist + timedelta(hours=25)).replace(microsecond=0)
    if 10 <= earliest.hour < 13:
        return datetime(earliest.year, earliest.month, earliest.day, 13, 30, 0, tzinfo=IST)
    if (17 <= earliest.hour < 21) or (earliest.hour == 21 and earliest.minute < 30):
        return datetime(earliest.year, earliest.month, earliest.day, 21, 45, 0, tzinfo=IST)
    return earliest


def start_collection(
    db: Session,
    handler: CashfreeAPIHandler,
    sub: CashfreeSubscription,
    now: Optional[datetime] = None,
) -> CashfreeTransaction:
    now = now or datetime.now(timezone.utc)
    schedule_dt = compute_schedule_dt(now)
    txn = CashfreeTransaction(
        id=f"cfp_{uuid4().hex[:20]}",
        subscription_id=sub.id,
        amount=sub.amount,
        state="NOTIFIED",
        payment_due_date=sub.next_payment_date,
        request_payload={"subscription_id": sub.id, "amount": sub.amount, "schedule_date": schedule_dt.isoformat()},
        created_at=now,
    )
    db.add(txn)
    db.commit()

    tags = cashfree_tags(sub.notes, app_id=sub.app_id, subscription_id=sub.id, txn_id=txn.id)
    try:
        resp = handler.raise_charge(
            subscription_id=sub.id,
            payment_id=txn.id,
            amount_paise=txn.amount,
            schedule_date_iso=schedule_dt.isoformat(),
            remarks=f"Renewal {sub.id}",
            notes=tags,
        )
    except CashfreeException as e:
        txn.state = "FAILED"
        txn.response_payload = {
            "error": str(e),
            "stage": "charge",
            "code": e.code,
            "status_code": e.status_code,
            "response": e.response_body,
        }
        sub.last_payment_status = "FAILED"
        db.commit()
        logger.warning("cashfree raise_charge failed for %s: %s (%s)", sub.id, e, e.response_body)
        return txn

    txn.cf_payment_id = str(resp.get("cf_payment_id")) if resp.get("cf_payment_id") else None
    txn.response_payload = resp
    remote_status = (resp.get("payment_status") or "").upper()
    if remote_status in CF_PAY_SUCCESS:
        apply_success(txn, txn.cf_payment_id)
    elif remote_status in CF_PAY_FAILED:
        apply_failure(txn)
    elif txn.state == "NOTIFIED":
        txn.state = "INITIATED"
    db.commit()
    return txn


def collect_due(
    db: Session,
    handler: CashfreeAPIHandler,
    app_id: str,
    now: Optional[datetime] = None,
    limit: int = 500,
) -> dict:
    now = now or datetime.now(timezone.utc)
    horizon = date_to_epoch_ms(today_ist(now) + timedelta(days=COLLECT_AHEAD_DAYS))
    subs = (
        db.query(CashfreeSubscription)
        .filter(
            CashfreeSubscription.app_id == app_id,
            CashfreeSubscription.state == "ACTIVE",
            CashfreeSubscription.next_payment_date <= horizon,
        )
        .order_by(CashfreeSubscription.next_payment_date)
        .limit(limit)
        .all()
    )
    counts = {"collect": 0, "wait": 0, "halt": 0, "skip": 0, "cancelled": 0}
    changed, advanced, failed = [], [], []
    for sub in subs:
        action = next_action(db, sub, now)
        if action != "collect":
            counts[action] += 1
            if action == "halt":
                sub.state = "HALTED"
                sub.last_payment_status = "FAILED"
                db.commit()
                changed.append(sub)
                logger.info("cashfree subscription %s halted after %d failed attempts", sub.id, MAX_ATTEMPTS_PER_CYCLE)
            continue

        # Pre-collection mandate check: avoid raising a doomed charge if customer cancelled in UPI app.
        try:
            remote = handler.fetch_subscription(sub.id)
        except CashfreeException as e:
            if e.status_code == 404:
                sub.state = "CANCELLED"
                db.commit()
                changed.append(sub)
                counts["cancelled"] += 1
                continue
            logger.warning("cashfree pre-collect status check failed for %s: %s; proceeding", sub.id, e)
        else:
            remote_status = (remote.get("subscription_status") or "").upper()
            if remote_status in CF_CANCELLED_STATUSES:
                sub.state = "CANCELLED"
                db.commit()
                changed.append(sub)
                counts["cancelled"] += 1
                continue
            if remote_status in CF_PAUSED_STATUSES:
                counts["wait"] += 1
                continue

        prev_due = sub.next_payment_date
        txn = start_collection(db, handler, sub, now=now)
        counts["collect"] += 1
        if txn.state == "SUCCESS":
            advanced.append((sub, prev_due))
        elif txn.state == "FAILED":
            failed.append(txn)

    announce(db, changed=changed, advanced=advanced, failed=failed)
    return counts


# ── Reconciliation & Expiry ──────────────────────────────────────────────────

def reconcile(
    db: Session,
    handler: CashfreeAPIHandler,
    app_id: str,
    now: Optional[datetime] = None,
    limit: int = 200,
) -> dict:
    now = now or datetime.now(timezone.utc)
    txns = (
        db.query(CashfreeTransaction)
        .join(CashfreeSubscription)
        .filter(
            CashfreeSubscription.app_id == app_id,
            CashfreeTransaction.state.in_(["NOTIFIED", "INITIATED"]),
        )
        .order_by(CashfreeTransaction.created_at)
        .limit(limit)
        .all()
    )
    counts = {"settled": 0, "failed": 0, "pending": 0}
    advanced, failed, changed = [], [], []
    for txn in txns:
        created = txn.created_at if txn.created_at.tzinfo else txn.created_at.replace(tzinfo=timezone.utc)
        min_age = ABANDONED_AFTER if txn.state == "NOTIFIED" else RECONCILE_AFTER
        if created > now - min_age:
            counts["pending"] += 1
            continue
        try:
            remote = handler.fetch_subscription_payment(txn.subscription_id, txn.id)
        except CashfreeException as e:
            if e.status_code == 404 and txn.state == "NOTIFIED":
                apply_failure(txn)
                db.commit()
                failed.append(txn)
                counts["failed"] += 1
            else:
                logger.warning("cashfree reconcile failed for txn %s: %s", txn.id, e)
                counts["pending"] += 1
            continue

        status = (remote.get("payment_status") or "").upper()
        prev_due = txn.subscription.next_payment_date
        prev_state = txn.subscription.state
        if status in CF_PAY_SUCCESS:
            apply_success(txn, remote.get("cf_payment_id"))
            txn.response_payload = remote
            db.commit()
            advanced.append((txn.subscription, prev_due))
            if prev_state != txn.subscription.state:
                changed.append(txn.subscription)
            counts["settled"] += 1
        elif status in CF_PAY_FAILED:
            apply_failure(txn)
            txn.response_payload = remote
            db.commit()
            failed.append(txn)
            counts["failed"] += 1
        else:
            counts["pending"] += 1

    announce(db, changed=changed, advanced=advanced, failed=failed)
    return counts


def expire_unpaid(
    db: Session,
    handler: CashfreeAPIHandler,
    app_id: str,
    now: Optional[datetime] = None,
    limit: int = 200,
) -> dict:
    now = now or datetime.now(timezone.utc)
    min_age = min(CHECKOUT_TTL, FAILED_CHECKOUT_AFTER)
    subs = (
        db.query(CashfreeSubscription)
        .filter(
            CashfreeSubscription.app_id == app_id,
            CashfreeSubscription.state.in_(UNPAID_STATES),
            CashfreeSubscription.created_at < now - min_age,
        )
        .order_by(CashfreeSubscription.created_at.desc())
        .limit(limit)
        .all()
    )
    counts = {"expired": 0, "failed": 0, "activated": 0, "waiting": 0}
    activated = []
    for sub in subs:
        created = sub.created_at if sub.created_at.tzinfo else sub.created_at.replace(tzinfo=timezone.utc)
        past_ttl = created < now - CHECKOUT_TTL
        try:
            remote = handler.fetch_subscription(sub.id)
        except CashfreeException as e:
            if e.status_code == 404 and past_ttl:
                sub.state = "EXPIRED"
                db.commit()
                counts["expired"] += 1
            else:
                logger.warning("cashfree expire_unpaid lookup failed for %s: %s", sub.id, e)
                counts["waiting"] += 1
            continue

        db.flush()
        db.refresh(sub, with_for_update=True)
        if sub.state in UNPAID_STATES:
            cf_status = (remote.get("subscription_status") or "").upper()
            auth_status = ((remote.get("authorization_details") or {}).get("authorization_status") or "").upper()
            if cf_status in CF_ACTIVE_STATUSES or auth_status == "SUCCESS":
                apply_remote_subscription(sub, remote)
                activated.append(sub)
                counts["activated"] += 1
            elif cf_status in CF_FAILED_STATUSES or auth_status == "FAILED":
                sub.state = "FAILED"
                counts["failed"] += 1
            elif past_ttl and cf_status != "BANK_APPROVAL_PENDING":
                sub.state = "EXPIRED"
                counts["expired"] += 1
            else:
                counts["waiting"] += 1
        db.commit()
    announce(db, changed=activated)
    return counts


def settle_payment(
    payment: CashfreePayment,
    *,
    cf_payment_id: Optional[str] = None,
    paid_at: Optional[datetime] = None,
) -> bool:
    """Mark a one-time CashfreePayment PAID. Returns True if it transitioned now."""
    if payment.state == "PAID":
        return False
    payment.state = "PAID"
    if cf_payment_id and not payment.cf_payment_id:
        payment.cf_payment_id = str(cf_payment_id)
    payment.paid_at = paid_at or datetime.now(timezone.utc)
    return True


def expire_unpaid_payments(
    db: Session,
    handler: CashfreeAPIHandler,
    app_id: str,
    now: Optional[datetime] = None,
    limit: int = 200,
) -> dict:
    now = now or datetime.now(timezone.utc)
    min_age = min(CHECKOUT_TTL, FAILED_CHECKOUT_AFTER)
    rows = (
        db.query(CashfreePayment)
        .filter(
            CashfreePayment.app_id == app_id,
            CashfreePayment.state == "PENDING",
            CashfreePayment.created_at < now - min_age,
        )
        .order_by(CashfreePayment.created_at.desc())
        .limit(limit)
        .all()
    )
    counts = {"expired": 0, "failed": 0, "paid": 0, "waiting": 0}
    paid_now = []
    for p in rows:
        created = p.created_at if p.created_at.tzinfo else p.created_at.replace(tzinfo=timezone.utc)
        past_ttl = created < now - CHECKOUT_TTL
        try:
            order = handler.fetch_order(p.id)
            order_status = (order.get("order_status") or "").upper()
            items = handler.fetch_order_payments(p.id) if order_status in ("PAID", "ACTIVE") else []
        except CashfreeException as e:
            logger.warning("cashfree unpaid one-time payment lookup failed for %s: %s", p.id, e)
            continue

        captured_id = next(
            (str(i.get("cf_payment_id")) for i in items if (i.get("payment_status") or "").upper() in CF_PAY_SUCCESS),
            None,
        )
        in_flight = any((i.get("payment_status") or "").upper() in CF_PAY_IN_FLIGHT for i in items)
        all_failed = bool(items) and all((i.get("payment_status") or "").upper() in CF_PAY_FAILED for i in items)

        db.flush()
        db.refresh(p, with_for_update=True)
        if p.state == "PENDING":
            if order_status == "PAID" or captured_id:
                settle_payment(p, cf_payment_id=captured_id, paid_at=now)
                paid_now.append(p)
                counts["paid"] += 1
            elif in_flight:
                counts["waiting"] += 1
            elif all_failed or order_status == "TERMINATED":
                p.state = "FAILED"
                counts["failed"] += 1
            elif past_ttl or order_status == "EXPIRED":
                p.state = "EXPIRED"
                counts["expired"] += 1
            else:
                counts["waiting"] += 1
        db.commit()
    if paid_now:
        announce(db, paid=paid_now)
    return counts


def refresh_subscription(
    db: Session,
    handler: CashfreeAPIHandler,
    sub: CashfreeSubscription,
) -> tuple[CashfreeSubscription, Optional[str]]:
    """Live-sync one Cashfree subscription and any in-flight renewal transactions."""
    remote = handler.fetch_subscription(sub.id)
    remote_status = (remote.get("subscription_status") or "").upper() or None
    changed_list, advanced, failed = [], [], []

    if apply_remote_subscription(sub, remote):
        changed_list.append(sub)

    unsettled = (
        db.query(CashfreeTransaction)
        .filter(
            CashfreeTransaction.subscription_id == sub.id,
            CashfreeTransaction.state.in_(["NOTIFIED", "INITIATED"]),
        )
        .all()
    )
    for txn in unsettled:
        try:
            rem_pay = handler.fetch_subscription_payment(sub.id, txn.id)
        except CashfreeException:
            continue
        pstatus = (rem_pay.get("payment_status") or "").upper()
        prev_due = sub.next_payment_date
        if pstatus in CF_PAY_SUCCESS:
            apply_success(txn, rem_pay.get("cf_payment_id"))
            txn.response_payload = rem_pay
            advanced.append((sub, prev_due))
        elif pstatus in CF_PAY_FAILED:
            apply_failure(txn)
            txn.response_payload = rem_pay
            failed.append(txn)

    db.commit()
    db.refresh(sub)
    announce(db, changed=changed_list, advanced=advanced, failed=failed)
    return sub, remote_status
