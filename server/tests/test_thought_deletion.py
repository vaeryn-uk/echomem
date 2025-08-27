import os
import uuid
from datetime import datetime, timezone

from fastapi.testclient import TestClient


def test_delete_thought_endpoints(tmp_path):
    os.environ["ECHOMEM_STORAGE_PROFILES"] = str(tmp_path)
    from server.config import reload_config

    reload_config()

    from server.app import app
    from server.storage import Profile

    profile = Profile.new()
    profile_id = profile.id

    now = datetime.now(timezone.utc)
    with profile.write_to_db() as dbh:
        note_id = uuid.uuid4().hex
        dbh.upsert_note(note_id, now, None)
        t1, t2, t3 = uuid.uuid4().hex, uuid.uuid4().hex, uuid.uuid4().hex
        for tid in (t1, t2, t3):
            dbh.conn.execute(
                """
                INSERT INTO thoughts(id, created_at, note_id, thought, title, is_todo, due_date, completed_at, tags, last_updated)
                VALUES(?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """,
                (tid, now.isoformat(), note_id, "hello", None, 0, None, None, "", now.isoformat()),
            )

    client = TestClient(app)

    r = client.request(
        "DELETE",
        f"/profiles/{profile_id}/thoughts",
        json={"ids": [t1]},
    )
    assert r.status_code == 200
    assert r.json()["deleted"] == 1

    r = client.request(
        "DELETE",
        f"/profiles/{profile_id}/thoughts",
        json={"ids": [t2, t3]},
    )
    assert r.status_code == 200
    assert r.json()["deleted"] == 2

    with profile.read_from_db() as dbh:
        thoughts, total = dbh.list_thoughts(limit=100, offset=0)
        assert total == 0

