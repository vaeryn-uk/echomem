from __future__ import annotations

from contextlib import contextmanager
import datetime
import logging
import sqlite3
from typing import TYPE_CHECKING, Any

if TYPE_CHECKING:
    from collections.abc import Iterator
    from pathlib import Path

NOTES_SCHEMA = """
CREATE TABLE IF NOT EXISTS notes (
    id TEXT PRIMARY KEY,
    created_at TEXT NOT NULL,
    title TEXT NULL
)
"""


def _str_to_datetime(s: str) -> datetime.datetime:
    """Convert a string to a datetime object."""
    return datetime.datetime.fromisoformat(s)


def _datetime_to_str(dt: datetime.datetime) -> str:
    """Convert a datetime object to a string."""
    return dt.isoformat()


@contextmanager
def connect(db_path: Path) -> Iterator[sqlite3.Connection]:
    conn = sqlite3.connect(db_path, timeout=10.0)
    try:
        conn.row_factory = sqlite3.Row
        conn.execute("PRAGMA journal_mode=WAL;")
        conn.execute("PRAGMA synchronous=NORMAL;")
        conn.execute("PRAGMA busy_timeout=10000;")
        conn.executescript(NOTES_SCHEMA)
        yield conn
        conn.commit()
    finally:
        conn.close()


def upsert_note(
    db_path: Path, note_id: str, created_at: datetime.datetime, title: str | None
) -> None:
    """Insert or replace a note stub in the database."""
    with connect(db_path) as conn:
        logging.debug(f"upsert_note({note_id}, {created_at}, {title})")
        conn.execute(
            "INSERT OR REPLACE INTO notes (id, created_at, title) VALUES (?, ?, ?)",
            (note_id, _datetime_to_str(created_at), title),
        )


def list_notes(db_path: Path, limit: int, offset: int) -> list[dict[str, Any]]:
    """Retrieve note stubs ordered by insertion sequence."""
    with connect(db_path) as conn:
        cur = conn.execute(
            "SELECT id, created_at, title FROM notes ORDER BY created_at DESC LIMIT ? OFFSET ?",
            (limit, offset),
        )
        return [
            {
                **row,
                "created_at": _str_to_datetime(row["created_at"]),
            }
            for row in cur.fetchall()
        ]
