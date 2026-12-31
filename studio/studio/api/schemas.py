from __future__ import annotations

import re
from datetime import datetime
from typing import Any, Literal
from uuid import UUID

from pydantic import BaseModel, EmailStr, Field, HttpUrl, model_validator

from studio.templates.models import InputSlot, TemplateParams, Variable

# ---- errors -------------------------------------------------------------------------------------


class ErrorBody(BaseModel):
    code: str
    message: str
    field: str | None = None
    details: list[dict[str, Any]] | None = None


class ErrorResponse(BaseModel):
    error: ErrorBody


# ---- generations --------------------------------------------------------------------------------


class GenerationCreate(BaseModel):
    prompt: str = Field(min_length=1, max_length=4000)
    media_type: Literal["image", "video"] = "image"
    provider: str | None = None
    model: str | None = None
    aspect_ratio: str = "1:1"
    n: int = Field(1, ge=1, le=8)
    duration_seconds: int | None = Field(None, ge=1, le=60)
    negative_prompt: str | None = Field(None, max_length=2000)
    seed: int | None = None
    webhook_url: HttpUrl | None = None


class AssetOut(BaseModel):
    id: UUID
    url: str
    mime_type: str
    size_bytes: int
    width: int | None
    height: int | None
    duration_seconds: float | None


class InputOut(BaseModel):
    id: UUID
    slot: str
    role: str
    url: str
    mime_type: str
    width: int
    height: int


class JobTemplateRef(BaseModel):
    id: UUID
    slug: str
    title: str
    version: int | None


class JobError(BaseModel):
    code: str
    message: str | None


class WebhookState(BaseModel):
    url: str
    status: str | None
    attempts: int


class UserRef(BaseModel):
    id: UUID
    name: str


class JobAppRef(BaseModel):
    id: UUID
    slug: str
    name: str
    device_id: str | None = None


class JobResponse(BaseModel):
    id: UUID
    status: Literal["queued", "running", "succeeded", "failed"]
    media_type: str
    provider: str
    model: str
    request: dict[str, Any]
    template: JobTemplateRef | None
    inputs: list[InputOut]
    assets: list[AssetOut]
    error: JobError | None
    attempt: int
    max_attempts: int
    created_at: datetime
    started_at: datetime | None
    finished_at: datetime | None
    webhook: WebhookState | None
    created_by: UserRef | None
    app: JobAppRef | None = None


class AppRunResponse(JobResponse):
    """POST /v1/app/templates/{slug}/generations: the queued job, plus the user's balance after the charge
    (null without a signed-in user) so the app can show it at once."""

    credits: int | None = None


class JobCounts(BaseModel):
    total: int
    queued: int
    running: int


class JobList(BaseModel):
    items: list[JobResponse]
    total: int = Field(description="jobs matching the filters, beyond `limit` too")
    counts: JobCounts = Field(description="every job the caller can see in the app, whatever the filters")


# ---- meta ---------------------------------------------------------------------------------------


class ProviderInfo(BaseModel):
    name: str
    image: bool
    video: bool
    default_image_model: str | None
    default_video_model: str | None
    known_image_models: list[str]
    known_video_models: list[str]
    max_images: int
    image_aspect_ratios: list[str]
    video_aspect_ratios: list[str]
    video_durations: list[int]
    supports_negative_prompt: bool
    supports_seed: bool
    image_input: bool
    image_input_models: list[str]
    max_input_images: int


class WorkerInfo(BaseModel):
    id: str
    hostname: str
    heartbeat_at: datetime
    inflight: int
    fresh: bool


class HealthResponse(BaseModel):
    status: Literal["ok", "degraded"]
    db: Literal["ok"]
    workers: list[WorkerInfo]
    jobs: dict[str, int]


# ---- auth ---------------------------------------------------------------------------------------

Role = Literal["admin", "user"]
AppRoleName = Literal["admin", "editor", "tester"]


class SetupState(BaseModel):
    needed: bool


class SetupIn(BaseModel):
    setup_token: str
    email: EmailStr
    name: str = Field(min_length=1, max_length=200)
    password: str


class LoginIn(BaseModel):
    email: str = Field(max_length=320)
    password: str = Field(max_length=256)


class MeResponse(BaseModel):
    id: UUID
    email: str
    name: str
    role: Role
    must_change_password: bool


class PasswordChange(BaseModel):
    current_password: str
    new_password: str


class NameChange(BaseModel):
    name: str = Field(min_length=1, max_length=200)


class TokenCreate(BaseModel):
    name: str = Field(min_length=1, max_length=200)


class TokenOut(BaseModel):
    id: UUID
    name: str
    prefix: str
    created_at: datetime
    last_used_at: datetime | None
    revoked_at: datetime | None


class TokenCreated(TokenOut):
    token: str


class UserOut(BaseModel):
    id: UUID
    email: str
    name: str
    role: Role
    is_active: bool
    must_change_password: bool
    created_at: datetime
    last_login_at: datetime | None
    active_tokens: int = 0


class UserCreate(BaseModel):
    email: EmailStr
    name: str = Field(min_length=1, max_length=200)
    role: Role = "user"


class UserCreated(BaseModel):
    user: UserOut
    temporary_password: str


class UserUpdate(BaseModel):
    name: str | None = Field(None, min_length=1, max_length=200)
    role: Role | None = None
    is_active: bool | None = None


class TemporaryPassword(BaseModel):
    temporary_password: str


# ---- templates ----------------------------------------------------------------------------------


class TemplatePublic(BaseModel):
    id: UUID
    slug: str
    title: str
    description: str
    media_type: str
    version: int
    inputs: list[InputSlot]
    variables: list[Variable]
    model: str
    allowed_models: list[str]
    has_reference_images: bool
    cover_url: str | None = None
    before_url: str | None = Field(
        None, description="the photo the cover was made from, for a before/after view"
    )
    cover_gif_url: str | None = Field(None, description="the cover as a moving GIF, to show in its place")
    category: str = Field(description="the group to list it under; empty when none is set")
    tags: list[str] = Field(description="how to show it, such as `before-after-split`; ignore unknown ones")
    gif: bool = Field(
        description="its finished pictures can be fetched as a GIF from `/generations/{id}/gif`"
    )
    credit_cost: int = Field(description="credits a signed-in user pays per run")
    requires: list[str] = Field(
        description="app features it needs beyond one photo in and an image out: `inputs`, `video_output`"
    )


class TemplateVersionOut(BaseModel):
    version: int
    title: str
    description: str
    media_type: str
    provider: str
    model: str
    allowed_models: list[str]
    prompt: str
    negative_prompt: str | None
    params: TemplateParams
    inputs: list[InputSlot]
    variables: list[Variable]
    reference_uploads: list[UUID]
    cover_upload: UUID | None = None
    before_upload: UUID | None = None
    category: str
    tags: list[str]
    gif_effect: str = Field(description="fireworks, confetti, snow or sparkle; empty = no GIF")
    gif_cover: bool = Field(description="apps show the cover as a GIF")
    note: str | None
    created_by: UserRef
    created_at: datetime


class TemplateFull(BaseModel):
    id: UUID
    app_id: UUID
    slug: str
    title: str
    description: str
    status: Literal["draft", "active"]
    position: int
    current_version: int
    credit_cost: int
    cover_url: str | None = None
    before_url: str | None = None
    requires: list[str] = Field(
        description="app features it needs beyond one photo in and an image out: `inputs`, `video_output`"
    )
    created_at: datetime
    updated_at: datetime
    current: TemplateVersionOut
    versions: list[TemplateVersionOut] | None = None


class TemplateSaved(BaseModel):
    template: TemplateFull
    warnings: list[str]


class TemplateStatusIn(BaseModel):
    status: Literal["draft", "active"]


class TemplateUsage(BaseModel):
    """How much the app's clients used one template (console tests don't count)."""

    template_id: UUID
    runs: int
    failed: int = Field(description="of `runs`, how many failed")
    people: int = Field(description="signed-in users, plus devices for runs without a sign-in")


class TemplateOrderIn(BaseModel):
    template_ids: list[UUID] = Field(max_length=500)


class TemplateCopyIn(BaseModel):
    target_app_id: UUID
    slug: str | None = None


class UploadOut(BaseModel):
    id: UUID
    url: str
    mime_type: str
    width: int
    height: int


# ---- apps -----------------------------------------------------------------------------------------


class AppOut(BaseModel):
    id: UUID
    slug: str
    name: str
    description: str
    platform: str
    status: Literal["active", "disabled"]
    daily_job_limit: int | None
    device_hourly_limit: int | None
    auth_google_enabled: bool
    auth_phone_enabled: bool
    google_client_ids: list[str]
    phone_provider: Literal["msg91", "firebase"]
    msg91_template_id: str | None
    msg91_otp_var: str | None
    msg91_auth_key_set: bool = Field(description="an MSG91 auth key is saved (the key itself is write-only)")
    provider_keys_set: dict[str, bool] = Field(
        default_factory=dict,
        description="per AI provider (gemini, openai, fal, openrouter): the app has its own key saved "
        "(write-only); without one its jobs use the server's key",
    )
    firebase_project_id: str | None
    secrets_key_set: bool = Field(
        False, description="app detail only: the server can store credentials (SECRETS_KEY is set)"
    )
    signup_credits: int
    require_login: bool
    subscribe_after_login: bool = Field(
        False, description="the app opens its Subscribe screen right after sign-in, to people without a plan"
    )
    subscribe_on_open: bool = Field(False, description="and each time the app is opened or returned to")
    subscribe_reopen_minutes: int = Field(
        0, description="with subscribe_on_open: only when the app was away at least this long"
    )
    payment_provider: Literal["none", "razorpay", "phonepe", "cashfree"]
    autorev_app_id: str | None = Field(None, description="the autorev app this app's payments go through")
    autorev_api_key_set: bool = Field(False, description="the autorev API key is saved (write-only)")
    autorev_webhook_secret_set: bool = Field(
        False, description="autorev's webhook signing secret is saved (write-only)"
    )
    topup_step: int = Field(0, description="users buy credits in multiples of this; 0 = not sold")
    topup_max: int = Field(0, description="the most credits one top-up can buy")
    topup_credit_price_minor: int = Field(100, description="price of one credit, in paise")
    google_play_enabled: bool = Field(
        False, description="the Android app sells plans through Google Play Billing (with Razorpay beside it)"
    )
    google_play_package: str | None = Field(None, description="the Android app's package name on Play")
    google_play_service_account_email: str | None = Field(
        None, description="the Play Developer API service account whose JSON key is saved (write-only)"
    )
    google_play_rtdn_token_set: bool = Field(
        False, description="the token Play's notification push URL carries is saved (write-only)"
    )
    created_at: datetime
    updated_at: datetime
    template_count: int = 0
    active_template_count: int = 0
    active_key_count: int = 0
    member_count: int = 0


class AppDetail(AppOut):
    usage: dict[str, int]


class MyApp(AppOut):
    """An app as its member sees it, with their role in it."""

    role: AppRoleName


class MemberOut(BaseModel):
    user_id: UUID
    name: str
    email: str
    role: Literal["editor", "tester"]
    is_active: bool


class MemberIn(BaseModel):
    role: Literal["editor", "tester"]


class Membership(BaseModel):
    app_id: UUID
    app_slug: str
    app_name: str
    role: Literal["editor", "tester"]


class AppKeyCreate(BaseModel):
    name: str = Field(min_length=1, max_length=200)


class AppKeyOut(BaseModel):
    id: UUID
    name: str
    prefix: str
    created_at: datetime
    last_used_at: datetime | None
    revoked_at: datetime | None


class AppKeyCreated(AppKeyOut):
    key: str


class AppInfo(BaseModel):
    """What an app learns about itself."""

    slug: str
    name: str
    description: str
    platform: str


class AppCatalog(BaseModel):
    app: AppInfo
    templates: list[TemplatePublic]


# ---- end users of an app: sign-in, profile, credits, plans ---------------------------------------


class SignInMethods(BaseModel):
    google: bool
    phone: bool
    google_client_id: str | None = Field(
        None, description="the OAuth Web client id to request Google ID tokens for (Credential Manager)"
    )
    phone_provider: Literal["msg91", "firebase"] | None = Field(
        None,
        description="with phone on: msg91 = /auth/otp/send + /auth/otp/verify (our server texts the code); "
        "firebase = verify the number with Firebase Auth on the device, then POST /auth/firebase",
    )
    firebase_project_id: str | None = Field(
        None,
        description="with phone_provider firebase: the Firebase project of the app's google-services.json",
    )


class TopUpOfferOut(BaseModel):
    """Credits (coins) a subscriber can buy at once: `step`, 2 x `step`, ... up to `max`."""

    step: int
    max: int
    credit_price_minor: int = Field(description="price of one credit, in paise: 100 = Rs 1")
    currency: str


class PaymentConfig(BaseModel):
    provider: Literal["none", "razorpay", "phonepe", "cashfree"] = Field(
        description="the gateway purchases go through (POST /v1/app/subscriptions); none = payments "
        "not available yet. Checkout details (e.g. the Razorpay key id) come with each checkout."
    )
    google_play: bool = Field(
        False,
        description="Android: sell plans through Google Play Billing "
        "(POST /v1/app/subscriptions/google-play), the plans that have a google_play_product_id; "
        "Razorpay only when the user picks it on Play's "
        "billing choice screen",
    )
    topup: TopUpOfferOut | None = Field(
        None, description="one-time credit top-ups on sale (POST /v1/app/topups); null = none"
    )


class SubscribePromptOut(BaseModel):
    """When the app opens its Subscribe screen by itself, to signed-in people without a plan."""

    after_login: bool = Field(description="right after sign-in")
    on_open: bool = Field(description="each time the app is opened, or returned to")
    reopen_minutes: int = Field(
        description="on_open: a return counts after this many minutes away; 0 = always"
    )


class AppClientConfig(BaseModel):
    """What the app needs before sign-in: which sign-in buttons to show, whether sign-in is
    required to list templates, and the payment gateway."""

    app: AppInfo
    sign_in: SignInMethods
    require_login: bool
    subscribe_prompt: SubscribePromptOut
    payments: PaymentConfig


class GoogleSignInIn(BaseModel):
    id_token: str = Field(min_length=20, max_length=8000)


class FirebaseSignInIn(BaseModel):
    id_token: str = Field(
        min_length=20, max_length=8000, description="FirebaseUser.getIdToken() after phone sign-in"
    )


class OtpSendIn(BaseModel):
    phone: str = Field(min_length=6, max_length=24, description="+<country><number>, or 10 digits")


class OtpSendOut(BaseModel):
    challenge_id: UUID
    phone: str = Field(description="the number the code was sent to, in E.164")
    expires_in_s: int
    resend_after_s: int


class OtpVerifyIn(BaseModel):
    challenge_id: UUID
    code: str = Field(min_length=1, max_length=12)


class PlanRef(BaseModel):
    id: UUID
    slug: str
    name: str


class SubscriptionOut(BaseModel):
    id: UUID
    plan: PlanRef
    status: Literal["active", "cancelled", "expired"]
    provider: str = Field(description="`manual`, `trial`, or a payment gateway")
    trial: bool = Field(
        False,
        description="in its trial: trial credits only, no monthly grants. A paid trial renews into the plan "
        "at trial_ends_at unless cancel_at_period_end",
    )
    trial_ends_at: datetime | None = Field(
        None, description="a paid trial: when it ends and the plan's price is charged; null once converted"
    )
    current_period_start: datetime
    current_period_end: datetime
    next_credit_grant_at: datetime | None
    cancel_at_period_end: bool = Field(
        False, description="it won't renew: it ends at current_period_end (cancelled, or payments stopped)"
    )
    created_at: datetime


class UnlimitedOut(BaseModel):
    """The user's unlimited plan, and what its limits still allow."""

    videos: bool = Field(description="videos are covered too; otherwise they cost credits")
    window_hours: int | None
    window_limit: int | None
    daily_limit: int | None
    left: int | None = Field(description="runs left right now; null = the plan has no limit")
    resets_at: datetime | None = Field(description="when `left` is 0: when the next run is possible")


class AppUserOut(BaseModel):
    id: UUID
    name: str | None
    email: str | None
    phone: str | None
    photo_url: str | None
    sign_in: Literal["google", "phone"]
    credits: int
    subscription: SubscriptionOut | None = None
    unlimited: UnlimitedOut | None = Field(
        None, description="set while the user's plan is unlimited (not in its trial); app calls only"
    )
    trial_used: bool = Field(
        False, description="the user has had their one trial in this app: a checkout is at the full price"
    )
    created_at: datetime


class SignInOut(BaseModel):
    token: str = Field(description="send as `Authorization: Bearer <token>`; keep it in secure storage")
    expires_at: datetime = Field(description="sliding: extended each day the token is used")
    is_new: bool
    user: AppUserOut


class MeUpdate(BaseModel):
    name: str | None = Field(None, max_length=200)


class CreditEntryOut(BaseModel):
    id: UUID
    delta: int
    reason: Literal["signup", "subscription_grant", "generation", "refund", "admin_adjust", "topup"]
    note: str | None
    job_id: UUID | None
    created_at: datetime


class PlanOut(BaseModel):
    id: UUID
    slug: str
    name: str
    description: str
    price_minor: int = Field(description="in the currency's minor unit, e.g. 19900 = Rs 199.00")
    currency: str
    billing_period: Literal["week", "month", "year"]
    credits_per_month: int = Field(description="granted each week on a weekly plan, else each month")
    unlimited: bool = Field(False, description="runs cost no credits, within the limits below")
    unlimited_videos: bool = Field(False, description="videos are covered too; otherwise they cost credits")
    window_hours: int | None = Field(None, description="with window_limit: the rolling limit's length")
    window_limit: int | None = Field(None, description="most runs in any window_hours hours; null = no limit")
    daily_limit: int | None = Field(None, description="most runs a day (India time); null = no limit")
    badge: str | None
    trial_enabled: bool = Field(
        description="the plan offers a paid trial: a user's first checkout pays trial_price_minor, then "
        "the plan's price after trial_days (unless they cancel during the trial)"
    )
    trial_days: int
    trial_credits: int = Field(description="granted once when the trial starts")
    trial_price_minor: int = Field(0, description="the trial's price, e.g. 4900 = Rs 49.00")
    google_play_product_id: str | None = Field(
        None, description="the Play subscription product the Android app buys this plan as"
    )
    google_play_base_plan_id: str | None = Field(None, description="its base plan (one billing period)")


class PlanAdminOut(PlanOut):
    status: Literal["active", "archived"]
    position: int
    created_at: datetime
    updated_at: datetime


class PlanOrderIn(BaseModel):
    plan_ids: list[UUID] = Field(max_length=100)


class AppUserAdminOut(AppUserOut):
    status: Literal["active", "blocked"]
    last_seen_at: datetime | None
    generations_count: int = 0


class SubscriptionAdminOut(SubscriptionOut):
    """A subscription as admins see it: also the payment-gateway subscription it is linked to."""

    provider_ref: str | None = Field(
        None,
        description="the gateway's subscription id (autorev's for Razorpay, PhonePe's id) or the "
        "Google Play purchase token",
    )


class AppUserDetail(AppUserAdminOut):
    subscriptions: list[SubscriptionAdminOut]
    ledger: list[CreditEntryOut]


class AppUserPage(BaseModel):
    items: list[AppUserAdminOut]
    total: int = Field(description="users matching the search, across all pages")
    limit: int
    offset: int


class AppSummaryOut(BaseModel):
    """Per-app end-user summary over an IST date window, plus live subscription totals."""

    currency: str
    # Users & signups
    users_all_time: int
    signups_total: int
    signups_by_method: dict[str, int]
    users_active_in_window: int
    users_deleted_in_window: int
    signups_converted_to_trial: int
    signups_converted_to_paid: int
    # Trials & subscriptions created in window
    trials_started: int
    trials_active: int
    trials_cancelling: int
    trials_cancelled: int
    trials_expired: int
    trials_converted: int
    subscriptions_total: int
    subscriptions_by_state: dict[str, int]
    # Current live snapshot across all time
    live_trials_active: int
    live_trials_cancelling: int
    live_paid_active: int
    live_cancelled_total: int
    # Checkouts (payment_orders) in window
    checkouts_total: int
    checkouts_by_status: dict[str, int]
    checkouts_value_by_status_minor: dict[str, int]
    checkout_revenue_minor: int
    # Coin top-ups (credit_topups) in window
    topups_total: int
    topups_paid_count: int
    topups_revenue_minor: int
    topups_credits_sold: int
    topups_by_status: dict[str, int]
    topups_value_by_status_minor: dict[str, int]
    # End-user app generations in window
    jobs_total: int
    jobs_by_status: dict[str, int]
    jobs_unique_users: int
    credits_spent: int


class CreditEntryPage(BaseModel):
    items: list[CreditEntryOut]
    total: int
    limit: int
    offset: int


# Razorpay subscription ids look like sub_00000000000001; PhonePe's are merchant-chosen ids.
PROVIDER_REF_PATTERNS = {
    "razorpay": r"^sub_[A-Za-z0-9]{6,40}$",
    "phonepe": r"^[A-Za-z0-9_.:-]{1,64}$",
    "cashfree": r"^[A-Za-z0-9_.:-]{1,64}$",
}


class SubscriptionLinkIn(BaseModel):
    provider: Literal["manual", "razorpay", "phonepe", "cashfree"]
    provider_ref: str | None = Field(None, max_length=255)

    @model_validator(mode="after")
    def _ref_fits_provider(self) -> SubscriptionLinkIn:
        ref = (self.provider_ref or "").strip() or None
        if self.provider == "manual":
            self.provider_ref = None
            return self
        if ref is None:
            raise ValueError(f"enter the {self.provider} subscription id")
        if not re.match(PROVIDER_REF_PATTERNS[self.provider], ref):
            example = "sub_Abc123XYZ" if self.provider == "razorpay" else "letters, digits, _ . : - (max 64)"
            raise ValueError(f"that doesn't look like a {self.provider} subscription id ({example})")
        self.provider_ref = ref
        return self


class AppUserStatusIn(BaseModel):
    status: Literal["active", "blocked"]


class CreditAdjustIn(BaseModel):
    delta: int = Field(ge=-1_000_000, le=1_000_000, description="credits to add (negative: remove)")
    note: str = Field(min_length=1, max_length=500)


class CreditBalance(BaseModel):
    credits: int


class SubscriptionGrantIn(BaseModel):
    plan_id: UUID


class TrialStartIn(BaseModel):
    plan_id: UUID = Field(description="a plan with `trial_enabled`, e.g. the monthly or yearly one")


# ---- payments (app clients) ------------------------------------------------------------------------


class CheckoutIn(BaseModel):
    plan_id: UUID
    method: Literal["upi", "card"] = Field(
        "upi", description="how the payer authorises recurring payments: UPI Autopay or a card mandate"
    )
    name: str | None = Field(None, max_length=200, description="defaults to the user's name")
    email: str | None = Field(
        None,
        max_length=320,
        description="defaults to the user's email, else to a stand-in made from the mobile number",
    )
    phone: str | None = Field(
        None, max_length=20, description="Razorpay needs one (Indian mobile); defaults to the user's phone"
    )
    play_external_transaction_token: str | None = Field(
        None,
        max_length=4096,
        description="Android, Play-installed: the user picked Razorpay on Play's billing choice screen; "
        "send the externalTransactionToken Play gave the app (Studio reports the payment to Google)",
    )
    skip_trial: bool = Field(
        False,
        description="start the full paid plan immediately instead of the paid trial (when eligible)",
    )
    replace_plan: bool = Field(
        False,
        description="the user is on a paid plan and moves up to this unlimited one: the old plan ends, and "
        "its autopay is revoked, once this is paid",
    )


class GooglePlayPurchaseIn(BaseModel):
    purchase_token: str = Field(
        min_length=1, max_length=4096, description="Purchase.purchaseToken from Play's purchase flow"
    )


class RazorpayCheckout(BaseModel):
    """Open Razorpay Checkout with these (`key`, `order_id`, `customer_id`, `recurring: "1"`)."""

    key_id: str
    order_id: str
    customer_id: str
    amount: int
    currency: str
    name: str
    email: str
    phone: str = Field(description="10 digits, as Razorpay Checkout's prefill.contact")
    method: Literal["upi", "card"]


class CashfreeCheckout(BaseModel):
    """Open Cashfree Subscription Checkout SDK with `environment`, `subscription_id`,
    and `subscription_session_id`."""

    environment: Literal["SANDBOX", "PRODUCTION"]
    subscription_id: str
    subscription_session_id: str
    amount: int
    currency: str
    name: str
    email: str
    phone: str = Field(description="10 digits")


class PaymentOrderOut(BaseModel):
    id: UUID
    status: Literal["pending", "active", "failed", "cancelled"] = Field(
        description="pending until the payer authorises the mandate; active = the subscription started"
    )
    gateway: str
    plan: PlanRef
    amount_minor: int = Field(description="what this checkout charges now: the trial price for a trial")
    currency: str
    trial_days: int | None = Field(
        None, description="a paid-trial checkout: the plan's price is first charged this many days later"
    )
    error: str | None = None
    razorpay: RazorpayCheckout | None = Field(None, description="with gateway razorpay, while pending")
    cashfree: CashfreeCheckout | None = Field(None, description="with gateway cashfree, while pending")
    created_at: datetime


class TopUpIn(BaseModel):
    credits: int = Field(ge=1, description="a multiple of the offer's `step`, up to its `max`")
    name: str | None = Field(None, max_length=200, description="defaults to the user's name")
    email: str | None = Field(
        None, max_length=320, description="a stand-in is made from the mobile when the account has none"
    )
    phone: str | None = Field(None, max_length=20, description="needed when the account has none")


class RazorpayPayment(BaseModel):
    """Open Razorpay Checkout with these (`key`, `order_id`): a one-time payment, so no `customer_id`
    and no `recurring`."""

    key_id: str
    order_id: str
    amount: int
    currency: str
    name: str
    email: str
    phone: str = Field(description="10 digits, as Razorpay Checkout's prefill.contact")


class CashfreePayment(BaseModel):
    """Open Cashfree Web/Drop Checkout SDK with these (`environment`, `order_id`, `payment_session_id`)."""

    environment: Literal["SANDBOX", "PRODUCTION"]
    order_id: str
    payment_session_id: str
    amount: int
    currency: str
    name: str
    email: str
    phone: str


class TopUpOut(BaseModel):
    id: UUID
    status: Literal["pending", "paid", "failed", "cancelled"] = Field(
        description="paid = the credits are in the user's balance"
    )
    credits: int
    amount_minor: int
    currency: str
    error: str | None = None
    razorpay: RazorpayPayment | None = Field(None, description="only in the answer that starts it")
    cashfree: CashfreePayment | None = Field(None, description="only in the answer that starts it")
    created_at: datetime


class PaymentTestOut(BaseModel):
    ok: bool
    detail: str
    gateways: dict[str, dict] = Field(default_factory=dict)


class GooglePlayTestOut(BaseModel):
    ok: bool
    detail: str


class ReconcileOut(BaseModel):
    """One reconciliation pass with autorev (it also runs on its own in the worker)."""

    orders_checked: int
    orders_activated: int
    orders_failed: int
    orders_abandoned: int = Field(description="pending past PAYMENT_ORDER_TTL_H, now `cancelled`")
    subscriptions_checked: int
    subscriptions_renewed: int
    subscriptions_stopped: int
    mandates_revoked: int = Field(description="autopays that should have ended, whose cancelling had failed")
    topups_checked: int
    topups_paid: int
    topups_abandoned: int = Field(description="pending past PAYMENT_ORDER_TTL_H, now `cancelled`")
    errors: int
    skipped: bool = Field(description="another worker was reconciling; nothing was done")


# ---- content reports (Google Play AI-Generated Content policy) -----------------------------------------

ReportReason = Literal["sexual", "violent", "hateful", "illegal", "other"]


class ContentReportIn(BaseModel):
    reason: ReportReason = Field(
        description="sexual, violent, hateful, illegal (e.g. someone's likeness misused) or other"
    )
    note: str | None = Field(default=None, max_length=1000, description="what's wrong, in the user's words")


class ContentReportOut(BaseModel):
    id: UUID
    job_id: UUID
    reason: ReportReason
    status: Literal["open", "resolved"]
    created_at: datetime


class ContentReportAdminOut(ContentReportOut):
    app_user_id: UUID | None
    device_id: str | None
    note: str | None
    resolved_at: datetime | None


class ContentReportPage(BaseModel):
    items: list[ContentReportAdminOut]
    total: int
    limit: int
    offset: int


class ContentReportStatusIn(BaseModel):
    status: Literal["open", "resolved"]
