"""Sign in with Apple and Apple StoreKit 2 IAP fields.

Revision ID: 0020
Revises: 0019
"""

import sqlalchemy as sa
from alembic import op
from sqlalchemy.dialects import postgresql

revision = "0020"
down_revision = "0019"
branch_labels = None
depends_on = None


def upgrade() -> None:
    op.add_column(
        "apps", sa.Column("auth_apple_enabled", sa.Boolean(), server_default=sa.text("false"), nullable=False)
    )
    op.add_column("apps", sa.Column("apple_bundle_id", sa.String(length=150), nullable=True))
    op.create_index("ix_apps_apple_bundle_id", "apps", ["apple_bundle_id"])
    op.add_column(
        "apps", sa.Column("apple_iap_enabled", sa.Boolean(), server_default=sa.text("false"), nullable=False)
    )
    op.add_column("apps", sa.Column("apple_iap_topup_packs", postgresql.JSONB(), nullable=True))
    op.add_column("apps", sa.Column("apple_iap_issuer_id", sa.String(length=64), nullable=True))
    op.add_column("apps", sa.Column("apple_iap_key_id", sa.String(length=32), nullable=True))
    op.add_column("apps", sa.Column("apple_iap_private_key_enc", sa.Text(), nullable=True))

    op.add_column("app_users", sa.Column("apple_sub", sa.String(length=128), nullable=True))
    op.create_index(
        "ux_app_users_apple_sub",
        "app_users",
        ["app_id", "apple_sub"],
        unique=True,
        postgresql_where=sa.text("apple_sub IS NOT NULL AND deleted_at IS NULL"),
    )

    op.add_column("plans", sa.Column("apple_product_id", sa.String(length=100), nullable=True))
    op.create_index(
        "ux_plans_apple",
        "plans",
        ["app_id", "apple_product_id"],
        unique=True,
        postgresql_where=sa.text("apple_product_id IS NOT NULL"),
    )

    op.add_column(
        "credit_topups", sa.Column("gateway", sa.String(length=32), server_default="razorpay", nullable=False)
    )
    op.add_column("credit_topups", sa.Column("provider_transaction_id", sa.String(length=128), nullable=True))
    op.create_index(
        "ux_credit_topups_provider_txn",
        "credit_topups",
        ["app_id", "gateway", "provider_transaction_id"],
        unique=True,
        postgresql_where=sa.text("provider_transaction_id IS NOT NULL"),
    )


def downgrade() -> None:
    op.drop_index("ux_credit_topups_provider_txn", table_name="credit_topups")
    op.drop_column("credit_topups", "provider_transaction_id")
    op.drop_column("credit_topups", "gateway")

    op.drop_index("ux_plans_apple", table_name="plans")
    op.drop_column("plans", "apple_product_id")

    op.drop_index("ux_app_users_apple_sub", table_name="app_users")
    op.drop_column("app_users", "apple_sub")

    op.drop_column("apps", "apple_iap_private_key_enc")
    op.drop_column("apps", "apple_iap_key_id")
    op.drop_column("apps", "apple_iap_issuer_id")
    op.drop_column("apps", "apple_iap_topup_packs")
    op.drop_column("apps", "apple_iap_enabled")
    op.drop_index("ix_apps_apple_bundle_id", table_name="apps")
    op.drop_column("apps", "apple_bundle_id")
    op.drop_column("apps", "auth_apple_enabled")
