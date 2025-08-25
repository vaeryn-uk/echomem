from __future__ import annotations

import datetime
import logging
import sqlite3
from typing import TYPE_CHECKING, Any, Optional
import uuid

from server.daemon.thought_extraction import ThoughtList

if TYPE_CHECKING:
    from pathlib import Path

PROFILE_SCHEMA = """
CREATE TABLE IF NOT EXISTS notes (
    id TEXT PRIMARY KEY,
    created_at TEXT NOT NULL,
    title TEXT NULL
);
    
CREATE TABLE IF NOT EXISTS thoughts (
    id TEXT PRIMARY KEY,
    created_at TEXT NOT NULL,
    note_id TEXT,
    thought TEXT,
    title TEXT NULL,
    is_todo INTEGER DEFAULT 0,
    due_date TEXT NULL,
    completed_at TEXT NULL,
    tags TEXT,
    deleted_at TEXT NULL,
    last_updated TEXT NOT NULL,
    FOREIGN KEY (note_id) REFERENCES notes(id) ON DELETE CASCADE
);
"""


def _str_to_datetime(s: str) -> datetime.datetime:
    """Convert a string to a datetime object."""
    return datetime.datetime.fromisoformat(s)


def _datetime_to_str(dt: datetime.datetime) -> str:
    """Convert a datetime object to a string."""
    return dt.isoformat()


def _str_to_date(s: str) -> datetime.date:
    """Convert a string to a datetime object."""
    return datetime.date.fromisoformat(s)


def _date_to_str(dt: datetime.date) -> str:
    """Convert a datetime object to a string."""
    return dt.isoformat()


class ReadDbHandle:
    """
    A handle to read to from profile database. Do not use directly; get via Profile.read_db().
    """

    def __init__(self, db_path: Path) -> None:
        self.conn = sqlite3.connect(db_path, timeout=10.0)

        self.conn.row_factory = sqlite3.Row
        self.conn.execute("PRAGMA journal_mode=WAL;")
        self.conn.execute("PRAGMA synchronous=NORMAL;")
        self.conn.execute("PRAGMA busy_timeout=10000;")
        self.conn.executescript(PROFILE_SCHEMA)

    def list_notes(self, limit: int, offset: int) -> tuple[list[dict[str, Any]], int]:
        """Retrieve note stubs ordered by insertion sequence along with total count."""
        cur = self.conn.execute(
            "SELECT id, created_at, title FROM notes ORDER BY created_at DESC LIMIT ? OFFSET ?",
            (limit, offset),
        )
        notes = [
            {
                **row,
                "created_at": _str_to_datetime(row["created_at"]),
            }
            for row in cur.fetchall()
        ]

        total = self.conn.execute("SELECT COUNT(*) FROM notes").fetchone()[0]
        return notes, total

    def list_thoughts(
        self,
        limit: int,
        offset: int,
        *,
        todos: Optional[bool] = None,
        due_before: datetime.datetime | None = None,
        tags: list[str] | None = None,
        order: str = "createdDate",
        note_id: str | None = None,
        updated_after: datetime.datetime | None = None,
        include_deleted: bool = False,
    ) -> tuple[list[dict[str, Any]], int]:
        """Retrieve thoughts with optional filtering and ordering along with total count."""

        base_query = (
            "SELECT id, created_at, note_id, thought, title, is_todo, due_date, completed_at, tags, deleted_at, last_updated"
            " FROM thoughts"
        )
        where: list[str] = []
        params: list[Any] = []

        if todos is not None:
            where.append("is_todo = 1" if todos else "is_todo = 0")

        if due_before is not None:
            where.append("due_date IS NOT NULL AND due_date < ?")
            params.append(_datetime_to_str(due_before))

        if tags:
            tag_clauses = []
            for tag in tags:
                tag_clauses.append("tags LIKE ?")
                params.append(f"%|{tag}|%")
            if tag_clauses:
                where.append("(" + " OR ".join(tag_clauses) + ")")

        if note_id is not None:
            where.append("note_id = ?")
            params.append(note_id)

        if updated_after is not None:
            where.append("last_updated > ?")
            params.append(_datetime_to_str(updated_after))

        if not include_deleted:
            where.append("deleted_at IS NULL")

        if order == "dueDate":
            where.append("due_date IS NOT NULL")
            order_clause = "ORDER BY due_date ASC"
        else:
            order_clause = "ORDER BY created_at DESC"

        if where:
            where_clause = " WHERE " + " AND ".join(where)
        else:
            where_clause = ""

        total_query = "SELECT COUNT(*) FROM thoughts" + where_clause
        total = self.conn.execute(total_query, params).fetchone()[0]

        query = base_query + where_clause + f" {order_clause} LIMIT ? OFFSET ?"
        query_params = params + [limit, offset]
        cur = self.conn.execute(query, query_params)

        results = []
        for row in cur.fetchall():
            results.append(
                {
                    "id": row["id"],
                    "created_at": _str_to_datetime(row["created_at"]),
                    "note_id": row["note_id"],
                    "thought": row["thought"],
                    "title": row['title'],
                    "is_todo": bool(row["is_todo"]),
                    "due_date": (
                        _str_to_date(row["due_date"]) if row["due_date"] else None
                    ),
                    "completed_at": (
                        _str_to_datetime(row["completed_at"])
                        if row["completed_at"]
                        else None
                    ),
                    "tags": [t for t in row["tags"].split("|") if t] if row["tags"] else [],
                    "deleted_at": (
                        _str_to_datetime(row["deleted_at"]) if row["deleted_at"] else None
                    ),
                    "last_updated": _str_to_datetime(row["last_updated"]),
                }
            )

        return results, total

    def close(self):
        self.conn.close()


class WriteDbHandle(ReadDbHandle):
    """
    A handle to write to a profile database. Do not use directly; get via Profile.write_db().
    """

    def upsert_note(
        self, note_id: str, created_at: datetime.datetime, title: str | None
    ) -> None:
        """Insert or replace a note stub in the database."""
        logging.debug(f"upsert_note({note_id}, {created_at}, {title})")
        self.conn.execute(
            "INSERT OR REPLACE INTO notes (id, created_at, title) VALUES (?, ?, ?)",
            (note_id, _datetime_to_str(created_at), title),
        )
    def upsert_thoughts(self, created_at: datetime.datetime, thought_list: ThoughtList, note_id: str):
        self.conn.execute("DELETE FROM thoughts WHERE note_id = ?", (note_id,))

        for thought in thought_list.thoughts:
            now_str = _datetime_to_str(created_at)
            self.conn.execute(
                """
                INSERT INTO thoughts(id, created_at, note_id, thought, title, is_todo, due_date, completed_at, tags, deleted_at, last_updated)
                VALUES(?, ?, ?, ?, ?, ?, ?, ?, ?, NULL, ?)
                """,
                (
                    uuid.uuid4().hex,
                    now_str,
                    note_id,
                    thought.thought,
                    thought.title,
                    thought.todo,
                    _date_to_str(thought.dueDate) if thought.dueDate else None,
                    None,
                    (
                        "".join([f"|{tag}|" for tag in thought.tags])
                        if thought.tags
                        else "",
                    ),
                    now_str,
                ),
            )

    def close(self):
        self.conn.commit()
        super().close()

    def delete_thoughts(self, thought_ids: list[str]) -> int:
        if not thought_ids:
            return 0

        placeholders = ",".join("?" for _ in thought_ids)
        now = _datetime_to_str(datetime.datetime.now(datetime.UTC))
        sql = (
            "UPDATE thoughts SET note_id = NULL, thought = NULL, title = NULL, "
            "is_todo = NULL, due_date = NULL, completed_at = NULL, tags = NULL, "
            "deleted_at = ?, last_updated = ? WHERE id IN (" + placeholders + ")"
        )
        cur = self.conn.execute(sql, [now, now, *thought_ids])

        return cur.rowcount  # number of rows updated
