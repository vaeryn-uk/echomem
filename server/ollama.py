import atexit
import json
import logging
import os
from pathlib import Path
import subprocess
import sys
import time

import requests

from .config import (
    OLLAMA_EXECUTABLE,
    THOUGHT_EXTRACTION_LLM_MODEL,
    THOUGHT_EXTRACTION_LLM_URL,
)

_ollama_proc: subprocess.Popen | None = None
_exit_registered = False


def _base_url() -> str:
    url = THOUGHT_EXTRACTION_LLM_URL.get()
    return url.replace("/v1", "")


def _ollama_running() -> bool:
    try:
        requests.get(f"{_base_url()}/api/tags", timeout=2)
        return True
    except Exception:
        return False


def _model_available(model : str) -> bool:
    try:
        r = requests.get(f"{_base_url()}/api/tags", timeout=2)

        if r.status_code != 200:
            return False

        for m in r.json().get("models", []):
            if model in m.get("name", ""):
                return True
    except Exception:
        return False
    return False


def _cleanup() -> None:
    global _ollama_proc
    if _ollama_proc and _ollama_proc.poll() is None:
        _ollama_proc.terminate()
        try:
            _ollama_proc.wait(timeout=5)
        except Exception:
            _ollama_proc.kill()


def ensure_ollama(timeout: float = 30) -> None:
    global _ollama_proc, _exit_registered
    model = THOUGHT_EXTRACTION_LLM_MODEL.get()

    if _model_available(model):
        return

    if not _ollama_running():
        exe = Path(os.path.expandvars(OLLAMA_EXECUTABLE.get()))

        if not exe.is_file():
            logging.error("Ollama executable not found: %s", exe)
            logging.error("Please ensure that Ollama is installed and the `server.ollama_executable` configuration value is set correctly.\nSee https://ollama.com/docs/installation for more information.")
            sys.exit(1)

        logging.info("Starting Ollama from %s", exe)

        try:
            _ollama_proc = subprocess.Popen([str(exe)])
        except Exception:
            logging.exception("Failed to start Ollama")
            sys.exit(1)

        if not _exit_registered:
            atexit.register(_cleanup)
            _exit_registered = True

        start = time.time()

        while time.time() - start < timeout:
            if _ollama_running():
                break
            time.sleep(1)
        else:
            logging.error(f"Ollama did not start within timeout {timeout}")
            sys.exit(1)
    else:
        logging.info("Ollama is already running")

    if _model_available(model):
        logging.info(f"Required Ollama model {model} is available")
        return

    model = THOUGHT_EXTRACTION_LLM_MODEL.get()
    logging.info(f"Ollama reports {model} is not available. Pulling...")

    _pull_model(model)

    start = time.time()
    while time.time() - start < timeout:
        if _model_available(model):
            return
        time.sleep(1)

    logging.error("Ollama model %s not available", model)
    sys.exit(1)

def _pull_model(model: str) -> None:
    url = f"{_base_url()}/api/pull"

    log_frequency = 3.0

    try:
        with requests.post(url, json={"name": model}, stream=True, timeout=None) as resp:
            resp.raise_for_status()
            last_log = time.time()

            logged_statuses = []
            start = time.time()

            for line in resp.iter_lines():
                if not line:
                    continue
                try:
                    msg = json.loads(line.decode("utf-8"))
                except Exception:
                    logging.warning("Received non-JSON line while pulling %s: %r", model, line)
                    continue

                status = msg.get("status", "unknown")

                if "error" in msg:
                    logging.error(f"Failed to pull Ollama model {model}: {msg['error']}")
                    sys.exit(1)

                if status not in logged_statuses or time.time() - last_log > log_frequency:
                    pct = ""

                    if "completed" in msg and "total" in msg:
                        pct = f" {(msg['completed'] / msg['total']) * 100:.2f}%"

                    logging.info(f"pulling {model} @{time.time() - start:.2f}s, {status}{pct}")
                    last_log = time.time()
                    logged_statuses.append(status)

    except Exception:
        logging.exception("Failed to pull required Ollama model %s", model)
        sys.exit(1)