"""unlimited plans

plans: weekly billing, and unlimited plans with their limits. jobs.unlimited marks the runs an unlimited
plan covered. apps: when the app opens its Subscribe screen by itself (off until an admin turns it on).

Revision ID: 0021
Revises: 0020
Create Date: 2026-12-31 18:30:00.000000
"""

import sqlalchemy as sa
from alembic import op

revision = "0021"
down_revision = "0020"
branch_labels = None
depends_on = None


def _flag(name: str) -> sa.Column:
    return sa.Column(name, sa.Boolean(), server_default=sa.text("false"), nullable=False)


def upgrade() -> None:
    op.add_column("plans", _flag("unlimited"))
    op.add_column("plans", _flag("unlimited_videos"))
    for name in ("window_hours", "window_limit", "daily_limit"):
        op.add_column("plans", sa.Column(name, sa.Integer(), nullable=True))
    op.drop_constraint(op.f("ck_plans_billing_period"), "plans", type_="check")
    op.create_check_constraint(
        op.f("ck_plans_billing_period"), "plans", "billing_period IN ('week','month','year')"
    )
    op.create_check_constraint(
        op.f("ck_plans_unlimited_limits"),
        "plans",
        "window_hours BETWEEN 1 AND 168 AND window_limit >= 1 AND daily_limit >= 1",
    )
    op.create_check_constraint(
        op.f("ck_plans_unlimited_window"), "plans", "(window_hours IS NULL) = (window_limit IS NULL)"
    )
    op.add_column("jobs", _flag("unlimited"))
    op.create_index(
        "ix_jobs_unlimited",
        "jobs",
        ["app_user_id", sa.text("created_at DESC")],
        postgresql_where=sa.text("unlimited"),
    )
    op.add_column("apps", _flag("subscribe_after_login"))
    op.add_column("apps", _flag("subscribe_on_open"))
    op.add_column(
        "apps", sa.Column("subscribe_reopen_minutes", sa.Integer(), server_default="0", nullable=False)
    )


def downgrade() -> None:
    for name in ("subscribe_reopen_minutes", "subscribe_on_open", "subscribe_after_login"):
        op.drop_column("apps", name)
    op.drop_index("ix_jobs_unlimited", table_name="jobs")
    op.drop_column("jobs", "unlimited")
    op.drop_constraint(op.f("ck_plans_unlimited_window"), "plans", type_="check")
    op.drop_constraint(op.f("ck_plans_unlimited_limits"), "plans", type_="check")
    op.drop_constraint(op.f("ck_plans_billing_period"), "plans", type_="check")
    # older versions know no weekly plans: keep them, hidden, rather than lose their subscribers' history
    op.execute("UPDATE plans SET billing_period = 'month', status = 'archived' WHERE billing_period = 'week'")
    op.create_check_constraint(op.f("ck_plans_billing_period"), "plans", "billing_period IN ('month','year')")
    for name in ("daily_limit", "window_limit", "window_hours", "unlimited_videos", "unlimited"):
        op.drop_column("plans", name)
