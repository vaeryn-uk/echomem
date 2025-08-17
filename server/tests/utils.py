from collections.abc import Iterable
import os

import pytest
import requests

from server.llm import ModelOptions, ToolSpec

OLLAMA_URL = os.getenv("OLLAMA_BASE_URL", "http://localhost:11434/v1")
TEST_MODEL = "qwen3"


def _ollama_available() -> bool:
    try:
        base_url = OLLAMA_URL.replace("/v1", "")
        r = requests.get(f"{base_url}/api/tags", timeout=2)
        if r.status_code != 200:
            return False

        for model in r.json().get("models", []):
            if TEST_MODEL in model["name"]:
                return True
    except Exception:
        return False

    return False


def require_local_ollama(func):
    """Decorator to skip a test if Ollama is not available locally."""
    return pytest.mark.skipif(
        not _ollama_available(),
        reason=f"Ollama not available. Run `ollama pull {TEST_MODEL}` and `ollama serve`",
    )(func)


def local_ollama_model_options(tools: Iterable[ToolSpec] | None = None) -> ModelOptions:
    return ModelOptions(
        base_url=OLLAMA_URL, model=TEST_MODEL, tools=tools if tools else []
    )
