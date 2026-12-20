"""paid trials

plans: trial_price_minor (a trial bought at checkout, e.g. Rs 49 for 7 days, that renews into the plan).
Free trials are withdrawn (apps give signup credits instead): plans with one have their trial switched
off until an admin sets a price. Free trials already running keep going to their end.
subscriptions: trial_ends_at (a paid trial not yet converted to the plan).
payment_orders: trial_days (a paid-trial checkout).

Revision ID: 0013
Revises: 0012
Create Date: 2026-12-20 12:30:00.000000
"""

import sqlalchemy as sa
from alembic import op

revision = "0013"
down_revision = "0012"
branch_labels = None
depends_on = None


def upgrade() -> None:
    op.add_column("plans", sa.Column("trial_price_minor", sa.Integer(), server_default="0", nullable=False))
    op.execute("UPDATE plans SET trial_enabled = false WHERE trial_enabled")
    op.create_check_constraint(
        op.f("ck_plans_trial_price"),
        "plans",
        "trial_price_minor >= 0 AND (NOT trial_enabled OR trial_price_minor > 0)",
    )
    op.add_column("subscriptions", sa.Column("trial_ends_at", sa.DateTime(timezone=True), nullable=True))
    op.add_column("payment_orders", sa.Column("trial_days", sa.Integer(), nullable=True))


def downgrade() -> None:
    op.drop_column("payment_orders", "trial_days")
    op.drop_column("subscriptions", "trial_ends_at")
    op.drop_constraint(op.f("ck_plans_trial_price"), "plans", type_="check")
    op.drop_column("plans", "trial_price_minor")
