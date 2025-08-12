from __future__ import annotations

import logging
import shutil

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


@contextmanager
def lock_note(profile_id: str, note_id: str, must_exist=False) -> Iterator[Path]:
    """Acquire an exclusive lock for a note's directory (cross-platform)."""
    ndir = note_dir(profile_id, note_id)

    if must_exist and not ndir.exists():
        raise FileNotFoundError(f"note {note_id} does not exist")

    ndir.mkdir(parents=True, exist_ok=True)
    lock_path = ndir / ".lock"
    with open(lock_path, "w") as fh:
        portalocker.lock(fh, portalocker.LOCK_EX)
        try:
            yield ndir
        finally:
            portalocker.unlock(fh)


@contextmanager
def init_note_storage(profile_id: str, note_id: str) -> Iterator[Path]:
    """Initialize the storage for a note, yielding the path to the note's directory in which things can be placed"""
    with lock_note(profile_id, note_id) as ndir:
        # Remove all contents of the directory, but keep the directory itself
        for child in ndir.iterdir():
            if (child.is_file() or child.is_symlink()) and child.name != ".lock":
                child.unlink()
            elif child.is_dir():
                shutil.rmtree(child)

        try:
            yield ndir
        except Exception:
            logging.exception(
                "failure initializing note storage for %s/%s", profile_id, note_id
            )

            try:
                shutil.rmtree(ndir)
            except Exception:
                pass

            raise


def read_json(path: Path) -> dict:
    with path.open("r", encoding="utf-8") as fh:
        return json.load(fh)


def write_json(path: Path, data: dict) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    with path.open("w", encoding="utf-8") as fh:
        json.dump(data, fh)

def note_meta_path(profile_id: str, note_id: str) -> Path:
    return note_dir(profile_id, note_id) / "meta.json"

def update_note_meta(profile_id: str, note_id: str, new_data: dict, must_exist=False):
    with lock_note(profile_id, note_id, must_exist=must_exist) as n_dir:
        write_json(n_dir / "meta.json", {
            **read_json(n_dir / "meta.json"),
            **new_data,
        })