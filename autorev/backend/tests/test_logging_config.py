import logging
from datetime import date

from app.logging_config import DailyFileHandler, configure_logging


def test_daily_file_handler_writes_rolls_over_and_prunes_after_7_days(tmp_path):
    current = [date(2026, 12, 29)]
    # Pre-seed an 8-day-old file (should be pruned) and a 7-day-old file (kept)
    old_file = tmp_path / "backend-2026-12-21.log"
    kept_file = tmp_path / "backend-2026-12-22.log"
    other_service = tmp_path / "worker-2026-12-01.log"
    old_file.write_text("old\n", encoding="utf-8")
    kept_file.write_text("kept\n", encoding="utf-8")
    other_service.write_text("other\n", encoding="utf-8")

    handler = DailyFileHandler(tmp_path, "backend", retention_days=7, today_fn=lambda: current[0])
    handler.setFormatter(logging.Formatter("%(levelname)s %(message)s"))
    logger = logging.getLogger("test.autorev.daily")
    logger.handlers = [handler]
    logger.setLevel(logging.INFO)
    logger.propagate = False

    try:
        logger.info("hello day 1")
        day1 = tmp_path / "backend-2026-12-29.log"
        assert day1.exists()
        assert "INFO hello day 1" in day1.read_text(encoding="utf-8")
        assert not old_file.exists()
        assert kept_file.exists()
        assert other_service.exists()

        # Advance 1 day: rolls over to new file and prunes 2026-12-22
        current[0] = date(2026, 12, 30)
        logger.info("hello day 2")
        day2 = tmp_path / "backend-2026-12-30.log"
        assert day2.exists()
        assert "INFO hello day 2" in day2.read_text(encoding="utf-8")
        assert not kept_file.exists()
    finally:
        handler.close()
        logger.handlers.clear()


def test_configure_logging_attaches_idempotently_to_root_and_uvicorn(tmp_path):
    h1 = configure_logging("backend", log_dir=tmp_path, retention_days=7)
    h2 = configure_logging("backend", log_dir=tmp_path, retention_days=7)
    assert h1 is not None and h2 is not None
    try:
        for name in ("", "uvicorn.access", "uvicorn.error"):
            lg = logging.getLogger(name)
            daily = [h for h in lg.handlers if isinstance(h, DailyFileHandler)]
            assert len(daily) == 1
    finally:
        for name in ("", "uvicorn.access", "uvicorn.error"):
            lg = logging.getLogger(name)
            lg.handlers = [h for h in lg.handlers if not isinstance(h, DailyFileHandler)]
        h1.close()
        h2.close()
