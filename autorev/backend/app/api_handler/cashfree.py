"""Cashfree Payment Gateway (Subscriptions ON_DEMAND + One-Time Orders) API client.

All amounts inside AutoRev are stored and passed in paise (integers). Cashfree PG APIs
(version 2025-01-01) accept and return amounts in rupees (floats/decimals), so conversion
happens strictly at this boundary via `paise_to_rupees` / `rupees_to_paise`.
"""
import base64
import hashlib
import hmac
import logging
from decimal import Decimal, ROUND_HALF_UP
from typing import Any, Dict, Optional

import httpx

logger = logging.getLogger("autorev.cashfree")

CASHFREE_URLS = {
    "SANDBOX": "https://sandbox.cashfree.com/pg",
    "PRODUCTION": "https://api.cashfree.com/pg",
}
CASHFREE_API_VERSION = "2025-01-01"


def paise_to_rupees(paise: int) -> float:
    return float((Decimal(paise) / Decimal(100)).quantize(Decimal("0.01"), rounding=ROUND_HALF_UP))


def rupees_to_paise(amount: Any) -> int:
    if amount is None:
        return 0
    return int((Decimal(str(amount)) * Decimal(100)).quantize(Decimal("1"), rounding=ROUND_HALF_UP))


class CashfreeException(Exception):
    def __init__(self, message, code=None, status_code=None, response_body=None):
        super().__init__(message)
        self.code = code
        self.status_code = status_code
        self.response_body = response_body


class CashfreeAPIHandler:
    def __init__(self, client_id: str, client_secret: str, environment: str = "SANDBOX"):
        self.client_id = client_id
        self.client_secret = client_secret
        self.environment = (environment or "SANDBOX").upper()
        self.base_url = CASHFREE_URLS.get(self.environment, CASHFREE_URLS["SANDBOX"])

    def _headers(self) -> dict[str, str]:
        return {
            "x-client-id": self.client_id,
            "x-client-secret": self.client_secret,
            "x-api-version": CASHFREE_API_VERSION,
            "Content-Type": "application/json",
            "Accept": "application/json",
        }

    def _request(self, method: str, path: str, **kwargs) -> Any:
        url = f"{self.base_url}{path}"
        logger.info("Cashfree %s %s (%s)", method, url, self.environment)

        with httpx.Client(timeout=30, headers=self._headers()) as client:
            response = client.request(method, url, **kwargs)

        try:
            data = response.json()
        except Exception:
            data = {}

        if not response.is_success:
            if isinstance(data, dict):
                msg = data.get("message") or data.get("error") or f"Cashfree HTTP {response.status_code}"
                code = data.get("code") or data.get("type")
            else:
                msg = f"Cashfree HTTP {response.status_code}"
                code = None
            raise CashfreeException(msg, code=code, status_code=response.status_code, response_body=data)

        return data

    # ── Subscriptions (ON_DEMAND) ──────────────────────────────────────────────

    def create_subscription(
        self,
        *,
        subscription_id: str,
        name: str,
        email: str,
        phone: str,
        max_amount_paise: int,
        first_amount_paise: int,
        expire_at_iso: str,
        plan_name: str = "AutoRev Plan",
        method: str = "upi",
        notes: Optional[dict[str, str]] = None,
    ) -> dict:
        """Create an ON_DEMAND subscription so AutoRev controls trial days, retries, and renewals."""
        payment_methods = ["upi"] if method == "upi" else [method]
        payload: Dict[str, Any] = {
            "subscription_id": subscription_id,
            "customer_details": {
                "customer_name": name,
                "customer_email": email,
                "customer_phone": phone,
            },
            "plan_details": {
                "plan_name": plan_name[:50],
                "plan_type": "ON_DEMAND",
                "plan_currency": "INR",
                "plan_max_amount": paise_to_rupees(max_amount_paise),
            },
            "authorization_details": {
                "authorization_amount": paise_to_rupees(first_amount_paise),
                "authorization_amount_refund": False,
                "payment_methods": payment_methods,
            },
            "subscription_expiry_time": expire_at_iso,
        }
        if notes:
            payload["subscription_tags"] = {str(k): str(v)[:250] for k, v in list(notes.items())[:10]}
        return self._request("POST", "/subscriptions", json=payload)

    def fetch_subscription(self, subscription_id: str) -> dict:
        return self._request("GET", f"/subscriptions/{subscription_id}")

    def raise_charge(
        self,
        *,
        subscription_id: str,
        payment_id: str,
        amount_paise: int,
        schedule_date_iso: str,
        remarks: str = "Subscription renewal",
        notes: Optional[dict[str, str]] = None,
    ) -> dict:
        """POST /pg/subscriptions/pay (payment_type: CHARGE) for an ON_DEMAND mandate."""
        payload: Dict[str, Any] = {
            "subscription_id": subscription_id,
            "payment_id": payment_id,
            "payment_amount": paise_to_rupees(amount_paise),
            "payment_schedule_date": schedule_date_iso,
            "payment_remarks": remarks[:100],
            "payment_type": "CHARGE",
        }
        if notes:
            payload["payment_tags"] = {str(k): str(v)[:250] for k, v in list(notes.items())[:10]}
        return self._request("POST", "/subscriptions/pay", json=payload)

    def fetch_subscription_payment(self, subscription_id: str, payment_id: str) -> dict:
        return self._request("GET", f"/subscriptions/{subscription_id}/payments/{payment_id}")

    def cancel_subscription(self, subscription_id: str) -> dict:
        """Cancel a subscription mandate so no further charges can be raised."""
        return self._request(
            "POST",
            f"/subscriptions/{subscription_id}/manage",
            json={"subscription_id": subscription_id, "action": "CANCEL"},
        )

    # ── One-Time Orders (Top-Ups) ──────────────────────────────────────────────

    def create_order(
        self,
        *,
        order_id: str,
        amount_paise: int,
        customer_id: str,
        name: str,
        email: str,
        phone: str,
        notes: Optional[dict[str, str]] = None,
    ) -> dict:
        payload: Dict[str, Any] = {
            "order_id": order_id,
            "order_amount": paise_to_rupees(amount_paise),
            "order_currency": "INR",
            "customer_details": {
                "customer_id": customer_id,
                "customer_name": name,
                "customer_email": email,
                "customer_phone": phone,
            },
        }
        if notes:
            payload["order_tags"] = {str(k): str(v)[:250] for k, v in list(notes.items())[:10]}
        return self._request("POST", "/orders", json=payload)

    def fetch_order(self, order_id: str) -> dict:
        return self._request("GET", f"/orders/{order_id}")

    def fetch_order_payments(self, order_id: str) -> list[dict]:
        data = self._request("GET", f"/orders/{order_id}/payments")
        return data if isinstance(data, list) else data.get("items", [])

    # ── Health / Credentials Probe ─────────────────────────────────────────────

    def test_credentials(self) -> bool:
        """Probe a non-existent order id: 404/400 means credentials are valid; 401/403 means invalid."""
        try:
            self.fetch_order("autorev-probe-nonexistent")
            return True
        except CashfreeException as e:
            if e.status_code in (401, 403):
                raise
            return True

    # ── Webhooks ───────────────────────────────────────────────────────────────

    @staticmethod
    def verify_webhook_signature(body: bytes, timestamp: str, signature: str, secret: str) -> bool:
        if not timestamp or not signature or not secret:
            return False
        signed_payload = timestamp.encode("utf-8") + body
        digest = hmac.new(secret.encode("utf-8"), signed_payload, hashlib.sha256).digest()
        expected = base64.b64encode(digest).decode("utf-8")
        return hmac.compare_digest(expected, signature)


def get_handler(detail) -> CashfreeAPIHandler:
    """Create a CashfreeAPIHandler from a CashfreeApp DB row."""
    if not detail or not detail.cashfree_client_id or not detail.cashfree_client_secret:
        from fastapi import HTTPException
        raise HTTPException(status_code=400, detail="Cashfree credentials not configured for this app")
    return CashfreeAPIHandler(
        client_id=detail.cashfree_client_id,
        client_secret=detail.cashfree_client_secret,
        environment=detail.cashfree_environment or "SANDBOX",
    )
