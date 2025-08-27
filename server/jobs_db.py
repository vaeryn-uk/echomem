from __future__ import annotations

import json
import sqlite3
import uuid
from pathlib import Path
from typing import List, Optional

from server.daemon.job import Job

DB_PATH = Path('jobs.sqlite')

SCHEMA = """
CREATE TABLE IF NOT EXISTS jobs (
    id TEXT PRIMARY KEY,
    state TEXT NOT NULL,
    data TEXT NOT NULL
);
"""

def _connect() -> sqlite3.Connection:
    conn = sqlite3.connect(DB_PATH, timeout=10.0)
    conn.row_factory = sqlite3.Row
    conn.execute("PRAGMA journal_mode=WAL;")
    conn.execute("PRAGMA synchronous=NORMAL;")
    conn.execute("PRAGMA busy_timeout=10000;")
    conn.executescript(SCHEMA)
    return conn

def enqueue(job: Job) -> str:
    job_id = str(uuid.uuid4())
    with _connect() as conn:
        conn.execute(
            "INSERT INTO jobs (id, state, data) VALUES (?, 'waiting', ?)",
            (job_id, json.dumps(job.to_json_dict())),
        )
        conn.commit()
    return job_id

def claim(job_id: str) -> Optional[Job]:
    with _connect() as conn:
        row = conn.execute(
            "SELECT data FROM jobs WHERE id = ?", (job_id,)
        ).fetchone()
        if row is None:
            return None
        conn.execute(
            "UPDATE jobs SET state = 'processing' WHERE id = ?", (job_id,)
        )
        conn.commit()
        return Job.from_json_dict(json.loads(row["data"]))

def delete(job_id: str) -> None:
    with _connect() as conn:
        conn.execute("DELETE FROM jobs WHERE id = ?", (job_id,))
        conn.commit()

def processing_jobs() -> List[str]:
    with _connect() as conn:
        rows = conn.execute(
            "SELECT id FROM jobs WHERE state = 'processing'"
        ).fetchall()
        return [row["id"] for row in rows]
