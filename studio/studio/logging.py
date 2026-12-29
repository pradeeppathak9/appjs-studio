from __future__ import annotations

import logging
import re
from collections.abc import Callable
from datetime import UTC, date, datetime, timedelta
from pathlib import Path

_PROMPT = re.compile(r"(\"?(?:prompt|negative_prompt)\"?\s*[:=]\s*)(\"[^\"]*\"|'[^']*'|\S+)", re.I)


class PromptRedactingFilter(logging.Filter):
    """Blank out prompt values in log lines unless LOG_PROMPTS is on."""

    def filter(self, record: logging.LogRecord) -> bool:
        message = record.getMessage()
        if "prompt" in message.lower():
            record.msg = _PROMPT.sub(r"\1<redacted>", message)
            record.args = ()
        return True


class DailyFileHandler(logging.Handler):
    """Append-mode daily log file handler (`{service}-YYYY-MM-DD.log`) with TTL pruning."""

    def __init__(
        self,
        log_dir: str | Path,
        service: str,
        retention_days: int = 7,
        *,
        today_fn: Callable[[], date] | None = None,
    ) -> None:
        super().__init__()
        self.log_dir = Path(log_dir)
        self.service = service
        self.retention_days = max(1, int(retention_days))
        self._today_fn = today_fn or (lambda: datetime.now(UTC).date())
        self._pattern = re.compile(rf"^{re.escape(service)}-(\d{{4}}-\d{{2}}-\d{{2}})\.log$")
        self._current_date: date | None = None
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


def configure_logging(
    level: str = "INFO",
    log_prompts: bool = False,
    *,
    log_dir: str | Path | None = None,
    service: str = "studio",
    retention_days: int = 7,
) -> None:
    formatter = logging.Formatter("%(asctime)s %(levelname)s %(name)s: %(message)s")
    stream = logging.StreamHandler()
    stream.setFormatter(formatter)
    handlers: list[logging.Handler] = [stream]

    if log_dir:
        file_handler = DailyFileHandler(log_dir, service, retention_days=retention_days)
        file_handler.setFormatter(formatter)
        handlers.append(file_handler)

    if not log_prompts:
        redactor = PromptRedactingFilter()
        for h in handlers:
            h.addFilter(redactor)

    root = logging.getLogger()
    for existing in list(root.handlers):
        if isinstance(existing, DailyFileHandler):
            existing.close()
    root.handlers[:] = handlers
    root.setLevel(level.upper())
    for noisy in ("httpx", "httpcore", "sqlalchemy.engine"):
        logging.getLogger(noisy).setLevel(logging.WARNING)
