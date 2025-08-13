from __future__ import annotations

import logging
import shutil

import portalocker

from .daemon.job import JobCmd, JobState, Job

"""Filesystem utilities for storing profiles and notes."""

from contextlib import contextmanager
import json
from pathlib import Path
import random
import string
from typing import IO, Iterator, Optional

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


class Note:
    """
    Abstraction over a note's on-disk representation.

    Use this when you need to read or write to a note's meta or contents.
    """

    def __init__(self, profile_id: str, note_id: str, create_if_not_exists: bool = True):
        self.profile_id = profile_id
        self.note_id = note_id
        self.dir = profile_dir(profile_id) / note_id
        if not self.dir.exists():
            if create_if_not_exists:
                self.dir.mkdir(parents=True, exist_ok=True)
            else:
                raise FileNotFoundError(f"note {note_id} does not exist")
        self._lock_fh: Optional[IO[str]] = None

    @contextmanager
    def lock(self) -> Iterator[None]:
        """
        Acquire an exclusive lock for this note if not already locked.

        This must be acquired for any write operations within this note.
        """
        if self._lock_fh is None:
            self.dir.mkdir(parents=True, exist_ok=True)
            lock_path = self.dir / ".lock"
            fh = open(lock_path, "w")
            portalocker.lock(fh, portalocker.LOCK_EX)
            self._lock_fh = fh
            try:
                yield
            finally:
                portalocker.unlock(fh)
                fh.close()
                self._lock_fh = None
        else:
            # Already locked; no-op for re-entrant usage.
            yield

    @contextmanager
    def init_storage(self) -> Iterator[Path]:
        """
        Prepare storage for this note by clearing existing contents.

        This yields within a locked context for subsequent write operations.
        """
        with self.lock():
            for child in self.dir.iterdir():
                if (child.is_file() or child.is_symlink()) and child.name != ".lock":
                    child.unlink()
                elif child.is_dir():
                    shutil.rmtree(child)

            try:
                yield self.dir
            except Exception:
                logging.exception(
                    "failure initializing note storage for %s/%s",
                    self.profile_id,
                    self.note_id,
                )
                try:
                    shutil.rmtree(self.dir)
                except Exception:
                    pass
                raise

    def meta_path(self) -> Path:
        return self.dir / "meta.json"

    def get_meta(self) -> dict:
        with self.lock():
            path = self.meta_path()
            if not path.exists():
                return {}
            return read_json(path)

    def update_meta(self, new_data: dict) -> dict:
        with self.lock():
            meta = self.get_meta()
            meta.update(new_data)
            write_json(self.meta_path(), meta)
            return meta

    def update_job(self, job: Job):
        with self.lock():
            existing = self.get_meta().get("jobs", {})
            existing[job.cmd] = job.to_json_dict()
            self.update_meta({"jobs": existing})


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