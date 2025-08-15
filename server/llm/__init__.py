"""LLM connectivity helpers for the server."""

from __future__ import annotations

from collections.abc import Iterable, Iterator
from dataclasses import dataclass
import os
from typing import Any

from openai import OpenAI


@dataclass
class ModelOptions:
    """Configuration for an LLM request."""

    provider: str
    model: str
    tools: Iterable[dict[str, Any]] | None = None


def _create_client(provider: str) -> OpenAI:
    """Create an OpenAI client for the given provider.

    Looks for ``{PROVIDER}_API_KEY`` and ``{PROVIDER}_BASE_URL`` environment
    variables to configure the client.
    """

    api_key = os.getenv(f"{provider.upper()}_API_KEY")
    base_url = os.getenv(f"{provider.upper()}_BASE_URL")

    kwargs: dict[str, Any] = {}
    if api_key:
        kwargs["api_key"] = api_key
    if base_url:
        kwargs["base_url"] = base_url

    return OpenAI(**kwargs)


def request(instruction: str, options: ModelOptions) -> Iterator[str]:
    """Stream text from an OpenAI-compatible LLM.

    Parameters
    ----------
    instruction:
        Prompt sent to the model.
    options:
        Model and provider configuration.

    Returns
    -------
    Iterator[str]
        A generator yielding chunks of text from the model.
    """

    client = _create_client(options.provider)

    def _stream() -> Iterator[str]:
        with client.responses.stream(
            model=options.model,
            input=instruction,
            tools=list(options.tools) if options.tools else None,
        ) as stream:
            for event in stream:
                if event.type == "response.output_text.delta":
                    yield event.delta
                elif event.type == "response.error":
                    raise RuntimeError(event.error.message)

    return _stream()


__all__ = ["ModelOptions", "request"]
