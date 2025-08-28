import atexit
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


def _model_available() -> bool:
    try:
        r = requests.get(f"{_base_url()}/api/tags", timeout=2)
        if r.status_code != 200:
            return False
        model = THOUGHT_EXTRACTION_LLM_MODEL.get()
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
    if _model_available():
        return

    if not _ollama_running():
        exe = Path(os.path.expandvars(OLLAMA_EXECUTABLE.get()))
        if not exe.is_file():
            logging.error("Ollama executable not found: %s", exe)
            sys.exit(1)
        logging.info("Starting Ollama from %s", exe)
        _ollama_proc = subprocess.Popen([str(exe)])
        if not _exit_registered:
            atexit.register(_cleanup)
            _exit_registered = True
        start = time.time()
        while time.time() - start < timeout:
            if _ollama_running():
                break
            time.sleep(1)
        else:
            logging.error("Ollama did not start within timeout")
            sys.exit(1)

    if _model_available():
        return

    model = THOUGHT_EXTRACTION_LLM_MODEL.get()
    logging.info("Pulling Ollama model %s", model)
    try:
        requests.post(f"{_base_url()}/api/pull", json={"name": model}, timeout=timeout)
    except Exception:
        logging.exception("Failed to pull Ollama model %s", model)

    start = time.time()
    while time.time() - start < timeout:
        if _model_available():
            return
        time.sleep(1)

    logging.error("Ollama model %s not available", model)
    sys.exit(1)
