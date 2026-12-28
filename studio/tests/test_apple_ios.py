"""Unit tests for Sign in with Apple (AppleVerifier), StoreKit 2 JWS verification (verify_apple_jws),
Apple trial anti-abuse hashes, and Apple plan/app schema validation (no Postgres required)."""

from __future__ import annotations

import base64
import json
import time
import uuid
from datetime import UTC, datetime, timedelta

import httpx
import pytest
import respx
from cryptography import x509
from cryptography.hazmat.primitives import hashes, serialization
from cryptography.hazmat.primitives.asymmetric import ec, padding, rsa, utils
from cryptography.x509.oid import NameOID

from studio.apps.service import AppFields
from studio.endusers.apple import AppleVerifier, InvalidAppleToken
from studio.endusers.apple_iap import ApplePurchaseInvalid, verify_apple_jws
from studio.endusers.billing import PlanFields, user_trial_hashes


def _b64url(data: bytes) -> str:
    return base64.urlsafe_b64encode(data).rstrip(b"=").decode("ascii")


def _make_rsa_jwk(priv: rsa.RSAPrivateKey, kid: str) -> dict:
    pub_nums = priv.public_key().public_numbers()
    n_bytes = pub_nums.n.to_bytes((pub_nums.n.bit_length() + 7) // 8, "big")
    e_bytes = pub_nums.e.to_bytes((pub_nums.e.bit_length() + 7) // 8, "big")
    return {
        "kty": "RSA",
        "kid": kid,
        "use": "sig",
        "alg": "RS256",
        "n": _b64url(n_bytes),
        "e": _b64url(e_bytes),
    }


def _sign_rs256(priv: rsa.RSAPrivateKey, kid: str, claims: dict) -> str:
    header = _b64url(json.dumps({"alg": "RS256", "kid": kid}).encode())
    payload = _b64url(json.dumps(claims).encode())
    sig = priv.sign(f"{header}.{payload}".encode("ascii"), padding.PKCS1v15(), hashes.SHA256())
    return f"{header}.{payload}.{_b64url(sig)}"


def _make_es256_chain():
    now = datetime.now(UTC)
    root_key = ec.generate_private_key(ec.SECP256R1())
    root_name = x509.Name([x509.NameAttribute(NameOID.COMMON_NAME, "Test Apple Root")])
    root_cert = (
        x509.CertificateBuilder()
        .subject_name(root_name)
        .issuer_name(root_name)
        .public_key(root_key.public_key())
        .serial_number(x509.random_serial_number())
        .not_valid_before(now - timedelta(days=1))
        .not_valid_after(now + timedelta(days=30))
        .add_extension(x509.BasicConstraints(ca=True, path_length=None), critical=True)
        .sign(root_key, hashes.SHA256())
    )
    leaf_key = ec.generate_private_key(ec.SECP256R1())
    leaf_name = x509.Name([x509.NameAttribute(NameOID.COMMON_NAME, "Test Apple Leaf")])
    leaf_cert = (
        x509.CertificateBuilder()
        .subject_name(leaf_name)
        .issuer_name(root_name)
        .public_key(leaf_key.public_key())
        .serial_number(x509.random_serial_number())
        .not_valid_before(now - timedelta(days=1))
        .not_valid_after(now + timedelta(days=30))
        .sign(root_key, hashes.SHA256())
    )
    return root_cert, leaf_cert, leaf_key


def _sign_es256_x5c(root_cert, leaf_cert, leaf_key, payload_dict: dict) -> str:
    x5c = [
        base64.b64encode(leaf_cert.public_bytes(serialization.Encoding.DER)).decode("ascii"),
        base64.b64encode(root_cert.public_bytes(serialization.Encoding.DER)).decode("ascii"),
    ]
    header = _b64url(json.dumps({"alg": "ES256", "x5c": x5c}).encode())
    payload = _b64url(json.dumps(payload_dict).encode())
    der_sig = leaf_key.sign(f"{header}.{payload}".encode("ascii"), ec.ECDSA(hashes.SHA256()))
    r, s = utils.decode_dss_signature(der_sig)
    raw_sig = r.to_bytes(32, "big") + s.to_bytes(32, "big")
    return f"{header}.{payload}.{_b64url(raw_sig)}"


async def test_apple_verifier_valid_and_errors():
    priv1 = rsa.generate_private_key(public_exponent=65537, key_size=2048)
    priv2 = rsa.generate_private_key(public_exponent=65537, key_size=2048)
    jwks_url = "https://appleid.apple.com/auth/keys"

    with respx.mock:
        route = respx.get(jwks_url).mock(
            side_effect=[
                httpx.Response(
                    200,
                    json={"keys": [_make_rsa_jwk(priv1, "k1")]},
                    headers={"cache-control": "max-age=3600"},
                ),
                httpx.Response(
                    200,
                    json={"keys": [_make_rsa_jwk(priv2, "k2")]},
                    headers={"cache-control": "max-age=3600"},
                ),
            ]
        )
        async with httpx.AsyncClient() as http:
            verifier = AppleVerifier(http, jwks_url)
            now = int(time.time())
            good = _sign_rs256(
                priv1,
                "k1",
                {
                    "iss": "https://appleid.apple.com",
                    "aud": "com.appjs.restyle",
                    "sub": "apple-u-1",
                    "email": "a@icloud.com",
                    "exp": now + 300,
                },
            )
            claims = await verifier.verify(good, ["com.appjs.restyle"])
            assert claims["sub"] == "apple-u-1"
            assert claims["email"] == "a@icloud.com"

            # Key rotation triggers a forced refresh
            rotated = _sign_rs256(
                priv2,
                "k2",
                {
                    "iss": "https://appleid.apple.com",
                    "aud": "com.appjs.restyle",
                    "sub": "apple-u-2",
                    "exp": now + 300,
                },
            )
            claims2 = await verifier.verify(rotated, ["com.appjs.restyle"])
            assert claims2["sub"] == "apple-u-2"
            assert route.call_count == 2

            # Wrong audience
            with pytest.raises(InvalidAppleToken):
                await verifier.verify(rotated, ["com.other.app"])

            # Expired token
            expired = _sign_rs256(
                priv2,
                "k2",
                {
                    "iss": "https://appleid.apple.com",
                    "aud": "com.appjs.restyle",
                    "sub": "apple-u-2",
                    "exp": now - 120,
                },
            )
            with pytest.raises(InvalidAppleToken):
                await verifier.verify(expired, ["com.appjs.restyle"])

            # Wrong issuer
            bad_iss = _sign_rs256(
                priv2,
                "k2",
                {
                    "iss": "https://evil.example",
                    "aud": "com.appjs.restyle",
                    "sub": "apple-u-2",
                    "exp": now + 300,
                },
            )
            with pytest.raises(InvalidAppleToken):
                await verifier.verify(bad_iss, ["com.appjs.restyle"])


def test_verify_apple_jws_chain_and_dev_mode():
    root_cert, leaf_cert, leaf_key = _make_es256_chain()
    root_fp = root_cert.fingerprint(hashes.SHA256()).hex()
    payload = {
        "transactionId": "2000000123",
        "originalTransactionId": "2000000123",
        "bundleId": "com.appjs.restyle",
        "productId": "com.appjs.restyle.monthly",
        "offerType": 1,
    }
    jws = _sign_es256_x5c(root_cert, leaf_cert, leaf_key, payload)

    decoded = verify_apple_jws(jws, expected_root_sha256=root_fp)
    assert decoded["transactionId"] == "2000000123"
    assert decoded["productId"] == "com.appjs.restyle.monthly"

    # Wrong root fingerprint rejected
    with pytest.raises(ApplePurchaseInvalid):
        verify_apple_jws(jws, expected_root_sha256="0" * 64)

    # Tampered payload rejected
    h, _, s = jws.split(".")
    tampered = f"{h}.{_b64url(json.dumps({**payload, 'productId': 'free'}).encode())}.{s}"
    with pytest.raises(ApplePurchaseInvalid):
        verify_apple_jws(tampered, expected_root_sha256=root_fp)

    # Dev mode accepts Xcode local StoreKit payload
    xcode_hdr = _b64url(json.dumps({"alg": "ES256"}).encode())
    xcode_body = _b64url(json.dumps({**payload, "environment": "Xcode"}).encode())
    xcode_jws = f"{xcode_hdr}.{xcode_body}.{_b64url(b'dev')}"
    assert verify_apple_jws(xcode_jws, allow_unverified_dev=True)["productId"] == "com.appjs.restyle.monthly"
    with pytest.raises(ApplePurchaseInvalid):
        verify_apple_jws(xcode_jws, allow_unverified_dev=False)


def test_apple_trial_hashes_and_schema_validation():
    app_id = uuid.uuid4()
    h1 = user_trial_hashes(app_id, apple_sub="001234.abcdef.5678", email="User@iCloud.com")
    h2 = user_trial_hashes(app_id, apple_sub="001234.abcdef.5678")
    assert len(h1) == 2
    assert h2[0] in h1

    plan = PlanFields(
        name="Monthly",
        price_minor=49900,
        credits_per_month=500,
        apple_product_id="com.appjs.restyle.monthly",
    )
    assert plan.apple_product_id == "com.appjs.restyle.monthly"

    app_fields = AppFields(
        name="Rangpix iOS",
        platform="ios",
        auth_apple_enabled=True,
        apple_bundle_id="com.appjs.restyle",
        apple_iap_enabled=True,
        apple_iap_topup_packs=[
            {
                "product_id": "com.appjs.restyle.coins_100",
                "credits": 100,
                "price_minor": 9900,
                "currency": "INR",
            }
        ],
    )
    assert app_fields.apple_bundle_id == "com.appjs.restyle"
