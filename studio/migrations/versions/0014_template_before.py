"""template before photo

template_versions: before_upload (the photo the cover was made from, shown beside it as a before/after).

Revision ID: 0014
Revises: 0013
Create Date: 2026-12-24 18:20:00.000000
"""

import sqlalchemy as sa
from alembic import op

revision = "0014"
down_revision = "0013"
branch_labels = None
depends_on = None


def upgrade() -> None:
    op.add_column("template_versions", sa.Column("before_upload", sa.UUID(), nullable=True))
    op.create_foreign_key(
        op.f("fk_template_versions_before_upload_uploads"),
        "template_versions",
        "uploads",
        ["before_upload"],
        ["id"],
    )


def downgrade() -> None:
    op.drop_constraint(
        op.f("fk_template_versions_before_upload_uploads"), "template_versions", type_="foreignkey"
    )
    op.drop_column("template_versions", "before_upload")
