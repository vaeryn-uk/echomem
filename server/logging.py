import logging

from concurrent_log_handler import ConcurrentRotatingFileHandler

from server.config import LOG_FILE, LOG_LEVEL


def init_logging(component: str) -> None:
    log_path = LOG_FILE.get()

    # Make sure the directory exists
    log_path.parent.mkdir(parents=True, exist_ok=True)

    # Remove existing handlers to avoid duplicates
    root_logger = logging.getLogger()
    for handler in root_logger.handlers[:]:
        root_logger.removeHandler(handler)

    # Set up rotating file handler
    file_handler = ConcurrentRotatingFileHandler(
        log_path,
        maxBytes=10 * 1024 * 1024,  # 10 MB per file
        backupCount=5,  # keep 5 old log files
        encoding="utf-8",
    )

    console_handler = logging.StreamHandler()

    # Common format
    formatter = logging.Formatter(
        f"%(asctime)s [EchoMem.{component}] [%(levelname)s] %(name)s: %(message)s"
    )
    file_handler.setFormatter(formatter)
    console_handler.setFormatter(formatter)

    # Configure root logger
    root_logger.setLevel(LOG_LEVEL.get())
    root_logger.addHandler(file_handler)
    root_logger.addHandler(console_handler)

    root_logger.info(f"EchoMem logging initialized: {log_path}, level {LOG_LEVEL.get()}")
