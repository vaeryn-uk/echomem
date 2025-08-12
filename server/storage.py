from __future__ import annotations

import portalocker

"""Filesystem utilities for storing profiles and notes."""

from contextlib import contextmanager
import json
from pathlib import Path
import random
import string
from typing import Iterator

from .config import PROFILES_DIRECTORY


def storage_init():
    PROFILES_DIRECTORY.get().mkdir(exist_ok=True)


storage_init()


def generate_profile_id(length: int = 6) -> str:
    """Return a random profile id consisting of lowercase alphanumerics."""
    alphabet = string.ascii_lowercase + string.digits
    while True:
        candidate = "".join(random.choices(alphabet, k=length))
        if not (PROFILES_DIRECTORY.get() / candidate).exists():
            return candidate


def profile_dir(profile_id: str) -> Path:
    return PROFILES_DIRECTORY.get() / profile_id


def note_dir(profile_id: str, note_id: str) -> Path:
    return profile_dir(profile_id) / note_id


@contextmanager
def lock_profile(profile_id: str) -> Iterator[None]:
    """Acquire an exclusive lock for a profile's directory (cross-platform)."""
    pdir = profile_dir(profile_id)
    pdir.mkdir(parents=True, exist_ok=True)
    lock_path = pdir / ".lock"
    with open(lock_path, "w") as fh:
        portalocker.lock(fh, portalocker.LOCK_EX)
        try:
            yield
        finally:
            portalocker.unlock(fh)


def read_json(path: Path) -> dict:
    with path.open("r", encoding="utf-8") as fh:
        return json.load(fh)


def write_json(path: Path, data: dict) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    with path.open("w", encoding="utf-8") as fh:
        json.dump(data, fh)
