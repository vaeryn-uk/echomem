"""Configuration system for nomem.

Configuration values can come from the command line, environment variables,
and an optional ``nomem.yaml`` file in the current working directory. Values
are namespaced using dotted keys (e.g. ``transcription.model``) and resolved
with the following precedence:

1. Command line arguments (``--transcription.model=small``)
2. Environment variables prefixed with ``NOMEM_`` (``NOMEM_TRANSCRIPTION_MODEL=small``)
3. ``nomem.yaml`` file using nested dictionaries
4. Default value supplied when declaring the variable

Each configuration variable is declared as a ``ConfigVar`` at module level and
can be retrieved with ``ConfigVar.get()``:

```
from server.config import TRANSCRIPTION_MODEL
model_name = TRANSCRIPTION_MODEL.get()
```
"""

from __future__ import annotations

import argparse
import os
from pathlib import Path
from typing import Any, Dict, Optional

import yaml

__all__ = [
    "ConfigVar",
    "TRANSCRIPTION_MODEL",
    "TRANSCRIPTION_DEVICE",
    "TRANSCRIPTION_COMPUTE_TYPE",
    "TRANSCRIPTION_LANGUAGE",
    "TRANSCRIPTION_BEAM_SIZE",
    "TRANSCRIPTION_VAD",
    "TRANSCRIPTION_SAMPLE_RATE",
    "TRANSCRIPTION_BLOCK_SECONDS",
    "TRANSCRIPTION_PROCESS_INTERVAL",
    "TRANSCRIPTION_CONTEXT_SECONDS",
    "TRANSCRIPTION_TIMESTAMPS",
]


_registry: list["ConfigVar"] = []


class ConfigVar:
    """Represents a single configuration variable.

    Parameters
    ----------
    name:
        Dotted name used for CLI options, env vars and YAML keys.
    default:
        Default value if not specified elsewhere.
    type:
        Callable used to cast string values (``int``, ``float``, ``bool``, ...).
    help:
        Description shown in ``--help`` output.
    """

    def __init__(self, name: str, default: Any = None, *, type: type = str, help: str | None = None):
        self.name = name
        self.default = default
        self.type = type
        self.help = help
        _registry.append(self)

    def get(self) -> Any:
        """Return the resolved value for this configuration variable."""
        return _manager.get(self)


class _Manager:
    def __init__(self) -> None:
        self._loaded = False
        self._values: Dict[str, Any] = {}

    # ---- loading helpers -------------------------------------------------
    def _load_yaml(self) -> Dict[str, Any]:
        path = Path("nomem.yaml")
        if path.is_file():
            with path.open("r", encoding="utf-8") as fh:
                return yaml.safe_load(fh) or {}
        return {}

    @staticmethod
    def _lookup(data: Dict[str, Any], dotted: str) -> Optional[Any]:
        cur: Any = data
        for part in dotted.split("."):
            if not isinstance(cur, dict) or part not in cur:
                return None
            cur = cur[part]
        return cur

    @staticmethod
    def _cast(value: Any, type_: type) -> Any:
        if type_ is bool:
            return str(value).lower() in {"1", "true", "yes", "on"}
        return type_(value)

    # ---- public API ------------------------------------------------------
    def load(self) -> None:
        if self._loaded:
            return

        # defaults
        for var in _registry:
            self._values[var.name] = var.default

        # YAML file
        yaml_cfg = self._load_yaml()
        for var in _registry:
            val = self._lookup(yaml_cfg, var.name)
            if val is not None:
                self._values[var.name] = val

        # environment variables
        for var in _registry:
            env_name = f"NOMEM_{var.name.upper().replace('.', '_')}"
            if env_name in os.environ:
                self._values[var.name] = self._cast(os.environ[env_name], var.type)

        # command line arguments
        parser = argparse.ArgumentParser(add_help=False)
        for var in _registry:
            arg = f"--{var.name}"
            dest = var.name.replace(".", "_")
            if var.type is bool:
                parser.add_argument(arg, dest=dest, action="store_true", help=var.help)
            else:
                parser.add_argument(arg, dest=dest, type=var.type, help=var.help)
        args, _ = parser.parse_known_args()
        for var in _registry:
            dest = var.name.replace(".", "_")
            if hasattr(args, dest) and getattr(args, dest) is not None:
                self._values[var.name] = getattr(args, dest)

        self._loaded = True

    def get(self, var: ConfigVar) -> Any:
        self.load()
        return self._values[var.name]


_manager = _Manager()


# ---- Transcription config variables --------------------------------------
TRANSCRIPTION_MODEL = ConfigVar(
    "transcription.model",
    default="small",
    help="Model size or path (e.g., tiny, base, small, medium, large-v3).",
)

TRANSCRIPTION_DEVICE = ConfigVar(
    "transcription.device",
    default="auto",
    help="Device: auto, cpu, cuda, or specific GPU id.",
)

TRANSCRIPTION_COMPUTE_TYPE = ConfigVar(
    "transcription.compute_type",
    default="auto",
    help="Compute type: auto, int8, int8_float16, float16, float32.",
)

TRANSCRIPTION_LANGUAGE = ConfigVar(
    "transcription.language",
    default=None,
    help="Force language code (e.g., en, fr). Default: auto-detect.",
)

TRANSCRIPTION_BEAM_SIZE = ConfigVar(
    "transcription.beam_size",
    default=1,
    type=int,
    help="Beam size (1 = greedy).",
)

TRANSCRIPTION_VAD = ConfigVar(
    "transcription.vad",
    default=False,
    type=bool,
    help="Enable VAD filtering.",
)

TRANSCRIPTION_SAMPLE_RATE = ConfigVar(
    "transcription.sample_rate",
    default=16000,
    type=int,
    help="Capture sample rate (Hz).",
)

TRANSCRIPTION_BLOCK_SECONDS = ConfigVar(
    "transcription.block_seconds",
    default=0.5,
    type=float,
    help="Audio block size pulled from the mic.",
)

TRANSCRIPTION_PROCESS_INTERVAL = ConfigVar(
    "transcription.process_interval",
    default=5.0,
    type=float,
    help="How often (s) to run transcription.",
)

TRANSCRIPTION_CONTEXT_SECONDS = ConfigVar(
    "transcription.context_seconds",
    default=120.0,
    type=float,
    help="Keep this much recent audio for context.",
)

TRANSCRIPTION_TIMESTAMPS = ConfigVar(
    "transcription.timestamps",
    default=False,
    type=bool,
    help="Print timestamps with each segment.",
)
