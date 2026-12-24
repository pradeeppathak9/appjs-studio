"""job input position

job_inputs: position (the order the model gets a job's images in).

Revision ID: 0015
Revises: 0014
Create Date: 2026-12-24 18:40:00.000000
"""

import sqlalchemy as sa
from alembic import op

revision = "0015"
down_revision = "0014"
branch_labels = None
depends_on = None


def upgrade() -> None:
    op.add_column("job_inputs", sa.Column("position", sa.Integer(), server_default="0", nullable=False))


def downgrade() -> None:
    op.drop_column("job_inputs", "position")
