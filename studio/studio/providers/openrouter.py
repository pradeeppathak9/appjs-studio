"""OpenRouter: image generation through its Images API (`POST /images`). Input images go in as data
URLs in `input_references`; generated images come back base64-encoded in `data[].b64_json`. Many
models return one image per call, so `n` > 1 makes parallel calls.

Which models may be used is set in a YAML file (`openrouter.yaml` next to this module, or
OPENROUTER_MODELS_FILE). Only models with `enabled: true` pass validation."""

from __future__ import annotations

import asyncio
import base64
import binascii
from pathlib import Path

import httpx
from pydantic import BaseModel, Field, model_validator

from studio.media.images import image_size
from studio.providers.base import (
    GeneratedAsset,
    GenerationRequest,
    Provider,
    ProviderCapabilities,
    ProviderError,
    ProviderInvalidRequestError,
    UnsupportedRequestError,
    nearest_aspect_ratio,
)
from studio.providers.errors import translate
from studio.providers.model_config import CONFIG_DIR, check_aspect_ratios, check_unique, load_yaml_config

DEFAULT_CONFIG_PATH = CONFIG_DIR / "openrouter.yaml"
DEFAULT_BASE_URL = "https://openrouter.ai/api/v1"


# ---- config ------------------------------------------------------------------------------------


class OpenRouterModel(BaseModel, extra="forbid"):
    id: str = Field(min_length=1)
    enabled: bool = True
    label: str | None = None
    image_input: bool = False
    max_input_images: int = Field(default=4, ge=0)
    aspect_ratio: bool = True
    aspect_ratios: list[str] | None = Field(default=None, min_length=1)
    resolution: str | None = None
    quality: str | None = None

    @model_validator(mode="after")
    def _check(self) -> OpenRouterModel:
        if self.aspect_ratios is not None:
            check_aspect_ratios(self.aspect_ratios)
        return self


class OpenRouterConfig(BaseModel, extra="forbid"):
    default_model: str | None = None
    max_images: int = Field(default=4, ge=1, le=10)
    aspect_ratios: list[str] = Field(default_factory=lambda: ["1:1"], min_length=1)
    models: list[OpenRouterModel] = Field(default_factory=list)

    @model_validator(mode="after")
    def _check(self) -> OpenRouterConfig:
        check_unique([m.id for m in self.models])
        check_aspect_ratios(self.aspect_ratios)
        enabled = self.enabled_ids
        if self.default_model is not None and self.default_model not in enabled:
            raise ValueError(f"default_model {self.default_model!r} is not an enabled model")
        if self.default_model is None and enabled:
            self.default_model = enabled[0]
        return self

    @property
    def enabled_models(self) -> list[OpenRouterModel]:
        return [m for m in self.models if m.enabled]

    @property
    def enabled_ids(self) -> list[str]:
        return [m.id for m in self.enabled_models]

    def model(self, model_id: str) -> OpenRouterModel | None:
        return next((m for m in self.enabled_models if m.id == model_id), None)


def load_config(path: Path | None = None) -> OpenRouterConfig:
    return load_yaml_config(OpenRouterConfig, path or DEFAULT_CONFIG_PATH)


# ---- provider ----------------------------------------------------------------------------------


class OpenRouterProvider(Provider):
    def __init__(
        self,
        api_key: str,
        http: httpx.AsyncClient,
        config: OpenRouterConfig | None = None,
        *,
        base_url: str = DEFAULT_BASE_URL,
        timeout_s: float = 170,
    ):
        config = config or load_config()
        if not config.enabled_models:
            raise ValueError("openrouter config has no enabled models")
        self.api_key = api_key
        self.http = http
        self.config = config
        self.base_url = base_url.rstrip("/")
        self.timeout_s = timeout_s
        enabled = config.enabled_models
        input_models = tuple(m.id for m in enabled if m.image_input)
        self.capabilities = ProviderCapabilities(
            name="openrouter",
            image=True,
            video=False,
            default_image_model=config.default_model,
            known_image_models=tuple(m.id for m in enabled),
            max_images=config.max_images,
            image_aspect_ratios=tuple(config.aspect_ratios),
            image_input=bool(input_models),
            image_input_models=input_models,
            max_input_images=max((m.max_input_images for m in enabled if m.image_input), default=0),
        )

    def validate(self, req: GenerationRequest) -> None:
        super().validate(req)
        model = self.config.model(req.model)
        if model is None:
            allowed = ", ".join(self.config.enabled_ids)
            raise UnsupportedRequestError(
                f"openrouter model {req.model!r} is not enabled (enabled: {allowed})", "model"
            )
        if req.input_images:
            if not model.image_input:
                raise UnsupportedRequestError(f"{req.model} does not take input images", "model")
            if len(req.input_images) > model.max_input_images:
                raise UnsupportedRequestError(
                    f"{req.model} takes at most {model.max_input_images} input images", "inputs"
                )

    def build_payload(self, req: GenerationRequest) -> dict:
        model = self.config.model(req.model)
        if model is None:
            raise ProviderInvalidRequestError(f"openrouter model {req.model!r} is not enabled")
        payload: dict = {
            "model": req.model,
            "prompt": self.fold_negative(req.prompt, req.negative_prompt),
        }
        if req.input_images:
            payload["input_references"] = [
                {
                    "type": "image_url",
                    "image_url": {
                        "url": f"data:{img.mime_type};base64,"
                        + base64.b64encode(img.path.read_bytes()).decode()
                    },
                }
                for img in req.input_images
            ]
        if model.aspect_ratio:
            ratio = self.resolved_aspect_ratio(req)
            if model.aspect_ratios and ratio not in model.aspect_ratios:
                w, h = map(int, ratio.split(":"))
                ratio = nearest_aspect_ratio(w, h, tuple(model.aspect_ratios))
            payload["aspect_ratio"] = ratio
        if model.resolution:
            payload["resolution"] = model.resolution
        if model.quality:
            payload["quality"] = model.quality
        if req.seed is not None:
            payload["seed"] = req.seed
        return payload

    async def _post(self, payload: dict) -> dict:
        try:
            resp = await self.http.post(
                f"{self.base_url}/images",
                json=payload,
                headers={
                    "Authorization": f"Bearer {self.api_key}",
                    "X-Title": "AppJs Studio",
                },
                timeout=self.timeout_s,
            )
        except Exception as e:
            raise translate(e, "openrouter") from e
        try:
            body = resp.json()
        except ValueError:
            body = None
        # The reason (an unknown model, a content policy, no balance) is in the body's `error`, which
        # upstream failures can also carry in an HTTP 200.
        err = body.get("error") if isinstance(body, dict) else None
        if err or resp.is_error:
            code = err.get("code") if isinstance(err, dict) else None
            message = err.get("message") if isinstance(err, dict) else err
            status = resp.status_code if resp.is_error else code if isinstance(code, int) else None
            text = f"HTTP {status}: {message or resp.reason_phrase}" if status else str(message)
            raise translate(_StatusError(text, status), "openrouter")
        if not isinstance(body, dict):
            raise ProviderInvalidRequestError("openrouter: response was not a JSON object")
        return body

    async def _one(self, payload: dict) -> GeneratedAsset:
        body = await self._post(payload)
        image = (body.get("data") or [{}])[0]
        if not image.get("b64_json"):
            raise ProviderInvalidRequestError("openrouter: response had no image")
        try:
            data = base64.b64decode(image["b64_json"])
        except (binascii.Error, ValueError) as e:
            raise ProviderInvalidRequestError("openrouter: image was not valid base64") from e
        w, h = image_size(data) or (None, None)
        # what OpenRouter charged for this image, in US dollars
        cost = (body.get("usage") or {}).get("cost")
        metadata = {} if cost is None else {"cost_usd": cost}
        return GeneratedAsset(data, image.get("media_type") or "image/png", w, h, metadata=metadata)

    async def generate_image(self, req: GenerationRequest) -> list[GeneratedAsset]:
        payload = self.build_payload(req)
        results = await asyncio.gather(*(self._one(payload) for _ in range(req.n)), return_exceptions=True)
        assets = [r for r in results if isinstance(r, GeneratedAsset)]
        if not assets:
            first = next(r for r in results if isinstance(r, BaseException))
            raise first if isinstance(first, ProviderError) else translate(first, "openrouter")
        return assets


class _StatusError(Exception):
    """Carries an error status to `translate`, which reads `status_code`."""

    def __init__(self, message: str, status_code: int | None):
        super().__init__(message)
        self.status_code = status_code
