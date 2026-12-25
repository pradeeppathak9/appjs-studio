"""template category and tags

template_versions: category (the group apps list the template under) and tags (how apps should show it,
such as before-after-split).

Revision ID: 0016
Revises: 0015
Create Date: 2026-12-25 10:40:00.000000
"""

import sqlalchemy as sa
from alembic import op
from sqlalchemy.dialects import postgresql

revision = "0016"
down_revision = "0015"
branch_labels = None
depends_on = None


def upgrade() -> None:
    op.add_column(
        "template_versions",
        sa.Column("category", sa.String(length=40), server_default="", nullable=False),
    )
    op.add_column(
        "template_versions",
        sa.Column("tags", postgresql.ARRAY(sa.String(length=40)), server_default="{}", nullable=False),
    )


def downgrade() -> None:
    op.drop_column("template_versions", "tags")
    op.drop_column("template_versions", "category")
