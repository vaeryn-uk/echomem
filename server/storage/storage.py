from __future__ import annotations

from datetime import UTC, datetime, date
from enum import Enum
import logging
import shutil

import portalocker

from .db import ReadDbHandle, WriteDbHandle

"""Filesystem utilities for storing profiles and notes."""

from contextlib import contextmanager, suppress
import json
import random
import string
from typing import IO, TYPE_CHECKING, Optional, TextIO

from server.config import PROFILES_DIRECTORY

from . import db

if TYPE_CHECKING:
    from collections.abc import Iterator
    from pathlib import Path

    from server.daemon.job import Job


def storage_init() -> None:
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


class Profile:
    def __init__(self, profile_id: str, create_if_not_exists: bool = True) -> None:
        self.id = profile_id
        self._lock_fh: IO[str] | None = None

        if create_if_not_exists:
            self.dir.mkdir(parents=True, exist_ok=True)
        elif not self.dir.exists():
            msg = f"profile {profile_id} does not exist"
            raise FileNotFoundError(msg)

    @staticmethod
    def new():
        return Profile(generate_profile_id())

    def note(self, node_id: str, create_if_not_exists: bool = True) -> Note:
        return Note(self, node_id, create_if_not_exists)

    @property
    def dir(self) -> Path:
        return profile_dir(self.id)

    def update_meta(self, new_data: dict) -> dict:
        with self.lock():
            meta = self.get_meta()
            meta.update(new_data)
            write_json(self.meta_path(), meta)
            return meta

    @contextmanager
    def lock(self) -> Iterator[None]:
        """Acquire an exclusive lock for this profile if not already locked.

        This must be acquired for any write operations within this profile.
        Note that Notes are locked separately; notes can still be accessed
        even when its Profile is locked.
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

    def meta_path(self) -> Path:
        return self.dir / "meta.json"

    def get_meta(self) -> dict:
        path = self.meta_path()
        if not path.exists():
            return {}
        return read_json(path)

    @property
    def db_path(self) -> Path:
        return self.dir / "profile.sqlite"

    @contextmanager
    def read_from_db(self) -> Iterator[db.ReadDbHandle]:
        handle = ReadDbHandle(self.db_path)
        try:
            yield handle
        finally:
            handle.close()

    @contextmanager
    def write_to_db(self) -> Iterator[WriteDbHandle]:
        with self.lock():
            handle = WriteDbHandle(self.db_path)
            try:
                yield handle
            finally:
                handle.close()

    def list_notes(self, limit: int = 100, offset: int = 0):
        """Return note stubs and total count."""
        with self.read_from_db() as dbh:
            return dbh.list_notes(limit, offset)

    def list_thoughts(
        self,
        limit: int = 100,
        offset: int = 0,
        *,
        todos: Optional[bool] = None,
        due_before: datetime | None = None,
        tags: list[str] | None = None,
        order: str = "createdDate",
        note_id: str | None = None,
        updated_after: datetime | None = None,
        include_deleted: bool = False,
    ):
        """Return thoughts with optional filtering and total count."""
        with self.read_from_db() as dbh:
            thoughts, total = dbh.list_thoughts(
                limit,
                offset,
                todos=todos,
                due_before=due_before,
                tags=tags,
                order=order,
                note_id=note_id,
                updated_after=updated_after,
                include_deleted=include_deleted,
            )

        for t in thoughts:
            t["profile_id"] = self.id

        return thoughts, total

    def is_valid(self):
        return self.meta_path().exists()

    def delete_thoughts(self, thought_ids: list[str]) -> int:
        with self.write_to_db() as dbh:
            return dbh.delete_thoughts(thought_ids)


class KnownFile(str, Enum):
    AUDIO = "raw.mp4"
    RAW_TEXT = "raw.txt"
    TRANSCRIBED_TEXT = "transcribed.txt"


BINARY_FILES = [KnownFile.AUDIO]


class Note:
    """Abstraction over a note's on-disk representation.

    Use this when you need to read or write to a note's meta or contents.
    """

    def __init__(
        self, profile: Profile, note_id: str, create_if_not_exists: bool = True
    ) -> None:
        self.profile = profile
        self.note_id = note_id
        self.dir = self.profile.dir / note_id

        if not self.dir.exists():
            if create_if_not_exists:
                self.dir.mkdir(parents=True, exist_ok=True)
            else:
                msg = f"note {note_id} does not exist"
                raise FileNotFoundError(msg)

        self._lock_fh: IO[str] | None = None

    @contextmanager
    def get_text(self) -> Iterator[TextIO[str]]:
        if self.file_exists(KnownFile.TRANSCRIBED_TEXT):
            with self.file_path(KnownFile.TRANSCRIBED_TEXT).open(
                "r", encoding="utf-8"
            ) as fh:
                yield fh
        elif self.file_exists(KnownFile.RAW_TEXT):
            with self.file_path(KnownFile.RAW_TEXT).open("r", encoding="utf-8") as fh:
                yield fh
        else:
            raise FileNotFoundError(f"no text found for note {self.note_id}")

    @contextmanager
    def write_file(self, known_file: KnownFile) -> Iterator[IO[str]]:
        if known_file in BINARY_FILES:
            mode = "wb"
            encoding = None
        else:
            mode = "w"
            encoding = "utf-8"

        with (
            self.lock(),
            (self.dir / str(known_file.value)).open(mode, encoding=encoding) as fh,
        ):
            yield fh

    def file_exists(self, known_file: KnownFile) -> bool:
        return self.file_path(known_file).exists()

    def file_path(self, known_file: KnownFile, verify_exists=False) -> Path:
        path = self.dir / known_file.value

        if verify_exists and not path.exists():
            msg = f"note file {path} does not exist"
            raise FileNotFoundError(msg)

        return path

    @contextmanager
    def lock(self) -> Iterator[None]:
        """Acquire an exclusive lock for this note if not already locked.

        This must be acquired for any write operations within this note.
        """
        # For simplicity, we just lock the whole profile for now.
        with self.profile.lock():
            yield

    @contextmanager
    def init_storage(self) -> Iterator[Path]:
        """Prepare storage for this note by clearing existing contents.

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
                    self.profile.id,
                    self.note_id,
                )
                with suppress(Exception):
                    shutil.rmtree(self.dir)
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

            # Update profile-level database with stub information
            with self.profile.write_to_db() as conn:
                conn.upsert_note(
                    self.note_id,
                    (
                        datetime.fromisoformat(meta["createdAt"])
                        if "createdAt" in meta
                        else datetime.now(UTC)
                    ),
                    meta.get("title", None),
                )

        return meta

    def update_job(self, job: Job) -> None:
        with self.lock():
            existing = self.get_meta().get("jobs", {})
            existing[job.cmd] = job.to_json_dict()
            self.update_meta({"jobs": existing})


def read_json(path: Path) -> dict:
    with path.open("r", encoding="utf-8") as fh:
        return json.load(fh)


def write_json(path: Path, data: dict) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    with path.open("w", encoding="utf-8") as fh:
        json.dump(data, fh)

def all_profiles() -> list[Profile]:
    out = []

    for child in PROFILES_DIRECTORY.get().iterdir():
        if child.is_dir():
            profile = Profile(child.name)
            if profile.is_valid():
                out.append(profile)

    return out
