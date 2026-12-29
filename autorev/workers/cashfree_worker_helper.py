"""
Cashfree background tasks: collect ON_DEMAND subscriptions as they come due, settle
charges whose webhook never arrived, and expire unpaid checkouts/top-ups.
"""
import logging

from app import cashfree_billing as billing
from app.api_handler.cashfree import CashfreeAPIHandler
from app.database import SessionLocal
from app.models.app import App
from app.models.cashfree import CashfreeApp
from phone_worker_helper import _single_flight

logger = logging.getLogger("autorev.worker")

LOCK_TTL_SECONDS = 50 * 60


def _cashfree_apps(db):
    return (
        db.query(App, CashfreeApp)
        .join(CashfreeApp, CashfreeApp.app_id == App.id)
        .filter(
            App.enabled.is_(True),
            App.cashfree_enabled.is_(True),
            CashfreeApp.cashfree_client_id.isnot(None),
            CashfreeApp.cashfree_client_secret.isnot(None),
        )
        .all()
    )


def _for_each_app(name: str, fn, *, lock_ttl: int = LOCK_TTL_SECONDS):
    db = SessionLocal()
    try:
        apps = _cashfree_apps(db)
    finally:
        db.close()
    if not apps:
        logger.info("%s: no Cashfree-enabled apps with credentials, skipping", name)
        return

    with _single_flight(f"lock:{name}", lock_ttl) as acquired:
        if not acquired:
            logger.info("%s: another run holds the lock, skipping", name)
            return
        db = SessionLocal()
        try:
            for app, detail in _cashfree_apps(db):
                handler = CashfreeAPIHandler(
                    detail.cashfree_client_id,
                    detail.cashfree_client_secret,
                    detail.cashfree_environment or "SANDBOX",
                )
                try:
                    counts = fn(db, handler, app.id)
                    logger.info("%s app=%s: %s", name, app.id, counts)
                except Exception:
                    db.rollback()
                    logger.exception("%s failed for app=%s", name, app.id)
        finally:
            db.close()


def _collect_cashfree_due():
    _for_each_app("cashfree-collect-due", billing.collect_due)


def _reconcile_cashfree():
    _for_each_app("cashfree-reconcile", billing.reconcile)


def _expire_cashfree_unpaid():
    _for_each_app("cashfree-expire-unpaid", billing.expire_unpaid, lock_ttl=10 * 60)
    _for_each_app("cashfree-expire-unpaid-payments", billing.expire_unpaid_payments, lock_ttl=10 * 60)
