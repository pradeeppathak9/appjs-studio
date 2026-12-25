"""One-time payments: an order with no mandate, marked PAID by a poll or by Razorpay's webhook,
announced to the integration once."""
import pytest

from app import webhooks
from app.api_handler.razorpay import RazorpayException
from app.models import App, RazorpayPayment, RazorpaySubscription
from app.models.webhook import WebhookDelivery
from tests.conftest import APP_ID, AUTH, BASE, send_webhook

PAY = {
    "name": "Jane Doe", "email": "jane@example.com", "phone_number": "9876543210", "amount": 50000,
    "external_ref": "studio-topup:1", "notes": {"app": "restyle-ai", "coins": "500"},
}


@pytest.fixture
def hooks(db, monkeypatch):
    app = db.get(App, APP_ID)
    app.webhook_url, app.webhook_secret, app.webhook_enabled = "https://studio.example.com/hook", "whsec_out", True
    db.commit()
    monkeypatch.setattr(webhooks, "enqueue", lambda ids: None)


def start(client, rzp, **overrides):
    rzp.routes["POST /orders"] = {"id": "order_once", "amount": 50000, "currency": "INR"}
    r = client.post(f"{BASE}/payments", json={**PAY, **overrides}, headers=AUTH)
    assert r.status_code == 200, r.text
    return r.json()


def captured(event="payment.captured", order="order_once"):
    return {"event": event, "payload": {"payment": {"entity": {"id": "pay_1", "order_id": order}}}}


def announced(db):
    return db.query(WebhookDelivery).filter(WebhookDelivery.event == "payment.succeeded").all()


def test_creates_a_plain_auto_captured_order_with_no_mandate(db, client, rzp):
    body = start(client, rzp)
    assert (body["state"], body["amount"], body["external_ref"]) == ("PENDING", 50000, "studio-topup:1")
    assert (body["razorpay_key_id"], body["razorpay_order_id"]) == ("rzp_test_x", "order_once")
    assert rzp.calls == [("POST", "/orders", {
        "amount": 50000, "currency": "INR", "payment_capture": True,
        "notes": {**PAY["notes"], "app_id": APP_ID, "payment_ref": body["payment_id"]},
    })]
    assert db.query(RazorpaySubscription).count() == 0


def test_bad_requests_never_reach_razorpay(client, rzp):
    for bad in ({"amount": 0}, {"amount": 99}, {"phone_number": "123"}, {"notes": {"payment_ref": "x"}}, {"name": " "}):
        assert client.post(f"{BASE}/payments", json={**PAY, **bad}, headers=AUTH).status_code == 422, bad
    assert client.post(f"{BASE}/payments", json=PAY, headers={"Authorization": "Bearer no"}).status_code == 401
    assert rzp.calls == []


def test_a_refused_order_is_a_502_and_saves_nothing(db, client, rzp):
    rzp.routes["POST /orders"] = RazorpayException("nope")
    assert client.post(f"{BASE}/payments", json=PAY, headers=AUTH).status_code == 502
    assert db.query(RazorpayPayment).count() == 0


def test_polling_marks_it_paid_and_then_stops_asking_razorpay(db, client, rzp, hooks):
    pid = start(client, rzp)["payment_id"]
    rzp.routes["GET /orders/order_once"] = {"id": "order_once", "status": "attempted"}
    assert client.get(f"{BASE}/payments/{pid}", headers=AUTH).json()["state"] == "PENDING"
    rzp.routes["GET /orders/order_once"] = {"id": "order_once", "status": "paid"}
    rzp.routes["GET /orders/order_once/payments"] = {
        "items": [{"id": "pay_0", "status": "failed"}, {"id": "pay_1", "status": "captured"}]
    }
    body = client.get(f"{BASE}/payments/{pid}", headers=AUTH).json()
    assert (body["state"], body["razorpay_payment_id"]) == ("PAID", "pay_1") and body["paid_at"]
    calls = len(rzp.calls)
    assert client.get(f"{BASE}/payments/{pid}", headers=AUTH).json() == body
    assert len(rzp.calls) == calls
    [d] = announced(db)
    assert d.object_id == pid and d.payload["data"]["external_ref"] == "studio-topup:1"


def test_webhooks_mark_it_paid_once(db, client, rzp, hooks):
    pid = start(client, rzp)["payment_id"]
    for event in ("payment.authorized", "payment.failed"):  # the payer can try the same order again
        assert send_webhook(client, captured(event)).status_code == 200
    db.expire_all()
    assert db.get(RazorpayPayment, pid).state == "PENDING" and announced(db) == []
    for event in ("payment.captured", "order.paid", "payment.captured"):  # Razorpay sends both, and redelivers
        assert send_webhook(client, captured(event)).status_code == 200
    db.expire_all()
    p = db.get(RazorpayPayment, pid)
    assert (p.state, p.razorpay_payment_id) == ("PAID", "pay_1")
    assert len(announced(db)) == 1


def test_another_order_or_app_does_not_touch_it(db, client, rzp, hooks):
    pid = start(client, rzp)["payment_id"]
    send_webhook(client, captured(order="order_other"))
    db.expire_all()
    assert db.get(RazorpayPayment, pid).state == "PENDING"
    db.add(App(id="app_2", slug="other", name="Other", api_key="z" * 32, razorpay_enabled=True, enabled=True))
    db.commit()
    r = client.get(f"/api/v1/app_2/razorpay/payments/{pid}", headers={"Authorization": "Bearer " + "z" * 32})
    assert r.status_code == 404


def test_the_docs_sample_has_the_real_shape():
    sample = webhooks.sample_payload("payment.succeeded", "a1", "Restyle", "razorpay")
    assert sample["data"]["state"] == "PAID" and sample["data"]["external_ref"]
