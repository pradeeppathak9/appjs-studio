-- Cashfree ON_DEMAND Subscriptions & One-Time Orders support.
-- Safe to re-run (all statements use IF NOT EXISTS).

ALTER TABLE apps
    ADD COLUMN IF NOT EXISTS cashfree_enabled BOOLEAN NOT NULL DEFAULT FALSE;

CREATE TABLE IF NOT EXISTS cashfree_apps (
    app_id VARCHAR PRIMARY KEY REFERENCES apps(id) ON DELETE CASCADE,
    cashfree_client_id VARCHAR,
    cashfree_client_secret VARCHAR,
    cashfree_webhook_secret VARCHAR,
    cashfree_environment VARCHAR DEFAULT 'SANDBOX'
);

CREATE TABLE IF NOT EXISTS cashfree_subscriptions (
    id VARCHAR PRIMARY KEY,
    app_id VARCHAR NOT NULL REFERENCES apps(id),
    phone_number VARCHAR NOT NULL,
    name VARCHAR NOT NULL,
    email VARCHAR,
    external_ref VARCHAR(200),
    notes JSONB,

    amount INTEGER NOT NULL,
    max_amount INTEGER,
    amount_type VARCHAR DEFAULT 'FIXED',

    frequency VARCHAR NOT NULL,
    method VARCHAR DEFAULT 'upi',

    state VARCHAR DEFAULT 'INITIATED',

    cf_subscription_id VARCHAR,
    subscription_session_id VARCHAR,

    next_payment_date BIGINT,
    last_payment_status VARCHAR,
    total_payments INTEGER DEFAULT 0,

    first_payment_amount INTEGER,
    first_payment_id VARCHAR,
    first_paid_at TIMESTAMPTZ,

    trail_days INTEGER DEFAULT 0,
    expire_at BIGINT,

    created_at TIMESTAMPTZ DEFAULT now()
);

CREATE INDEX IF NOT EXISTS ix_cashfree_subs_state ON cashfree_subscriptions (state);
CREATE INDEX IF NOT EXISTS ix_cashfree_subs_app_created ON cashfree_subscriptions (app_id, created_at DESC);
CREATE INDEX IF NOT EXISTS ix_cashfree_subs_app_phone ON cashfree_subscriptions (app_id, phone_number);
CREATE INDEX IF NOT EXISTS ix_cashfree_subs_app_external_ref
    ON cashfree_subscriptions (app_id, external_ref)
    WHERE external_ref IS NOT NULL;
CREATE INDEX IF NOT EXISTS ix_cashfree_subs_app_cf_id
    ON cashfree_subscriptions (app_id, cf_subscription_id)
    WHERE cf_subscription_id IS NOT NULL;
CREATE INDEX IF NOT EXISTS ix_cashfree_subs_active_next_payment
    ON cashfree_subscriptions (app_id, next_payment_date)
    WHERE state = 'ACTIVE';

CREATE TABLE IF NOT EXISTS cashfree_payments (
    id VARCHAR PRIMARY KEY,
    app_id VARCHAR NOT NULL REFERENCES apps(id) ON DELETE CASCADE,
    phone_number VARCHAR NOT NULL,
    name VARCHAR NOT NULL,
    email VARCHAR,
    external_ref VARCHAR(200),
    notes JSONB,

    amount INTEGER NOT NULL,
    state VARCHAR NOT NULL DEFAULT 'PENDING',

    cf_order_id VARCHAR,
    payment_session_id VARCHAR,
    cf_payment_id VARCHAR,

    created_at TIMESTAMPTZ DEFAULT now(),
    paid_at TIMESTAMPTZ
);

CREATE INDEX IF NOT EXISTS ix_cashfree_payments_app_created ON cashfree_payments (app_id, created_at DESC);
CREATE UNIQUE INDEX IF NOT EXISTS ix_cashfree_payments_cf_order
    ON cashfree_payments (cf_order_id)
    WHERE cf_order_id IS NOT NULL;

CREATE TABLE IF NOT EXISTS cashfree_transactions (
    id VARCHAR PRIMARY KEY,
    subscription_id VARCHAR NOT NULL REFERENCES cashfree_subscriptions(id),

    amount INTEGER NOT NULL,
    state VARCHAR DEFAULT 'INITIATED',
    payment_due_date BIGINT,

    cf_payment_id VARCHAR,

    request_payload JSONB,
    response_payload JSONB,

    created_at TIMESTAMPTZ DEFAULT now()
);

CREATE INDEX IF NOT EXISTS ix_cashfree_txn_state ON cashfree_transactions (state);
CREATE INDEX IF NOT EXISTS ix_cashfree_txn_cf_payment ON cashfree_transactions (cf_payment_id);
CREATE INDEX IF NOT EXISTS ix_cashfree_txn_sub_created ON cashfree_transactions (subscription_id, created_at DESC);
CREATE INDEX IF NOT EXISTS ix_cashfree_txn_sub_due ON cashfree_transactions (subscription_id, payment_due_date);
CREATE INDEX IF NOT EXISTS ix_cashfree_txn_unsettled
    ON cashfree_transactions (created_at)
    WHERE state IN ('NOTIFIED', 'INITIATED');
