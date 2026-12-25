"""credit top-ups

credit_topups: one-time purchases of credits (coins) through autorev, and the ledger reason `topup`.
apps: what it sells (topup_step 0 = none), in steps up to topup_max, at topup_credit_price_minor each.

Revision ID: 0017
Revises: 0016
Create Date: 2026-12-25 11:00:00.000000
"""

import sqlalchemy as sa
from alembic import op
from sqlalchemy.dialects import postgresql

revision = "0017"
down_revision = "0016"
branch_labels = None
depends_on = None

REASONS = "'signup','subscription_grant','generation','refund','admin_adjust'"


def upgrade() -> None:
    op.add_column("apps", sa.Column("topup_step", sa.Integer(), server_default="0", nullable=False))
    op.add_column("apps", sa.Column("topup_max", sa.Integer(), server_default="0", nullable=False))
    op.add_column(
        "apps", sa.Column("topup_credit_price_minor", sa.Integer(), server_default="100", nullable=False)
    )
    op.create_table(
        "credit_topups",
        sa.Column("id", postgresql.UUID(as_uuid=True), nullable=False),
        sa.Column("app_id", postgresql.UUID(as_uuid=True), nullable=False),
        sa.Column("app_user_id", postgresql.UUID(as_uuid=True), nullable=False),
        sa.Column("credits", sa.Integer(), nullable=False),
        sa.Column("amount_minor", sa.Integer(), nullable=False),
        sa.Column("currency", sa.String(length=3), nullable=False),
        sa.Column("autorev_payment_id", sa.String(length=64), nullable=True),
        sa.Column("gateway_order_id", sa.String(length=64), nullable=True),
        sa.Column("status", sa.String(length=16), server_default="pending", nullable=False),
        sa.Column("error", sa.Text(), nullable=True),
        sa.Column("created_at", sa.DateTime(timezone=True), server_default=sa.text("now()"), nullable=False),
        sa.Column("updated_at", sa.DateTime(timezone=True), server_default=sa.text("now()"), nullable=False),
        sa.CheckConstraint(
            "status IN ('pending','paid','failed','cancelled')", name=op.f("ck_credit_topups_status")
        ),
        sa.CheckConstraint("credits > 0 AND amount_minor > 0", name=op.f("ck_credit_topups_positive")),
        sa.ForeignKeyConstraint(
            ["app_id"], ["apps.id"], name=op.f("fk_credit_topups_app_id_apps"), ondelete="CASCADE"
        ),
        sa.ForeignKeyConstraint(
            ["app_user_id"],
            ["app_users.id"],
            name=op.f("fk_credit_topups_app_user_id_app_users"),
            ondelete="CASCADE",
        ),
        sa.PrimaryKeyConstraint("id", name=op.f("pk_credit_topups")),
        sa.UniqueConstraint("autorev_payment_id", name=op.f("uq_credit_topups_autorev_payment_id")),
    )
    op.create_index("ix_credit_topups_user", "credit_topups", ["app_user_id", sa.text("created_at DESC")])
    op.drop_constraint(op.f("ck_credit_ledger_reason"), "credit_ledger", type_="check")
    op.create_check_constraint(
        op.f("ck_credit_ledger_reason"), "credit_ledger", f"reason IN ({REASONS},'topup')"
    )


def downgrade() -> None:
    op.drop_constraint(op.f("ck_credit_ledger_reason"), "credit_ledger", type_="check")
    # the balance must stay the sum of the ledger, so bought credits are kept under another reason
    op.execute("UPDATE credit_ledger SET reason = 'admin_adjust' WHERE reason = 'topup'")
    op.create_check_constraint(op.f("ck_credit_ledger_reason"), "credit_ledger", f"reason IN ({REASONS})")
    op.drop_table("credit_topups")
    op.drop_column("apps", "topup_credit_price_minor")
    op.drop_column("apps", "topup_max")
    op.drop_column("apps", "topup_step")
