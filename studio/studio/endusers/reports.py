"""End users' reports of images an app generated for them (Google Play's AI-Generated Content
policy asks AI apps to let users report generated content). One report per job; reporting again
updates the reason and note and reopens it. The app's admins review them in the console."""

import uuid
from datetime import datetime
from uuid import UUID

from sqlalchemy import func, select, update
from sqlalchemy.dialects.postgresql import insert
from sqlalchemy.ext.asyncio import AsyncSession, async_sessionmaker

from studio.db.tables import ContentReport, Job
from studio.errors import NotFoundError


class ContentReports:
    def __init__(self, db: async_sessionmaker[AsyncSession]):
        self.db = db

    async def report(
        self, job: Job, app_user_id: UUID | None, device_id: str | None, reason: str, note: str | None
    ) -> ContentReport:
        values = dict(reason=reason, note=note or None, status="open", resolved_at=None, resolved_by=None)
        async with self.db.begin() as s:
            stmt = (
                insert(ContentReport)
                .values(
                    id=uuid.uuid4(),
                    app_id=job.app_id,
                    job_id=job.id,
                    app_user_id=app_user_id,
                    device_id=device_id,
                    **values,
                )
                .on_conflict_do_update(
                    index_elements=[ContentReport.job_id], set_={**values, "created_at": func.now()}
                )
                .returning(ContentReport)
            )
            return (await s.execute(stmt)).scalar_one()

    async def list(
        self, app_id: UUID, status: str | None, limit: int, offset: int
    ) -> tuple[list[ContentReport], int]:
        q = select(ContentReport).where(ContentReport.app_id == app_id)
        if status:
            q = q.where(ContentReport.status == status)
        async with self.db() as s:
            total = await s.scalar(select(func.count()).select_from(q.subquery()))
            rows = await s.scalars(q.order_by(ContentReport.created_at.desc()).limit(limit).offset(offset))
            return list(rows), total or 0

    async def set_status(
        self, app_id: UUID, report_id: UUID, status: str, by: UUID, now: datetime
    ) -> ContentReport:
        resolved = status == "resolved"
        async with self.db.begin() as s:
            row = await s.scalar(
                update(ContentReport)
                .where(ContentReport.id == report_id, ContentReport.app_id == app_id)
                .values(
                    status=status, resolved_at=now if resolved else None, resolved_by=by if resolved else None
                )
                .returning(ContentReport)
            )
        if row is None:
            raise NotFoundError("report not found")
        return row
