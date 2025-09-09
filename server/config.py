"""Configuration system for echomem.

Configuration values can come from the command line, environment variables,
and an optional ``echomem.config.yaml`` file in the current working directory. Values
are namespaced using dotted keys (e.g. ``transcription.model``) and resolved
with the following precedence:

1. Command line arguments (``--transcription.model=small``)
2. Environment variables prefixed with ``ECHOMEM_`` (``ECHOMEM_TRANSCRIPTION_MODEL=small``)
3. ``echomem.config.yaml`` file using nested dictionaries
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
import textwrap
from argparse import ArgumentParser
import logging
import os
from pathlib import Path
from typing import TYPE_CHECKING, Any, TypeVar, Optional

import yaml

if TYPE_CHECKING:
    from collections.abc import Callable

_registry: list[ConfigVar] = []

T = TypeVar("T")


class ConfigVar[T]:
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

    def __init__(
        self,
        name: str,
        type: type,
        default: Any = None,
        *,
        help: str | None = None,
        choices: list[T] | None = None,
        process_fn: Callable[[Any], T] | None = None,
    ) -> None:
        self.name = name
        self.default = default
        self.type = type
        self.help = help
        self.choices = choices
        self.process_fn = process_fn
        _registry.append(self)

        type_str = self.type.__name__
        if type_str == "str":
            type_str = "string"

        self.help = f"{self.help.removesuffix('.')} (type: {type_str}) (env: {self.env_name})"

    @property
    def env_name(self) -> str | None:
        return f"ECHOMEM_{self.name.upper().replace('.', '_')}"

    @property
    def cli_arg_name(self) -> str | None:
        return self.name

    @property
    def section(self):
        return self.name.split(".")[0]

    @property
    def key(self):
        return self.name.split(".")[1]

    def get(self) -> T:
        """Return the resolved value for this configuration variable."""
        return (
            self.process_fn(_manager.get(self))
            if self.process_fn
            else _manager.get(self)
        )

    def is_from_default(self) -> bool:
        return _manager.is_defaulted(self.name)


class _Manager:
    def __init__(self) -> None:
        self._loaded = False
        self._values: dict[str, Any] = {}
        self._defaulted_values: list[str] = []

    def is_defaulted(self, name: str) -> bool:
        return name in self._defaulted_values

    # ---- loading helpers -------------------------------------------------
    def _load_yaml(self) -> dict[str, Any]:
        path = Path("echomem.config.yaml")
        if path.is_file():
            with path.open("r", encoding="utf-8") as fh:
                return yaml.safe_load(fh) or {}
        return {}

    @staticmethod
    def _lookup(data: dict[str, Any], dotted: str) -> Any | None:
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

        # command line arguments
        parser = arg_parser(add_help=False)
        args, _ = parser.parse_known_args()
        for var in _registry:
            dest = var.cli_arg_name.replace(".", "_")

            if var.type is bool and var.default == False and not getattr(args, dest):
                # Ignore missing bool flags as their omission should be overwritten by
                # env/config file below.
                continue

            if hasattr(args, dest) and getattr(args, dest) is not None:
                self._values[var.name] = self._cast(getattr(args, dest), var.type)

        # environment variables
        for var in _registry:
            if var.env_name in os.environ and var.name not in self._values:
                self._values[var.name] = self._cast(os.environ[var.env_name], var.type)

        # YAML file
        yaml_cfg = self._load_yaml()
        for var in _registry:
            val = self._lookup(yaml_cfg, var.name)
            if val is not None and var.name not in self._values:
                self._values[var.name] = val

        # defaults
        for var in _registry:
            if var.name not in self._values:
                self._values[var.name] = var.default
                self._defaulted_values.append(var.name)

        self._loaded = True

    def get(self, var: ConfigVar) -> Any:
        self.load()
        return self._values[var.name]


_manager = _Manager()

def reload_config():
    global _manager
    _manager = _Manager()


def arg_parser(**kwargs) -> ArgumentParser:
    parser = argparse.ArgumentParser(**kwargs)

    for var in _registry:
        if not var.cli_arg_name:
            continue

        arg = f"--{var.cli_arg_name}"

        dest = var.cli_arg_name.replace(".", "_")

        if var.type is bool:
            parser.add_argument(arg, dest=dest, action="store_true", help=var.help)
        else:
            parser.add_argument(arg, dest=dest, type=var.type, help=var.help)

    return parser


def resolved_dict() -> dict:
    config: dict = {}
    for var in _registry:
        parts = var.name.split(".")
        current = config
        for part in parts[:-1]:
            current = current.setdefault(part, {})
        current[parts[-1]] = {
            "value": var.get(),
            "help": var.help,
            "type": var.type.__name__,
        }
    return config

def write_to_file(var : ConfigVar[T], value: T, path: str = "echomem.config.yaml") -> None:
    # Load existing YAML if it exists
    if os.path.exists(path):
        with open(path, "r") as f:
            try:
                data = yaml.safe_load(f) or {}
            except yaml.YAMLError:
                data = {}
    else:
        data = {}

    # Walk dot-notation (e.g. "a.b.c") and merge
    keys = var.name.split(".")
    ref = data
    for k in keys[:-1]:
        if k not in ref or not isinstance(ref[k], dict):
            ref[k] = {}
        ref = ref[k]
    ref[keys[-1]] = value

    # Write merged YAML back
    with open(path, "w") as f:
        yaml.safe_dump(data, f, sort_keys=False)


# ---- Transcription config variables --------------------------------------
TRANSCRIPTION_MODEL = ConfigVar[str](
    "transcription.model",
    default="small",
    type=str,
    help="Model size or path (e.g., tiny, base, small, medium, large-v3).",
)

TRANSCRIPTION_DEVICE = ConfigVar[str](
    "transcription.device",
    default="auto",
    type=str,
    help="Device: auto, cpu, cuda, or specific GPU id.",
)

TRANSCRIPTION_COMPUTE_TYPE = ConfigVar[str](
    "transcription.compute_type",
    default="auto",
    type=str,
    help="Compute type: auto, int8, int8_float16, float16, float32.",
    choices=["auto", "int8", "int8_float16", "float16", "float32"],
)

TRANSCRIPTION_LANGUAGE = ConfigVar[str](
    "transcription.language",
    default=None,
    type=str,
    help="Force language code (e.g., en, fr). Default: auto-detect.",
)

TRANSCRIPTION_BEAM_SIZE = ConfigVar[str](
    "transcription.beam_size",
    default=1,
    type=int,
    help="Beam size (1 = greedy).",
)

TRANSCRIPTION_VAD = ConfigVar[bool](
    "transcription.vad",
    default=False,
    type=bool,
    help="Enable VAD filtering.",
)

TRANSCRIPTION_SAMPLE_RATE = ConfigVar[int](
    "transcription.sample_rate",
    default=16000,
    type=int,
    help="Capture sample rate (Hz).",
)

TRANSCRIPTION_BLOCK_SECONDS = ConfigVar[float](
    "transcription.block_seconds",
    default=0.5,
    type=float,
    help="Audio block size pulled from the mic.",
)

TRANSCRIPTION_PROCESS_INTERVAL = ConfigVar[float](
    "transcription.process_interval",
    default=5.0,
    type=float,
    help="How often (s) to run transcription.",
)

TRANSCRIPTION_CONTEXT_SECONDS = ConfigVar[float](
    "transcription.context_seconds",
    default=120.0,
    type=float,
    help="Keep this much recent audio for context.",
)

TRANSCRIPTION_TIMESTAMPS = ConfigVar[bool](
    "transcription.timestamps",
    default=False,
    type=bool,
    help="Include timestamps in generated transcriptions.",
)

PROFILES_DIRECTORY = ConfigVar[Path](
    "storage.profiles",
    default="profiles",
    type=str,
    help="Directory where profiles are stored. Relative to current working directory.",
    process_fn=lambda x: Path(x).resolve() if x else None,
)

DAEMON_HOST = ConfigVar[str](
    "daemon.host",
    default="127.0.0.1",
    type=str,
    help="Where the daemon can be reached via a TCP socket.",
)

DAEMON_PORT = ConfigVar[int](
    "daemon.port",
    default=8765,
    type=int,
    help="Where the daemon can be reached via a TCP socket",
)

DAEMON_LOG_FREQUENCY = ConfigVar[int](
    "daemon.log_frequency",
    default=30,
    type=int,
    help="How often our background daemon will log job progress, in seconds."
)

LOG_FILE = ConfigVar[Path](
    "logging.file",
    process_fn=lambda x: Path(x).resolve() if x else None,
    default="echomem.log",
    type=str,
    help="Where the EchoMem logs are written to. Relative to current working directory.",
)

LOG_LEVEL = ConfigVar[str](
    "logging.level",
    default=logging.getLevelName(logging.INFO),
    choices=list(logging.getLevelNamesMapping().keys()),
    type=str,
    help="Log level for EchoMem",
)

SERVER_HOST = ConfigVar[str](
    "server.host",
    default="0.0.0.0",
    type=str,
    help="The host address the HTTP server listens on",
)

SERVER_PORT = ConfigVar[int](
    "server.port",
    default=8000,
    type=int,
    help="The port the HTTP server listens on",
)

SERVER_DAEMON_TIMEOUT = ConfigVar[float](
    "server.daemon_timeout",
    default=0.5,
    type=float,
    help="How long (s) the server will wait for a connection to the daemon before timing out",
)

SERVER_NO_MDNS = ConfigVar[bool](
    "server.no_mdns",
    default=False,
    type=bool,
    help="Set to disable mDNS advertisements over the local network.",
)

SERVER_NO_HTTPS = ConfigVar[bool](
    "server.no_https",
    default=False,
    type=bool,
    help="Disable HTTPS and run in plaintext. Not recommended; the app requires HTTPS to connect to the server.",
)

SERVER_REGENERATE_CA = ConfigVar[bool](
    "server.regenerate_ca",
    default=False,
    type=bool,
    help="Force generation of the CA certificate and key, even if it already exists.",
)

SERVER_CA_EXPIRY_DAYS = ConfigVar[int](
    "server.ca_expiry_days",
    default=365,
    type=int,
    help="When generating a new CA certificate, set the expiry date to this many days in the future from now",
)

THOUGHT_EXTRACTION_LLM_URL = ConfigVar[str](
    "thought_extraction.llm_url",
    default="http://localhost:11434/v1",
    type=str,
    help="URL to the LLM used for thought extraction.",
)

THOUGHT_EXTRACTION_LLM_MODEL = ConfigVar[str](
    "thought_extraction.llm_model",
    default="qwen3",
    type=str,
    help="Model name for thought extraction.",
)

SERVER_NAME = ConfigVar[str](
    "server.name",
    default="",
    type=str,
    help="Meaningful name of the server. Used to identify itself to users of connecting devices, e.g. \"myhome\"",
)

SERVER_ID = ConfigVar[str](
    "server.id",
    default="",
    type=str,
    help="Unique ID for the server. It's recommended to let the server generate this ID automatically.",
)

SERVER_NO_GUI = ConfigVar[bool](
    "server.no_gui",
    default=False,
    type=bool,
    help="Should the server display GUI elements?",
)

SERVER_NO_INTERACTIVE_TTY = ConfigVar[bool](
    "server.no_interactive_tty",
    default=False,
    type=bool,
    help="Should the server make command line interactive requests to the user?",
)

OLLAMA_EXECUTABLE = ConfigVar[str](
    "server.ollama_executable",
    default="%LOCALAPPDATA%\\Programs\\Ollama\\ollama app.exe",
    type=str,
    help="Path to the Ollama executable, used for server.ollama_autostart, otherwise ignored.",
)

OLLAMA_NUM_CTX = ConfigVar[int](
    "server.ollama_num_ctx",
    default=0,
    type=int,
    help=(
        "TODO: This is not yet implemented."
    ),
)

DISABLE_OLLAMA_AUTOSTART = ConfigVar[bool](
    "server.no_ollama_autostart",
    default=False,
    type=bool,
    help=(
        "By default, EchoMem will Automatically start Ollama and pull relevant models if missing, ensuring EchoMem is ready for use. "
        "This process uses thought_extraction.llm_url as the Ollama API base URL. "
        "Set this to disable this behavior."
    ),
)

def init_config():
    lines : list[str] = []
    values = sorted(_registry, key=lambda x: x.name)
    current: Optional[str] = None

    def write_line(line: str, indent=0, comment=False, comment_space=True):
        nonlocal lines
        width = 88

        if comment_space:
            prefix = ("  " * indent) + ("# " if comment else "")
        else:
            prefix = ("  " * indent) + ("#" if comment else "")

        # Edge case: empty line -> just write prefix (for comments) or a blank at indent level
        if line == "":
            lines.append(prefix.rstrip() + "\n")
            return

        # Determine the actual wrapping width
        wrap_width = width + len(prefix) - 1
        wrap_width = max(1, wrap_width)

        chunks = textwrap.wrap(
            line,
            width=wrap_width,
            break_long_words=False,
            break_on_hyphens=False
        )

        if not chunks:
            lines.append(prefix.rstrip() + "\n")
            return

        for chunk in chunks:
            lines.append(prefix + chunk + "\n")

    for entry in values:
        if current is None or entry.section != current:
            current = entry.section
            write_line(entry.section + ":")

        value = entry.get()

        if value is None:
            value = "null"
        elif isinstance(value, bool):
            value = "true" if value else "false"
        else:
            # whatever you want for non-bool, non-None values
            value = str(value)

        write_line(entry.help, indent=1, comment=True)
        write_line(f"{entry.key}: {value}", indent=1, comment=entry.is_from_default(), comment_space=False)
        write_line("")

    with open("echomem.config.yaml", "w") as fh:
        fh.writelines(lines)


def dump_config():
    values = sorted(_registry, key=lambda x: x.name)
    for var in values:
        print(f"{var.name}: {var.get()}")
