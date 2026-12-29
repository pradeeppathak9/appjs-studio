"""Verifying Sign in with Apple identity tokens (JWTs signed by Apple with RS256).

Apple publishes its public keys as a JWKS at https://appleid.apple.com/auth/keys. We cache the keys
for as long as Cache-Control allows (refreshing once on unknown `kid`), verify the RS256 signature
using `cryptography`, and check `iss`, `aud` (the app's bundle id / Services id), `exp`, and `sub`."""

from __future__ import annotations

import asyncio
import base64
import json
import re
import time

import httpx
from cryptography.exceptions import InvalidSignature
from cryptography.hazmat.primitives import hashes
from cryptography.hazmat.primitives.asymmetric import padding, rsa

from studio.errors import ServiceError, UnavailableError

APPLE_ISSUER = "https://appleid.apple.com"
MAX_AGE_RE = re.compile(r"max-age=(\d+)")
CLOCK_SKEW_S = 30


class InvalidAppleToken(ServiceError):
    status, code = 401, "invalid_token"


def _b64url_decode(segment: str) -> bytes:
    padded = segment + "=" * (-len(segment) % 4)
    return base64.urlsafe_b64decode(padded)


def _rsa_key_from_jwk(jwk: dict) -> rsa.RSAPublicKey:
    n = int.from_bytes(_b64url_decode(jwk["n"]), "big")
    e = int.from_bytes(_b64url_decode(jwk["e"]), "big")
    return rsa.RSAPublicNumbers(e, n).public_key()


class AppleVerifier:
    def __init__(self, http: httpx.AsyncClient, jwks_url: str = "https://appleid.apple.com/auth/keys"):
        self.http = http
        self.jwks_url = jwks_url
        self.keys: dict[str, rsa.RSAPublicKey] | None = None
        self.keys_expire_at = 0.0
        self._lock = asyncio.Lock()

    async def _fetch_keys(self, force: bool = False) -> dict[str, rsa.RSAPublicKey]:
        async with self._lock:
            if self.keys is not None and not force and time.monotonic() < self.keys_expire_at:
                return self.keys
            try:
                r = await self.http.get(self.jwks_url, timeout=10)
                r.raise_for_status()
                raw = r.json()
                keys = {
                    k["kid"]: _rsa_key_from_jwk(k)
                    for k in raw.get("keys", [])
                    if k.get("kty") == "RSA" and k.get("kid") and k.get("n") and k.get("e")
                }
            except (httpx.HTTPError, ValueError, KeyError) as e:
                if self.keys is not None:
                    return self.keys
                raise UnavailableError("couldn't reach Apple to check the sign-in; try again") from e
            m = MAX_AGE_RE.search(r.headers.get("cache-control", ""))
            self.keys = keys
            self.keys_expire_at = time.monotonic() + (int(m.group(1)) if m else 3600)
            return keys

    async def verify(self, token: str, audiences: list[str]) -> dict:
        """Verify an Apple identity token and return its claims, or raise InvalidAppleToken."""
        if not audiences:
            raise InvalidAppleToken("Sign in with Apple isn't set up for this app")
        parts = token.split(".")
        if len(parts) != 3:
            raise InvalidAppleToken("the Apple sign-in token is malformed")
        try:
            header = json.loads(_b64url_decode(parts[0]))
            claims = json.loads(_b64url_decode(parts[1]))
            signature = _b64url_decode(parts[2])
        except (ValueError, UnicodeDecodeError) as e:
            raise InvalidAppleToken("the Apple sign-in token could not be decoded") from e

        if header.get("alg") != "RS256":
            raise InvalidAppleToken("the Apple sign-in token uses an unsupported algorithm")
        kid = header.get("kid")
        if not kid:
            raise InvalidAppleToken("the Apple sign-in token has no key id")

        keys = await self._fetch_keys()
        pub = keys.get(kid)
        if pub is None:
            keys = await self._fetch_keys(force=True)
            pub = keys.get(kid)
        if pub is None:
            raise InvalidAppleToken("the Apple sign-in token was signed by an unknown key")

        signing_input = f"{parts[0]}.{parts[1]}".encode("ascii")
        try:
            pub.verify(signature, signing_input, padding.PKCS1v15(), hashes.SHA256())
        except InvalidSignature as e:
            raise InvalidAppleToken("the Apple sign-in token signature is not valid") from e

        if claims.get("iss") != APPLE_ISSUER:
            raise InvalidAppleToken("the Apple sign-in token has the wrong issuer")
        aud = claims.get("aud")
        aud_list = aud if isinstance(aud, list) else ([aud] if isinstance(aud, str) else [])
        if not any(a in audiences for a in aud_list):
            raise InvalidAppleToken("the Apple sign-in token is for another app")
        exp = claims.get("exp")
        if not isinstance(exp, (int, float)) or time.time() > exp + CLOCK_SKEW_S:
            raise InvalidAppleToken("the Apple sign-in token has expired")
        if not claims.get("sub"):
            raise InvalidAppleToken("the Apple sign-in token has no subject")
        return claims
