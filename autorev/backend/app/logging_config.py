"""Multiprocess-safe daily rotating file logging with automatic TTL pruning.

Writes to ``{log_dir}/{service}-YYYY-MM-DD.log`` in append mode (UTC date).
Date-stamped filenames avoid ``os.rename()`` races across Uvicorn's forked
workers and Celery's prefork worker pool; expired files older than
``retention_days`` are pruned lazily on open/rollover (ignoring concurrent
unlink races).
"""
from __future__ import annotations

import logging
import os
import re
from datetime import date, datetime, timedelta, timezone
from pathlib import Path
from typing import Callable, Optional

DEFAULT_FORMAT = "%(asctime)s %(levelname)s [%(process)d] %(name)s: %(message)s"


class DailyFileHandler(logging.Handler):
    """Append-mode daily log file handler with automatic retention pruning."""

    def __init__(
        self,
        log_dir: str | Path,
        service: str,
        retention_days: int = 7,
        *,
        today_fn: Optional[Callable[[], date]] = None,
    ) -> None:
        super().__init__()
        self.log_dir = Path(log_dir)
        self.service = service
        self.retention_days = max(1, int(retention_days))
        self._today_fn = today_fn or (lambda: datetime.now(timezone.utc).date())
        self._pattern = re.compile(rf"^{re.escape(service)}-(\d{{4}}-\d{{2}}-\d{{2}})\.log$")
        self._current_date: Optional[date] = None
        self._stream = None
        self.log_dir.mkdir(parents=True, exist_ok=True)

    def _ensure_stream(self) -> None:
        today = self._today_fn()
        if self._stream is not None and self._current_date == today:
            return
        if self._stream is not None:
            try:
                self._stream.close()
            except OSError:
                pass
            self._stream = None
        self.log_dir.mkdir(parents=True, exist_ok=True)
        path = self.log_dir / f"{self.service}-{today.isoformat()}.log"
        self._stream = open(path, "a", encoding="utf-8")
        self._current_date = today
        self._prune(today)

    def _prune(self, today: date) -> None:
        cutoff = today - timedelta(days=self.retention_days)
        try:
            entries = list(self.log_dir.iterdir())
        except OSError:
            return
        for entry in entries:
            m = self._pattern.match(entry.name)
            if not m:
                continue
            try:
                file_date = date.fromisoformat(m.group(1))
            except ValueError:
                continue
            if file_date < cutoff:
                try:
                    entry.unlink()
                except OSError:
                    pass

    def emit(self, record: logging.LogRecord) -> None:
        try:
            msg = self.format(record)
            self._ensure_stream()
            assert self._stream is not None
            self._stream.write(msg + "\n")
            self._stream.flush()
        except Exception:
            self.handleError(record)

    def close(self) -> None:
        self.acquire()
        try:
            if self._stream is not None:
                try:
                    self._stream.close()
                except OSError:
                    pass
                self._stream = None
            super().close()
        finally:
            self.release()


def _attach_daily_handler(target: logging.Logger, handler: DailyFileHandler) -> None:
    """Attach `handler` to `target`, replacing any prior DailyFileHandler."""
    target.handlers = [h for h in target.handlers if not isinstance(h, DailyFileHandler)]
    target.addHandler(handler)


def configure_logging(
    service: str,
    *,
    level: Optional[str] = None,
    log_dir: Optional[str | Path] = None,
    retention_days: Optional[int] = None,
) -> Optional[DailyFileHandler]:
    """Configure stdout and optional daily rotating file logging for an autorev process."""
    resolved_level = (level or os.environ.get("AUTOREV_LOG_LEVEL") or "INFO").upper()
    raw_dir = log_dir if log_dir is not None else os.environ.get("AUTOREV_LOG_DIR", "").strip()
    if retention_days is None:
        try:
            retention_days = int(os.environ.get("AUTOREV_LOG_RETENTION_DAYS", "7"))
        except ValueError:
            retention_days = 7

    formatter = logging.Formatter(DEFAULT_FORMAT)
    root = logging.getLogger()
    root.setLevel(resolved_level)

    if not any(isinstance(h, logging.StreamHandler) and not isinstance(h, DailyFileHandler) for h in root.handlers):
        stream_handler = logging.StreamHandler()
        stream_handler.setFormatter(formatter)
        root.addHandler(stream_handler)

    file_handler: Optional[DailyFileHandler] = None
    if raw_dir:
        file_handler = DailyFileHandler(raw_dir, service, retention_days=retention_days)
        file_handler.setFormatter(formatter)
        _attach_daily_handler(root, file_handler)
        # Uvicorn installs its own handlers and sets propagate=False on uvicorn.access,
        # so attach the daily handler explicitly on Uvicorn's loggers as well.
        for uv_name in ("uvicorn.error", "uvicorn.access"):
            uv_logger = logging.getLogger(uv_name)
            _attach_daily_handler(uv_logger, file_handler)

    for noisy in ("httpx", "httpcore"):
        logging.getLogger(noisy).setLevel(logging.WARNING)

    return file_handler
