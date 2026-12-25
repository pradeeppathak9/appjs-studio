-- What a Razorpay subscription's authorisation payment collected (e.g. a Rs 49 trial), so the
-- console can show it. Apply before starting a backend or worker that has these columns; the
-- hourly razorpay-reconcile task then fills in subscriptions from the last 90 days.
--
--   docker compose exec backend python migrations/apply.py migrations/011_razorpay_first_payment.sql

ALTER TABLE razorpay_subscriptions ADD COLUMN IF NOT EXISTS first_payment_amount INTEGER;
ALTER TABLE razorpay_subscriptions ADD COLUMN IF NOT EXISTS first_payment_id VARCHAR;
ALTER TABLE razorpay_subscriptions ADD COLUMN IF NOT EXISTS first_paid_at TIMESTAMPTZ;
