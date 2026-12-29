"""Allow Cashfree as a payment provider and store gateway per credit top-up.

Revision ID: 0020
Revises: 0019
Create Date: 2026-12-29
"""

import sqlalchemy as sa
from alembic import op

revision = "0020"
down_revision = "0019"
branch_labels = None
depends_on = None


def upgrade() -> None:
    op.drop_constraint("payment_provider", "apps", type_="check")
    op.create_check_constraint(
        "payment_provider",
        "apps",
        "payment_provider IN ('none','razorpay','phonepe','cashfree')",
    )
    op.add_column(
        "credit_topups",
        sa.Column("gateway", sa.String(32), nullable=False, server_default="razorpay"),
    )


def downgrade() -> None:
    op.drop_column("credit_topups", "gateway")
    op.drop_constraint("payment_provider", "apps", type_="check")
    op.create_check_constraint(
        "payment_provider",
        "apps",
        "payment_provider IN ('none','razorpay','phonepe')",
    )
