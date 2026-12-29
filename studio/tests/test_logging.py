import logging
from datetime import date

from studio.logging import DailyFileHandler, configure_logging


def test_studio_daily_file_handler_rolls_over_and_prunes_after_7_days(tmp_path):
    current = [date(2026, 12, 29)]
    expired = tmp_path / "api-2026-12-21.log"
    boundary = tmp_path / "api-2026-12-22.log"
    expired.write_text("expired\n", encoding="utf-8")
    boundary.write_text("boundary\n", encoding="utf-8")

    handler = DailyFileHandler(tmp_path, "api", retention_days=7, today_fn=lambda: current[0])
    handler.setFormatter(logging.Formatter("%(levelname)s %(message)s"))
    logger = logging.getLogger("test.studio.daily")
    logger.handlers = [handler]
    logger.setLevel(logging.INFO)
    logger.propagate = False

    try:
        logger.info("first")
        assert (tmp_path / "api-2026-12-29.log").read_text(encoding="utf-8").strip() == "INFO first"
        assert not expired.exists()
        assert boundary.exists()

        current[0] = date(2026, 12, 30)
        logger.info("second")
        assert (tmp_path / "api-2026-12-30.log").read_text(encoding="utf-8").strip() == "INFO second"
        assert not boundary.exists()
    finally:
        handler.close()
        logger.handlers.clear()


def test_studio_configure_logging_redacts_prompts_in_file_logs(tmp_path):
    configure_logging("INFO", log_prompts=False, log_dir=tmp_path, service="worker", retention_days=7)
    try:
        logging.getLogger("studio.test").info('prompt="secret prompt text"')
        files = list(tmp_path.glob("worker-*.log"))
        assert len(files) == 1
        content = files[0].read_text(encoding="utf-8")
        assert "secret prompt text" not in content
        assert "<redacted>" in content
    finally:
        configure_logging("INFO", log_prompts=False)
