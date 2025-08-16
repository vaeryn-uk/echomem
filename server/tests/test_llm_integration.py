import os
import pytest
import requests

from server.llm import ModelOptions, request, ToolSpec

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


pytestmark = pytest.mark.skipif(
    not _ollama_available(),
    reason=f"Ollama not available on localhost. Run `ollama pull {TEST_MODEL}` and `ollama serve`",
)


def test_basic_chat_with_ollama():
    opts = ModelOptions(base_url=OLLAMA_URL, model=TEST_MODEL)
    out = request("Say 'hello world' in one short sentence.", opts)
    assert isinstance(out, str)
    assert "hello" in out.lower()


def test_tool_call_with_ollama():
    # Define a simple tool
    def add(x: int, y: int) -> int:
        return x + y

    tool = ToolSpec(
        name="add",
        input_schema={
            "type": "object",
            "properties": {
                "x": {"type": "integer"},
                "y": {"type": "integer"},
            },
            "required": ["x", "y"],
        },
        func=add,
    )

    opts = ModelOptions(base_url=OLLAMA_URL, model=TEST_MODEL, tools=[tool])

    out = request(
        "Use the 'add' function to add 2 and 3. Then tell me the result in words.",
        opts,
    )
    assert "5" in out or "five" in out.lower()
