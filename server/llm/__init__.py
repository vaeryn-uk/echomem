"""LLM connectivity helpers for the server."""

from __future__ import annotations

import re
from collections.abc import Callable, Iterable
from dataclasses import dataclass, field
import json
import logging
import time
from typing import TypeVar

from openai import NOT_GIVEN, NotGiven, OpenAI
from openai.lib import ResponseFormatT
from pydantic.v1 import BaseModel


@dataclass
class ModelOptions:
    """Configuration for an LLM request."""

    base_url: str
    model: str
    api_key: str = "no-key-provided"
    tools: Iterable[ToolSpec] = field(default_factory=list)


def _create_client(opts: ModelOptions) -> OpenAI:
    return OpenAI(api_key=opts.api_key, base_url=opts.base_url)


class ToolSpec:
    def __init__(self, name: str, input_schema: dict, func: Callable) -> None:
        self.name = name
        self.input_schema = input_schema
        self.func = func


T = TypeVar("T", bound=BaseModel)


def request(
    content: str,
    options: ModelOptions,
    instruction: str | None = None,
    response_format: type[ResponseFormatT] | NotGiven = NOT_GIVEN,
) -> ResponseFormatT | str:
    start = time.time()

    client = _create_client(options)

    logging.info(f"llm request to {options.base_url} started")

    # Build tool specs for the API
    tool_decls = []
    registry: dict[str, Callable] = {}
    for t in options.tools or []:
        tool_decls.append(
            {
                "type": "function",
                "function": {
                    "name": t.name,
                    "description": getattr(t, "description", ""),
                    "parameters": t.input_schema,
                },
            },
        )
        registry[t.name] = t.func

    messages = []

    if instruction:
        messages.append({"role": "system", "content": instruction})

    messages.append({"role": "user", "content": content})

    while True:
        if response_format is NOT_GIVEN:
            resp = client.chat.completions.create(
                model=options.model,
                messages=messages,
                tools=tool_decls or [],
            )
        else:
            resp = client.chat.completions.parse(
                model=options.model,
                messages=messages,
                tools=tool_decls or [],
                response_format=response_format,
            )

        msg = resp.choices[0].message

        # If the model requested tools, run them
        if msg.tool_calls:
            for call in msg.tool_calls:
                name = call.function.name
                args = json.loads(call.function.arguments or "{}")
                func = registry.get(name)
                logging.info(f"llm calling tool {name} with args {args}")
                try:
                    output = func(**args) if func else {"error": f"Unknown tool {name}"}
                except Exception as e:
                    output = {"error": str(e)}

                messages.append(
                    {
                        "role": "tool",
                        "tool_call_id": call.id,
                        "content": json.dumps(output),
                    },
                )

            # also keep the assistant's tool_call message in history
            messages.append(msg)
            continue

        logging.info("llm request completed in %.2f seconds", time.time() - start)

        if not msg.content:
            msg = "no content in response from LLM"
            raise RuntimeError(msg)

        # Extract and log the reasoning trace
        thinks = re.findall(r"<think>(.*?)</think>", msg.content, re.DOTALL)
        for i, trace in enumerate(thinks, 1):
            logging.debug(f"[LLM {options.model} think]\n{trace.strip()}\n")

        # Strip all <think>...</think> before decoding
        clean = re.sub(r"<think>.*?</think>", "", msg.content, flags=re.DOTALL).strip()

        if response_format is not NOT_GIVEN:
            return response_format.model_validate(json.loads(clean))

        # No tool calls → final answer
        return str(msg.content)


__all__ = ["ModelOptions", "request"]
