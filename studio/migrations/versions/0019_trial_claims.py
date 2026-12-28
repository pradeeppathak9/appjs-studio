"""trial claims

trial_claims: one-way per-app hashes of identities (Google sub, email, phone) that have already used
a trial, kept after account deletion (no PII) so deleting and re-signing up can't claim another trial.
payment_orders.payer_phone_hash: hash of the payer mobile entered at checkout, recorded on activation.

Revision ID: 0019
Revises: 0018
Create Date: 2026-12-28 20:05:00.000000
"""

import sqlalchemy as sa
from alembic import op
from sqlalchemy.dialects import postgresql

revision = "0019"
down_revision = "0018"
branch_labels = None
depends_on = None


def upgrade() -> None:
    op.create_table(
        "trial_claims",
        sa.Column("app_id", postgresql.UUID(as_uuid=True), nullable=False),
        sa.Column("identity_hash", sa.String(length=64), nullable=False),
        sa.Column("created_at", sa.DateTime(timezone=True), server_default=sa.text("now()"), nullable=False),
        sa.ForeignKeyConstraint(
            ["app_id"], ["apps.id"], name=op.f("fk_trial_claims_app_id_apps"), ondelete="CASCADE"
        ),
        sa.PrimaryKeyConstraint("app_id", "identity_hash", name=op.f("pk_trial_claims")),
    )
    op.add_column("payment_orders", sa.Column("payer_phone_hash", sa.String(length=64), nullable=True))


def downgrade() -> None:
    op.drop_column("payment_orders", "payer_phone_hash")
    op.drop_table("trial_claims")
