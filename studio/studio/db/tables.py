"""SQLAlchemy table models. Alembic migrations in migrations/versions must match these
(tests/test_migrations.py runs `alembic check`)."""

from datetime import datetime
from uuid import UUID

from sqlalchemy import (
    ARRAY,
    BigInteger,
    Boolean,
    CheckConstraint,
    DateTime,
    Float,
    ForeignKey,
    Index,
    Integer,
    MetaData,
    PrimaryKeyConstraint,
    String,
    Text,
    UniqueConstraint,
    func,
    text,
)
from sqlalchemy.dialects.postgresql import JSONB
from sqlalchemy.dialects.postgresql import UUID as PgUUID
from sqlalchemy.orm import DeclarativeBase, Mapped, mapped_column

NAMING = {
    "ix": "ix_%(table_name)s_%(column_0_N_name)s",
    "uq": "uq_%(table_name)s_%(column_0_N_name)s",
    "ck": "ck_%(table_name)s_%(constraint_name)s",
    "fk": "fk_%(table_name)s_%(column_0_name)s_%(referred_table_name)s",
    "pk": "pk_%(table_name)s",
}


class Base(DeclarativeBase):
    metadata = MetaData(naming_convention=NAMING)


def _ts(nullable: bool = False, default_now: bool = False) -> Mapped:
    return mapped_column(
        DateTime(timezone=True), nullable=nullable, server_default=func.now() if default_now else None
    )


class Job(Base):
    __tablename__ = "jobs"
    __table_args__ = (
        CheckConstraint("status IN ('queued','running','succeeded','failed')", name="status"),
        Index("ix_jobs_queued", "created_at", postgresql_where=text("status = 'queued'")),
        Index("ix_jobs_running_heartbeat", "heartbeat_at", postgresql_where=text("status = 'running'")),
        Index("ix_jobs_created_at", text("created_at DESC")),
        Index("ix_jobs_created_by", "created_by", text("created_at DESC")),
        Index("ix_jobs_template", "template_id", text("created_at DESC")),
        Index("ix_jobs_app", "app_id", text("created_at DESC")),
        Index("ix_jobs_app_device", "app_id", "device_id", text("created_at DESC")),
        Index("ix_jobs_app_user", "app_user_id", text("created_at DESC")),
    )

    id: Mapped[UUID] = mapped_column(PgUUID(as_uuid=True), primary_key=True)
    status: Mapped[str] = mapped_column(String(16))
    media_type: Mapped[str] = mapped_column(String(16))
    provider: Mapped[str] = mapped_column(String(64))
    model: Mapped[str] = mapped_column(String(256))
    request: Mapped[dict] = mapped_column(JSONB)
    webhook_url: Mapped[str | None] = mapped_column(Text)
    webhook_status: Mapped[str | None] = mapped_column(String(16))
    webhook_attempts: Mapped[int] = mapped_column(Integer, server_default="0")
    error_code: Mapped[str | None] = mapped_column(String(64))
    error_message: Mapped[str | None] = mapped_column(Text)
    attempt: Mapped[int] = mapped_column(Integer, server_default="0")
    max_attempts: Mapped[int] = mapped_column(Integer)
    run_after: Mapped[datetime] = _ts(default_now=True)
    worker_id: Mapped[str | None] = mapped_column(String(128))
    heartbeat_at: Mapped[datetime | None] = _ts(nullable=True)
    created_by: Mapped[UUID | None] = mapped_column(PgUUID(as_uuid=True), ForeignKey("users.id"))
    template_id: Mapped[UUID | None] = mapped_column(PgUUID(as_uuid=True), ForeignKey("templates.id"))
    template_version: Mapped[int | None] = mapped_column(Integer)
    app_id: Mapped[UUID | None] = mapped_column(PgUUID(as_uuid=True), ForeignKey("apps.id"))
    device_id: Mapped[str | None] = mapped_column(String(128))
    # the signed-in end user of the app who ran it, and what it cost them (refunded if it fails)
    app_user_id: Mapped[UUID | None] = mapped_column(PgUUID(as_uuid=True), ForeignKey("app_users.id"))
    credits_charged: Mapped[int] = mapped_column(Integer, server_default="0")
    created_at: Mapped[datetime] = _ts(default_now=True)
    updated_at: Mapped[datetime] = _ts(default_now=True)
    started_at: Mapped[datetime | None] = _ts(nullable=True)
    finished_at: Mapped[datetime | None] = _ts(nullable=True)


class Asset(Base):
    __tablename__ = "assets"
    __table_args__ = (UniqueConstraint("job_id", "idx"),)

    id: Mapped[UUID] = mapped_column(PgUUID(as_uuid=True), primary_key=True)
    job_id: Mapped[UUID] = mapped_column(PgUUID(as_uuid=True), ForeignKey("jobs.id", ondelete="CASCADE"))
    idx: Mapped[int] = mapped_column(Integer)
    path: Mapped[str] = mapped_column(Text)
    mime_type: Mapped[str] = mapped_column(String(64))
    size_bytes: Mapped[int] = mapped_column(BigInteger)
    width: Mapped[int | None] = mapped_column(Integer)
    height: Mapped[int | None] = mapped_column(Integer)
    duration_seconds: Mapped[float | None] = mapped_column(Float)
    metadata_: Mapped[dict] = mapped_column("metadata", JSONB, server_default=text("'{}'::jsonb"))
    created_at: Mapped[datetime] = _ts(default_now=True)


class JobInput(Base):
    __tablename__ = "job_inputs"
    __table_args__ = (UniqueConstraint("job_id", "slot"),)

    id: Mapped[UUID] = mapped_column(PgUUID(as_uuid=True), primary_key=True)
    job_id: Mapped[UUID] = mapped_column(PgUUID(as_uuid=True), ForeignKey("jobs.id", ondelete="CASCADE"))
    slot: Mapped[str] = mapped_column(String(64))
    # the order the model gets the images in (created_at is the same for all images of a job)
    position: Mapped[int] = mapped_column(Integer, server_default="0")
    role: Mapped[str] = mapped_column(String(16))
    path: Mapped[str] = mapped_column(Text)
    mime_type: Mapped[str] = mapped_column(String(64))
    size_bytes: Mapped[int] = mapped_column(BigInteger)
    width: Mapped[int] = mapped_column(Integer)
    height: Mapped[int] = mapped_column(Integer)
    sha256: Mapped[str] = mapped_column(String(64))
    created_at: Mapped[datetime] = _ts(default_now=True)


class Worker(Base):
    __tablename__ = "workers"

    id: Mapped[str] = mapped_column(String(128), primary_key=True)
    hostname: Mapped[str] = mapped_column(String(256))
    started_at: Mapped[datetime] = _ts(default_now=True)
    heartbeat_at: Mapped[datetime] = _ts(default_now=True)
    inflight: Mapped[int] = mapped_column(Integer, server_default="0")


class User(Base):
    __tablename__ = "users"
    __table_args__ = (CheckConstraint("role IN ('admin','user')", name="role"),)

    id: Mapped[UUID] = mapped_column(PgUUID(as_uuid=True), primary_key=True)
    email: Mapped[str] = mapped_column(String(320), unique=True)
    name: Mapped[str] = mapped_column(String(200))
    role: Mapped[str] = mapped_column(String(16))
    password_hash: Mapped[str] = mapped_column(Text)
    must_change_password: Mapped[bool] = mapped_column(Boolean, server_default=text("false"))
    is_active: Mapped[bool] = mapped_column(Boolean, server_default=text("true"))
    created_by: Mapped[UUID | None] = mapped_column(PgUUID(as_uuid=True), ForeignKey("users.id"))
    created_at: Mapped[datetime] = _ts(default_now=True)
    updated_at: Mapped[datetime] = _ts(default_now=True)
    last_login_at: Mapped[datetime | None] = _ts(nullable=True)
    deleted_at: Mapped[datetime | None] = _ts(nullable=True)


class Session(Base):
    __tablename__ = "sessions"

    id: Mapped[str] = mapped_column(String(64), primary_key=True)  # sha256 of the cookie token
    user_id: Mapped[UUID] = mapped_column(
        PgUUID(as_uuid=True), ForeignKey("users.id", ondelete="CASCADE"), index=True
    )
    created_at: Mapped[datetime] = _ts(default_now=True)
    last_seen_at: Mapped[datetime] = _ts(default_now=True)
    expires_at: Mapped[datetime] = _ts()
    ip: Mapped[str | None] = mapped_column(String(64))
    user_agent: Mapped[str | None] = mapped_column(Text)


class ApiToken(Base):
    __tablename__ = "api_tokens"

    id: Mapped[UUID] = mapped_column(PgUUID(as_uuid=True), primary_key=True)
    user_id: Mapped[UUID] = mapped_column(PgUUID(as_uuid=True), ForeignKey("users.id"), index=True)
    name: Mapped[str] = mapped_column(String(200))
    token_hash: Mapped[str] = mapped_column(String(64), unique=True)
    prefix: Mapped[str] = mapped_column(String(16))
    created_at: Mapped[datetime] = _ts(default_now=True)
    last_used_at: Mapped[datetime | None] = _ts(nullable=True)
    revoked_at: Mapped[datetime | None] = _ts(nullable=True)


class LoginAttempt(Base):
    __tablename__ = "login_attempts"
    __table_args__ = (
        Index("ix_login_attempts_email_at", "email", "at"),
        Index("ix_login_attempts_ip_at", "ip", "at"),
    )

    id: Mapped[int] = mapped_column(BigInteger, primary_key=True, autoincrement=True)
    email: Mapped[str] = mapped_column(String(320))
    ip: Mapped[str | None] = mapped_column(String(64))
    at: Mapped[datetime] = _ts(default_now=True)
    ok: Mapped[bool] = mapped_column(Boolean)


class Template(Base):
    """A template belongs to one app; its slug is unique within that app."""

    __tablename__ = "templates"
    __table_args__ = (
        CheckConstraint("status IN ('draft','active')", name="status"),
        CheckConstraint("credit_cost >= 0", name="credit_cost"),
        UniqueConstraint("app_id", "slug"),
        Index("ix_templates_app_position", "app_id", "position"),
    )

    id: Mapped[UUID] = mapped_column(PgUUID(as_uuid=True), primary_key=True)
    app_id: Mapped[UUID] = mapped_column(PgUUID(as_uuid=True), ForeignKey("apps.id"))
    position: Mapped[int] = mapped_column(Integer, server_default="0")
    deleted_at: Mapped[datetime | None] = _ts(nullable=True)
    slug: Mapped[str] = mapped_column(String(64))
    title: Mapped[str] = mapped_column(String(200))
    description: Mapped[str] = mapped_column(Text, server_default="")
    status: Mapped[str] = mapped_column(String(16))
    current_version: Mapped[int] = mapped_column(Integer)
    # credits a signed-in app user pays per run; pricing, so not part of the versioned content
    credit_cost: Mapped[int] = mapped_column(Integer, server_default="1")
    created_by: Mapped[UUID] = mapped_column(PgUUID(as_uuid=True), ForeignKey("users.id"))
    created_at: Mapped[datetime] = _ts(default_now=True)
    updated_at: Mapped[datetime] = _ts(default_now=True)


class TemplateVersion(Base):
    __tablename__ = "template_versions"
    __table_args__ = (PrimaryKeyConstraint("template_id", "version"),)

    template_id: Mapped[UUID] = mapped_column(
        PgUUID(as_uuid=True), ForeignKey("templates.id", ondelete="CASCADE")
    )
    version: Mapped[int] = mapped_column(Integer)
    title: Mapped[str] = mapped_column(String(200))
    description: Mapped[str] = mapped_column(Text, server_default="")
    media_type: Mapped[str] = mapped_column(String(16))
    provider: Mapped[str] = mapped_column(String(64))
    model: Mapped[str] = mapped_column(String(256))
    allowed_models: Mapped[list[str]] = mapped_column(ARRAY(String(256)), server_default="{}")
    prompt: Mapped[str] = mapped_column(Text)
    negative_prompt: Mapped[str | None] = mapped_column(Text)
    params: Mapped[dict] = mapped_column(JSONB)
    inputs: Mapped[list] = mapped_column(JSONB)
    variables: Mapped[list] = mapped_column(JSONB)
    reference_uploads: Mapped[list[UUID]] = mapped_column(ARRAY(PgUUID(as_uuid=True)), server_default="{}")
    cover_upload: Mapped[UUID | None] = mapped_column(PgUUID(as_uuid=True), ForeignKey("uploads.id"))
    before_upload: Mapped[UUID | None] = mapped_column(PgUUID(as_uuid=True), ForeignKey("uploads.id"))
    category: Mapped[str] = mapped_column(String(40), server_default="")
    tags: Mapped[list[str]] = mapped_column(ARRAY(String(40)), server_default="{}")
    gif_effect: Mapped[str] = mapped_column(String(16), server_default="")  # "" = no GIF
    gif_cover: Mapped[bool] = mapped_column(Boolean, server_default="false")
    note: Mapped[str | None] = mapped_column(Text)
    created_by: Mapped[UUID] = mapped_column(PgUUID(as_uuid=True), ForeignKey("users.id"))
    created_at: Mapped[datetime] = _ts(default_now=True)


class TemplateEvent(Base):
    __tablename__ = "template_events"

    id: Mapped[int] = mapped_column(BigInteger, primary_key=True, autoincrement=True)
    template_id: Mapped[UUID] = mapped_column(
        PgUUID(as_uuid=True), ForeignKey("templates.id", ondelete="CASCADE"), index=True
    )
    user_id: Mapped[UUID] = mapped_column(PgUUID(as_uuid=True), ForeignKey("users.id"))
    action: Mapped[str] = mapped_column(String(32))
    from_status: Mapped[str | None] = mapped_column(String(16))
    to_status: Mapped[str | None] = mapped_column(String(16))
    at: Mapped[datetime] = _ts(default_now=True)


class Upload(Base):
    __tablename__ = "uploads"

    id: Mapped[UUID] = mapped_column(PgUUID(as_uuid=True), primary_key=True)
    path: Mapped[str] = mapped_column(Text)
    mime_type: Mapped[str] = mapped_column(String(64))
    size_bytes: Mapped[int] = mapped_column(BigInteger)
    width: Mapped[int] = mapped_column(Integer)
    height: Mapped[int] = mapped_column(Integer)
    sha256: Mapped[str] = mapped_column(String(64))
    app_id: Mapped[UUID | None] = mapped_column(PgUUID(as_uuid=True), ForeignKey("apps.id"))
    created_by: Mapped[UUID] = mapped_column(PgUUID(as_uuid=True), ForeignKey("users.id"))
    created_at: Mapped[datetime] = _ts(default_now=True)


class App(Base):
    """A client application (e.g. an Android app): the workspace that owns templates. Users reach it
    through `app_members` (editor or tester); admins reach every app."""

    __tablename__ = "apps"
    __table_args__ = (
        CheckConstraint("status IN ('active','disabled')", name="status"),
        CheckConstraint("payment_provider IN ('none','razorpay','phonepe')", name="payment_provider"),
        CheckConstraint("phone_provider IN ('msg91','firebase')", name="phone_provider"),
    )

    id: Mapped[UUID] = mapped_column(PgUUID(as_uuid=True), primary_key=True)
    slug: Mapped[str] = mapped_column(String(64), unique=True)
    name: Mapped[str] = mapped_column(String(200))
    description: Mapped[str] = mapped_column(Text, server_default="")
    platform: Mapped[str] = mapped_column(String(32), server_default="android")
    status: Mapped[str] = mapped_column(String(16), server_default="active")
    daily_job_limit: Mapped[int | None] = mapped_column(Integer)
    device_hourly_limit: Mapped[int | None] = mapped_column(Integer)
    # end-user sign-in (see studio/endusers)
    auth_google_enabled: Mapped[bool] = mapped_column(Boolean, server_default=text("false"))
    auth_apple_enabled: Mapped[bool] = mapped_column(Boolean, server_default=text("false"))
    auth_phone_enabled: Mapped[bool] = mapped_column(Boolean, server_default=text("false"))
    google_client_ids: Mapped[list[str]] = mapped_column(ARRAY(String(256)), server_default="{}")
    apple_bundle_id: Mapped[str | None] = mapped_column(String(150), index=True)
    # phone sign-in: msg91 = our server texts the code (the app's own MSG91 account when set, else the
    # server's); firebase = the app verifies the number with Firebase Auth and sends us its ID token
    phone_provider: Mapped[str] = mapped_column(String(16), server_default="msg91")
    msg91_template_id: Mapped[str | None] = mapped_column(String(64))
    msg91_otp_var: Mapped[str | None] = mapped_column(String(32))
    msg91_auth_key_enc: Mapped[str | None] = mapped_column(Text)  # Fernet, see studio/secrets.py
    firebase_project_id: Mapped[str | None] = mapped_column(String(64))
    # the app's own AI provider keys (Fernet, see studio/secrets.py): its jobs use these, and the
    # server's keys from .env only for providers it has none for
    gemini_api_key_enc: Mapped[str | None] = mapped_column(Text)
    openai_api_key_enc: Mapped[str | None] = mapped_column(Text)
    fal_api_key_enc: Mapped[str | None] = mapped_column(Text)
    openrouter_api_key_enc: Mapped[str | None] = mapped_column(Text)
    signup_credits: Mapped[int] = mapped_column(Integer, server_default="0")
    require_login: Mapped[bool] = mapped_column(Boolean, server_default=text("false"))
    # payments: which gateway the app's purchases go through. Gateway credentials and test/live mode
    # live in autorev (../autorev); Studio keeps the autorev app it bills through and that app's API
    # key and webhook signing secret (Fernet, see studio/secrets.py).
    payment_provider: Mapped[str] = mapped_column(String(16), server_default="none")
    autorev_app_id: Mapped[str | None] = mapped_column(String(64), index=True)
    autorev_api_key_enc: Mapped[str | None] = mapped_column(Text)
    autorev_webhook_secret_enc: Mapped[str | None] = mapped_column(Text)
    # Google Play Billing (studio/endusers/google_play.py): the Android app sells its plans as Play
    # subscriptions, with Razorpay (above) offered beside Play through user choice billing. Studio calls
    # the Play Developer API as a service account (its JSON key, Fernet) and receives Play's real-time
    # developer notifications at a URL carrying `google_play_rtdn_token` (Fernet).
    google_play_enabled: Mapped[bool] = mapped_column(Boolean, server_default=text("false"))
    google_play_package: Mapped[str | None] = mapped_column(String(150), index=True)
    google_play_service_account_enc: Mapped[str | None] = mapped_column(Text)
    google_play_service_account_email: Mapped[str | None] = mapped_column(String(320))  # shown in the console
    google_play_rtdn_token_enc: Mapped[str | None] = mapped_column(Text)
    # Apple In-App Purchase / StoreKit 2 (studio/endusers/apple_iap.py): iOS sells subscriptions and
    # fixed consumable coin packs (`apple_iap_topup_packs`) through Apple IAP.
    apple_iap_enabled: Mapped[bool] = mapped_column(Boolean, server_default=text("false"))
    apple_iap_topup_packs: Mapped[list[dict] | None] = mapped_column(JSONB, nullable=True)
    apple_iap_issuer_id: Mapped[str | None] = mapped_column(String(64))
    apple_iap_key_id: Mapped[str | None] = mapped_column(String(32))
    apple_iap_private_key_enc: Mapped[str | None] = mapped_column(Text)
    # credit top-ups (studio/endusers/topups.py): sold in steps of topup_step up to topup_max; 0 = not sold
    topup_step: Mapped[int] = mapped_column(Integer, server_default="0")
    topup_max: Mapped[int] = mapped_column(Integer, server_default="0")
    topup_credit_price_minor: Mapped[int] = mapped_column(Integer, server_default="100")
    created_by: Mapped[UUID] = mapped_column(PgUUID(as_uuid=True), ForeignKey("users.id"))
    created_at: Mapped[datetime] = _ts(default_now=True)
    updated_at: Mapped[datetime] = _ts(default_now=True)
    deleted_at: Mapped[datetime | None] = _ts(nullable=True)


class AppMember(Base):
    __tablename__ = "app_members"
    __table_args__ = (
        PrimaryKeyConstraint("app_id", "user_id"),
        CheckConstraint("role IN ('editor','tester')", name="role"),
    )

    app_id: Mapped[UUID] = mapped_column(PgUUID(as_uuid=True), ForeignKey("apps.id", ondelete="CASCADE"))
    user_id: Mapped[UUID] = mapped_column(
        PgUUID(as_uuid=True), ForeignKey("users.id", ondelete="CASCADE"), index=True
    )
    role: Mapped[str] = mapped_column(String(16))
    created_at: Mapped[datetime] = _ts(default_now=True)


class AppKey(Base):
    __tablename__ = "app_keys"

    id: Mapped[UUID] = mapped_column(PgUUID(as_uuid=True), primary_key=True)
    app_id: Mapped[UUID] = mapped_column(
        PgUUID(as_uuid=True), ForeignKey("apps.id", ondelete="CASCADE"), index=True
    )
    name: Mapped[str] = mapped_column(String(200))
    key_hash: Mapped[str] = mapped_column(String(64), unique=True)
    prefix: Mapped[str] = mapped_column(String(16))
    created_by: Mapped[UUID] = mapped_column(PgUUID(as_uuid=True), ForeignKey("users.id"))
    created_at: Mapped[datetime] = _ts(default_now=True)
    last_used_at: Mapped[datetime | None] = _ts(nullable=True)
    revoked_at: Mapped[datetime | None] = _ts(nullable=True)


# ---- end users of an app (e.g. Reelify's users), their credits and subscriptions ----------------------


class AppUser(Base):
    """Someone signed in to one app's client. Accounts are per app: the same Google account or phone
    number in two apps is two users."""

    __tablename__ = "app_users"
    __table_args__ = (
        CheckConstraint("status IN ('active','blocked')", name="status"),
        CheckConstraint("credits >= 0", name="credits"),
        Index(
            "uq_app_users_app_google",
            "app_id",
            "google_sub",
            unique=True,
            postgresql_where=text("google_sub IS NOT NULL"),
        ),
        Index(
            "ux_app_users_apple_sub",
            "app_id",
            "apple_sub",
            unique=True,
            postgresql_where=text("apple_sub IS NOT NULL AND deleted_at IS NULL"),
        ),
        Index(
            "uq_app_users_app_phone",
            "app_id",
            "phone",
            unique=True,
            postgresql_where=text("phone IS NOT NULL"),
        ),
        Index("ix_app_users_app_created", "app_id", text("created_at DESC")),
    )

    id: Mapped[UUID] = mapped_column(PgUUID(as_uuid=True), primary_key=True)
    app_id: Mapped[UUID] = mapped_column(PgUUID(as_uuid=True), ForeignKey("apps.id", ondelete="CASCADE"))
    google_sub: Mapped[str | None] = mapped_column(String(255))
    apple_sub: Mapped[str | None] = mapped_column(String(128))
    email: Mapped[str | None] = mapped_column(String(320))
    phone: Mapped[str | None] = mapped_column(String(20))  # E.164
    name: Mapped[str | None] = mapped_column(String(200))
    photo_url: Mapped[str | None] = mapped_column(Text)
    credits: Mapped[int] = mapped_column(Integer, server_default="0")  # cache of sum(credit_ledger.delta)
    status: Mapped[str] = mapped_column(String(16), server_default="active")
    created_at: Mapped[datetime] = _ts(default_now=True)
    last_seen_at: Mapped[datetime | None] = _ts(nullable=True)
    deleted_at: Mapped[datetime | None] = _ts(nullable=True)


class AppUserSession(Base):
    __tablename__ = "app_user_sessions"

    id: Mapped[str] = mapped_column(String(64), primary_key=True)  # sha256 of the bearer token
    app_user_id: Mapped[UUID] = mapped_column(
        PgUUID(as_uuid=True), ForeignKey("app_users.id", ondelete="CASCADE"), index=True
    )
    app_id: Mapped[UUID] = mapped_column(PgUUID(as_uuid=True), ForeignKey("apps.id", ondelete="CASCADE"))
    device_id: Mapped[str | None] = mapped_column(String(128))
    created_at: Mapped[datetime] = _ts(default_now=True)
    last_used_at: Mapped[datetime] = _ts(default_now=True)
    expires_at: Mapped[datetime] = _ts()
    revoked_at: Mapped[datetime | None] = _ts(nullable=True)


class OtpChallenge(Base):
    __tablename__ = "otp_challenges"
    __table_args__ = (
        Index("ix_otp_challenges_phone", "app_id", "phone", text("created_at DESC")),
        Index("ix_otp_challenges_device", "app_id", "device_id", text("created_at DESC")),
        Index("ix_otp_challenges_ip", "ip", text("created_at DESC")),
    )

    id: Mapped[UUID] = mapped_column(PgUUID(as_uuid=True), primary_key=True)
    app_id: Mapped[UUID] = mapped_column(PgUUID(as_uuid=True), ForeignKey("apps.id", ondelete="CASCADE"))
    phone: Mapped[str] = mapped_column(String(20))
    code_hash: Mapped[str] = mapped_column(String(64))
    attempts: Mapped[int] = mapped_column(Integer, server_default="0")
    device_id: Mapped[str | None] = mapped_column(String(128))
    ip: Mapped[str | None] = mapped_column(String(64))
    created_at: Mapped[datetime] = _ts(default_now=True)
    expires_at: Mapped[datetime] = _ts()
    consumed_at: Mapped[datetime | None] = _ts(nullable=True)


class Plan(Base):
    """A subscription plan of an app. Prices are informational until a payment provider is wired in."""

    __tablename__ = "plans"
    __table_args__ = (
        CheckConstraint("status IN ('active','archived')", name="status"),
        CheckConstraint("billing_period IN ('month','year')", name="billing_period"),
        CheckConstraint("credits_per_month >= 0 AND price_minor >= 0", name="amounts"),
        CheckConstraint("trial_days BETWEEN 1 AND 365 AND trial_credits >= 0", name="trial"),
        CheckConstraint(
            "trial_price_minor >= 0 AND (NOT trial_enabled OR trial_price_minor > 0)", name="trial_price"
        ),
        UniqueConstraint("app_id", "slug"),
        Index(
            "ux_plans_google_play",
            "app_id",
            "google_play_product_id",
            "google_play_base_plan_id",
            unique=True,
            postgresql_where=text("google_play_product_id IS NOT NULL"),
        ),
        Index(
            "ux_plans_apple",
            "app_id",
            "apple_product_id",
            unique=True,
            postgresql_where=text("apple_product_id IS NOT NULL"),
        ),
    )

    id: Mapped[UUID] = mapped_column(PgUUID(as_uuid=True), primary_key=True)
    app_id: Mapped[UUID] = mapped_column(PgUUID(as_uuid=True), ForeignKey("apps.id", ondelete="CASCADE"))
    slug: Mapped[str] = mapped_column(String(64))
    name: Mapped[str] = mapped_column(String(200))
    description: Mapped[str] = mapped_column(Text, server_default="")
    price_minor: Mapped[int] = mapped_column(Integer)  # e.g. paise
    currency: Mapped[str] = mapped_column(String(3), server_default="INR")
    billing_period: Mapped[str] = mapped_column(String(8))
    credits_per_month: Mapped[int] = mapped_column(Integer)
    badge: Mapped[str | None] = mapped_column(String(60))
    # paid trial: a user's first checkout (one trial of any plan per app) pays trial_price_minor and gets
    # trial_credits; the plan's price is charged after trial_days unless they cancel. No free trials.
    trial_enabled: Mapped[bool] = mapped_column(Boolean, server_default=text("false"))
    trial_days: Mapped[int] = mapped_column(Integer, server_default="7")
    trial_credits: Mapped[int] = mapped_column(Integer, server_default="10")
    trial_price_minor: Mapped[int] = mapped_column(Integer, server_default="0")
    position: Mapped[int] = mapped_column(Integer, server_default="0")
    status: Mapped[str] = mapped_column(String(16), server_default="active")
    # the Play subscription this plan is sold as on Android (Play Console → Monetise → Subscriptions):
    # its product id and base plan id. Unset: the plan isn't sold through Google Play.
    google_play_product_id: Mapped[str | None] = mapped_column(String(100))
    google_play_base_plan_id: Mapped[str | None] = mapped_column(String(63))
    apple_product_id: Mapped[str | None] = mapped_column(String(100))
    external_ids: Mapped[dict] = mapped_column(JSONB, server_default=text("'{}'::jsonb"))
    created_at: Mapped[datetime] = _ts(default_now=True)
    updated_at: Mapped[datetime] = _ts(default_now=True)


class Subscription(Base):
    __tablename__ = "subscriptions"
    __table_args__ = (
        CheckConstraint("status IN ('active','cancelled','expired')", name="status"),
        Index("ix_subscriptions_user", "app_user_id", text("created_at DESC")),
        Index("ix_subscriptions_due", "next_credit_grant_at", postgresql_where=text("status = 'active'")),
        Index("ux_subscriptions_one_trial", "app_user_id", unique=True, postgresql_where=text("is_trial")),
        Index("ix_subscriptions_provider_ref", "provider", "provider_ref"),
    )

    id: Mapped[UUID] = mapped_column(PgUUID(as_uuid=True), primary_key=True)
    app_user_id: Mapped[UUID] = mapped_column(
        PgUUID(as_uuid=True), ForeignKey("app_users.id", ondelete="CASCADE")
    )
    plan_id: Mapped[UUID] = mapped_column(PgUUID(as_uuid=True), ForeignKey("plans.id"))
    status: Mapped[str] = mapped_column(String(16))
    provider: Mapped[str] = mapped_column(String(32))  # manual | trial | razorpay | google_play
    # razorpay: autorev's subscription id; google_play: the purchase token
    provider_ref: Mapped[str | None] = mapped_column(Text)
    current_period_start: Mapped[datetime] = _ts()
    current_period_end: Mapped[datetime] = _ts()
    next_credit_grant_at: Mapped[datetime | None] = _ts(nullable=True)
    cancel_at_period_end: Mapped[bool] = mapped_column(Boolean, server_default=text("false"))
    is_trial: Mapped[bool] = mapped_column(Boolean, server_default=text("false"))
    # a paid trial (razorpay, google_play) still in its trial: when the trial ends and the first full
    # payment is due. Cleared when that payment lands (the subscription converts to the plan).
    trial_ends_at: Mapped[datetime | None] = _ts(nullable=True)
    created_by: Mapped[UUID | None] = mapped_column(PgUUID(as_uuid=True), ForeignKey("users.id"))
    created_at: Mapped[datetime] = _ts(default_now=True)
    updated_at: Mapped[datetime] = _ts(default_now=True)


class PaymentOrder(Base):
    """One checkout: an app user buying a plan through autorev (`gateway` razorpay) or Google Play
    (`google_play`). `pending` until the payment is confirmed (`active`, linked to the subscription it
    started) or it failed."""

    __tablename__ = "payment_orders"
    __table_args__ = (
        CheckConstraint("status IN ('pending','active','failed','cancelled')", name="status"),
        Index("ix_payment_orders_user", "app_user_id", text("created_at DESC")),
    )

    id: Mapped[UUID] = mapped_column(PgUUID(as_uuid=True), primary_key=True)
    app_id: Mapped[UUID] = mapped_column(PgUUID(as_uuid=True), ForeignKey("apps.id", ondelete="CASCADE"))
    app_user_id: Mapped[UUID] = mapped_column(
        PgUUID(as_uuid=True), ForeignKey("app_users.id", ondelete="CASCADE")
    )
    plan_id: Mapped[UUID] = mapped_column(PgUUID(as_uuid=True), ForeignKey("plans.id"))
    gateway: Mapped[str] = mapped_column(String(16))
    amount_minor: Mapped[int] = mapped_column(Integer)
    currency: Mapped[str] = mapped_column(String(3))
    autorev_subscription_id: Mapped[str | None] = mapped_column(String(64), unique=True)
    gateway_order_id: Mapped[str | None] = mapped_column(String(64))
    # google_play: the purchase token the app sent (one order per token)
    play_purchase_token: Mapped[str | None] = mapped_column(Text, unique=True)
    # razorpay bought inside the Play-installed app through user choice billing: the token Play gave
    # the app, which the first payment is reported to Google with (see PlayExternalTransaction)
    play_external_transaction_token: Mapped[str | None] = mapped_column(Text)
    # a paid-trial checkout: amount_minor is the trial price, and the plan's price is first charged
    # this many days after the mandate is set up
    trial_days: Mapped[int | None] = mapped_column(Integer)
    status: Mapped[str] = mapped_column(String(16), server_default="pending")
    subscription_id: Mapped[UUID | None] = mapped_column(
        PgUUID(as_uuid=True), ForeignKey("subscriptions.id", ondelete="SET NULL")
    )
    error: Mapped[str | None] = mapped_column(Text)
    created_at: Mapped[datetime] = _ts(default_now=True)
    updated_at: Mapped[datetime] = _ts(default_now=True)


class TrialClaim(Base):
    """One-way per-app hashes of identities (Google sub, email, phone) that have already used a trial.
    Retained after account deletion (no PII) so deleting and re-signing up can't claim another trial."""

    __tablename__ = "trial_claims"

    app_id: Mapped[UUID] = mapped_column(
        PgUUID(as_uuid=True), ForeignKey("apps.id", ondelete="CASCADE"), primary_key=True
    )
    identity_hash: Mapped[str] = mapped_column(String(64), primary_key=True)
    created_at: Mapped[datetime] = _ts(default_now=True)


class CreditTopUp(Base):
    """One one-time purchase of credits through autorev (studio/endusers/topups.py). `paid` once the
    payment is captured and the credits are on the ledger (key `topup:<id>`)."""

    __tablename__ = "credit_topups"
    __table_args__ = (
        CheckConstraint("status IN ('pending','paid','failed','cancelled')", name="status"),
        CheckConstraint("credits > 0 AND amount_minor > 0", name="positive"),
        Index("ix_credit_topups_user", "app_user_id", text("created_at DESC")),
        Index(
            "ux_credit_topups_provider_txn",
            "app_id",
            "gateway",
            "provider_transaction_id",
            unique=True,
            postgresql_where=text("provider_transaction_id IS NOT NULL"),
        ),
    )

    id: Mapped[UUID] = mapped_column(PgUUID(as_uuid=True), primary_key=True)
    app_id: Mapped[UUID] = mapped_column(PgUUID(as_uuid=True), ForeignKey("apps.id", ondelete="CASCADE"))
    app_user_id: Mapped[UUID] = mapped_column(
        PgUUID(as_uuid=True), ForeignKey("app_users.id", ondelete="CASCADE")
    )
    gateway: Mapped[str] = mapped_column(String(32), server_default="razorpay")
    credits: Mapped[int] = mapped_column(Integer)
    amount_minor: Mapped[int] = mapped_column(Integer)
    currency: Mapped[str] = mapped_column(String(3))
    autorev_payment_id: Mapped[str | None] = mapped_column(String(64), unique=True)
    gateway_order_id: Mapped[str | None] = mapped_column(String(64))
    provider_transaction_id: Mapped[str | None] = mapped_column(String(128))
    status: Mapped[str] = mapped_column(String(16), server_default="pending")
    error: Mapped[str | None] = mapped_column(Text)
    created_at: Mapped[datetime] = _ts(default_now=True)
    updated_at: Mapped[datetime] = _ts(default_now=True)


class PaymentEvent(Base):
    """Every webhook autorev delivered, applied at most once (unique delivery id)."""

    __tablename__ = "payment_events"

    id: Mapped[UUID] = mapped_column(PgUUID(as_uuid=True), primary_key=True)
    app_id: Mapped[UUID] = mapped_column(PgUUID(as_uuid=True), ForeignKey("apps.id", ondelete="CASCADE"))
    delivery_id: Mapped[str] = mapped_column(String(64), unique=True)
    event: Mapped[str] = mapped_column(String(64))
    payload: Mapped[dict] = mapped_column(JSONB)
    error: Mapped[str | None] = mapped_column(Text)
    received_at: Mapped[datetime] = _ts(default_now=True)


class PlayExternalTransaction(Base):
    """A Razorpay payment taken through Play's user choice billing, to report to Google Play within
    24 hours (Play Developer API `externalTransactions.create`). The first payment carries the token
    Play gave the app; each renewal references the first by `initial_id`. `id` is the
    externalTransactionId sent to Google, so a retried report is the same transaction."""

    __tablename__ = "play_external_transactions"
    __table_args__ = (
        CheckConstraint("kind IN ('initial','renewal')", name="kind"),
        CheckConstraint("status IN ('pending','reported','failed')", name="status"),
        Index(
            "ix_play_external_transactions_pending", "created_at", postgresql_where=text("status = 'pending'")
        ),
    )

    id: Mapped[str] = mapped_column(String(64), primary_key=True)
    app_id: Mapped[UUID] = mapped_column(PgUUID(as_uuid=True), ForeignKey("apps.id", ondelete="CASCADE"))
    subscription_id: Mapped[UUID | None] = mapped_column(
        PgUUID(as_uuid=True), ForeignKey("subscriptions.id", ondelete="SET NULL")
    )
    # what this payment paid up to: one report per payment, however often it is seen
    period_key: Mapped[str] = mapped_column(String(120), unique=True)
    kind: Mapped[str] = mapped_column(String(16))
    external_transaction_token: Mapped[str | None] = mapped_column(Text)
    initial_id: Mapped[str | None] = mapped_column(String(64))
    amount_minor: Mapped[int] = mapped_column(Integer)  # what the payer paid, tax included
    currency: Mapped[str] = mapped_column(String(3))
    transaction_time: Mapped[datetime] = _ts()
    status: Mapped[str] = mapped_column(String(16), server_default="pending")
    attempts: Mapped[int] = mapped_column(Integer, server_default="0")
    error: Mapped[str | None] = mapped_column(Text)
    created_at: Mapped[datetime] = _ts(default_now=True)
    reported_at: Mapped[datetime | None] = _ts(nullable=True)


REPORT_REASONS = ("sexual", "violent", "hateful", "illegal", "other")


class ContentReport(Base):
    """An end user's report of an image the app generated for them (Google Play's AI-Generated
    Content policy). One per job: reporting again updates it and reopens it."""

    __tablename__ = "content_reports"
    __table_args__ = (
        CheckConstraint("reason IN (" + ",".join(f"'{r}'" for r in REPORT_REASONS) + ")", name="reason"),
        CheckConstraint("status IN ('open','resolved')", name="status"),
        Index("ix_content_reports_app", "app_id", "status", text("created_at DESC")),
    )

    id: Mapped[UUID] = mapped_column(PgUUID(as_uuid=True), primary_key=True)
    app_id: Mapped[UUID] = mapped_column(PgUUID(as_uuid=True), ForeignKey("apps.id", ondelete="CASCADE"))
    job_id: Mapped[UUID] = mapped_column(
        PgUUID(as_uuid=True), ForeignKey("jobs.id", ondelete="CASCADE"), unique=True
    )
    app_user_id: Mapped[UUID | None] = mapped_column(
        PgUUID(as_uuid=True), ForeignKey("app_users.id", ondelete="SET NULL")
    )
    device_id: Mapped[str | None] = mapped_column(String(128))
    reason: Mapped[str] = mapped_column(String(16))
    note: Mapped[str | None] = mapped_column(Text)
    status: Mapped[str] = mapped_column(String(16), server_default="open")
    created_at: Mapped[datetime] = _ts(default_now=True)
    resolved_at: Mapped[datetime | None] = _ts(nullable=True)
    resolved_by: Mapped[UUID | None] = mapped_column(PgUUID(as_uuid=True), ForeignKey("users.id"))


class CreditEntry(Base):
    """Every change to an app user's credits. `app_users.credits` is kept equal to the sum, in the
    same transaction. `idempotency_key` makes grants, charges and refunds happen at most once."""

    __tablename__ = "credit_ledger"
    __table_args__ = (
        CheckConstraint(
            "reason IN ('signup','subscription_grant','generation','refund','admin_adjust','topup')",
            name="reason",
        ),
        Index("ix_credit_ledger_user", "app_user_id", text("created_at DESC")),
    )

    id: Mapped[UUID] = mapped_column(PgUUID(as_uuid=True), primary_key=True)
    app_id: Mapped[UUID] = mapped_column(PgUUID(as_uuid=True), ForeignKey("apps.id", ondelete="CASCADE"))
    app_user_id: Mapped[UUID] = mapped_column(
        PgUUID(as_uuid=True), ForeignKey("app_users.id", ondelete="CASCADE")
    )
    delta: Mapped[int] = mapped_column(Integer)
    reason: Mapped[str] = mapped_column(String(32))
    job_id: Mapped[UUID | None] = mapped_column(
        PgUUID(as_uuid=True), ForeignKey("jobs.id", ondelete="SET NULL")
    )
    subscription_id: Mapped[UUID | None] = mapped_column(
        PgUUID(as_uuid=True), ForeignKey("subscriptions.id", ondelete="SET NULL")
    )
    note: Mapped[str | None] = mapped_column(Text)
    created_by: Mapped[UUID | None] = mapped_column(PgUUID(as_uuid=True), ForeignKey("users.id"))
    idempotency_key: Mapped[str] = mapped_column(String(128), unique=True)
    created_at: Mapped[datetime] = _ts(default_now=True)
