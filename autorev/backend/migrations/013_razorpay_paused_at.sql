-- When AutoRev first saw a Razorpay subscription's autopay paused, so the console can show it.
-- Null while the autopay isn't paused. Apply before starting a backend or worker that has this
-- column; the hourly razorpay-collect-due task then marks paused subscriptions that are due.
--
--   docker compose exec backend python migrations/apply.py migrations/013_razorpay_paused_at.sql

ALTER TABLE razorpay_subscriptions ADD COLUMN IF NOT EXISTS paused_at TIMESTAMPTZ;
