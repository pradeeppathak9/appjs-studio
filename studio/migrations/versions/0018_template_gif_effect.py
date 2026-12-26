"""template GIF effect

template_versions: gif_effect, the effect apps can turn a finished picture into a GIF with (empty = no GIF),
and gif_cover, whether apps show the cover moving with it.

Revision ID: 0018
Revises: 0017
Create Date: 2026-12-26 18:40:00.000000
"""

import sqlalchemy as sa
from alembic import op

revision = "0018"
down_revision = "0017"
branch_labels = None
depends_on = None


def upgrade() -> None:
    op.add_column(
        "template_versions",
        sa.Column("gif_effect", sa.String(length=16), server_default="", nullable=False),
    )
    op.add_column(
        "template_versions",
        sa.Column("gif_cover", sa.Boolean(), server_default="false", nullable=False),
    )


def downgrade() -> None:
    op.drop_column("template_versions", "gif_cover")
    op.drop_column("template_versions", "gif_effect")
