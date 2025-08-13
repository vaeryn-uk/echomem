from __future__ import annotations

import json
import sqlite3
from pathlib import Path
from typing import Dict, List


NOTES_SCHEMA = """
CREATE TABLE IF NOT EXISTS notes (
    id TEXT PRIMARY KEY,
    meta TEXT NOT NULL
)
"""


def connect(db_path: Path) -> sqlite3.Connection:
    """Return a SQLite connection and ensure the schema exists."""

    conn = sqlite3.connect(db_path)
    conn.row_factory = sqlite3.Row
    conn.execute(NOTES_SCHEMA)
    return conn


def upsert_note(conn: sqlite3.Connection, meta: Dict[str, object]) -> None:
    """Insert or replace a note stub in the database."""

    conn.execute(
        "INSERT OR REPLACE INTO notes (id, meta) VALUES (?, ?)",
        (meta.get("id"), json.dumps(meta)),
    )


def list_notes(
    conn: sqlite3.Connection, limit: int, offset: int
) -> List[Dict[str, object]]:
    """Retrieve note stubs ordered by insertion sequence."""

    cur = conn.execute(
        "SELECT meta FROM notes ORDER BY rowid LIMIT ? OFFSET ?",
        (limit, offset),
    )
    return [json.loads(row["meta"]) for row in cur.fetchall()]

