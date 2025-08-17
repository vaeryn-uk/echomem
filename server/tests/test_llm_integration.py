import os
import pytest
import requests

from server.llm import ModelOptions, request, ToolSpec
from server.tests import utils


@utils.require_local_ollama
def test_basic_chat_with_ollama():
    out = request("Say 'hello world' in one short sentence.", utils.local_ollama_model_options())
    assert isinstance(out, str)
    assert "hello" in out.lower()


@utils.require_local_ollama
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

    out = request(
        "Use the 'add' function to add 2 and 3. Then tell me the result in words.",
        utils.local_ollama_model_options([tool]),
    )

    assert "5" in out or "five" in out.lower()
