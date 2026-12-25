-- One-time Razorpay payments (e.g. AppJs Studio's coin top-ups): one order each, no mandate.
-- A new table, so the backend's create_all() also makes it at startup; this file is for
-- databases migrated by hand.
--
--   docker compose exec backend python migrations/apply.py migrations/010_razorpay_payments.sql

CREATE TABLE IF NOT EXISTS razorpay_payments (
  id                  VARCHAR PRIMARY KEY,
  app_id              VARCHAR NOT NULL REFERENCES apps(id) ON DELETE CASCADE,
  phone_number        VARCHAR NOT NULL,
  name                VARCHAR NOT NULL,
  email               VARCHAR,
  external_ref        VARCHAR(200),
  notes               JSONB,
  amount              INTEGER NOT NULL,
  state               VARCHAR NOT NULL,
  razorpay_order_id   VARCHAR NOT NULL,
  razorpay_payment_id VARCHAR,
  created_at          TIMESTAMPTZ DEFAULT now(),
  paid_at             TIMESTAMPTZ
);

CREATE UNIQUE INDEX CONCURRENTLY IF NOT EXISTS ix_razorpay_payments_order
  ON razorpay_payments (razorpay_order_id);

CREATE INDEX CONCURRENTLY IF NOT EXISTS ix_razorpay_payments_app_created
  ON razorpay_payments (app_id, created_at DESC);
