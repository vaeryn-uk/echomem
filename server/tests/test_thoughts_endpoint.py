import datetime
from importlib import reload

from fastapi.testclient import TestClient


def _get_client(tmp_path, monkeypatch):
    monkeypatch.setenv("NOMEM_STORAGE_PROFILES", str(tmp_path / "profiles"))
    import server.config as config
    reload(config)
    import server.storage.storage as storage
    reload(storage)
    import server.app as app_module
    reload(app_module)
    return TestClient(app_module.app), storage, app_module


def test_list_thoughts_filters_and_ordering(tmp_path, monkeypatch):
    client, storage, app_module = _get_client(tmp_path, monkeypatch)

    # create profile
    resp = client.post("/profiles", json={"username": "tester"}, auth=("u", "p"))
    assert resp.status_code == 201
    profile_id = resp.json()["id"]

    prof = storage.Profile(profile_id)
    from server.daemon.thought_extraction import ThoughtList, ThoughtModel

    with prof.write_to_db() as dbh:
        now = datetime.datetime.now(datetime.UTC)
        dbh.upsert_note("n1", now, None)
        dbh.upsert_note("n2", now, None)
        dbh.upsert_thoughts(
            ThoughtList(
                thoughts=[
                    ThoughtModel(
                        thought="Buy milk",
                        todo=True,
                        dueDate=datetime.datetime(2024, 1, 1, tzinfo=datetime.UTC),
                        tags=["home"],
                    ),
                    ThoughtModel(
                        thought="Watch movie",
                        todo=False,
                        dueDate=None,
                        tags=["home", "fun"],
                    ),
                ]
            ),
            "n1",
        )
        dbh.upsert_thoughts(
            ThoughtList(
                thoughts=[
                    ThoughtModel(
                        thought="Finish report",
                        todo=True,
                        dueDate=datetime.datetime(2023, 12, 1, tzinfo=datetime.UTC),
                        tags=["work", "urgent"],
                    )
                ]
            ),
            "n2",
        )

    # only todos
    r = client.get(
        f"/profiles/{profile_id}/thoughts",
        params={"todos": "true"},
        auth=("u", "p"),
    )
    assert r.status_code == 200
    todos = r.json()["thoughts"]
    assert len(todos) == 2
    assert all(t["is_todo"] for t in todos)

    # due before filter
    due_before = datetime.datetime(2023, 12, 15, tzinfo=datetime.UTC).isoformat()
    r = client.get(
        f"/profiles/{profile_id}/thoughts",
        params={"todos": "true", "due_before": due_before},
        auth=("u", "p"),
    )
    due_filtered = r.json()["thoughts"]
    assert len(due_filtered) == 1
    assert due_filtered[0]["thought"] == "Finish report"

    # tag filter
    r = client.get(
        f"/profiles/{profile_id}/thoughts",
        params={"tags": "work"},
        auth=("u", "p"),
    )
    tag_filtered = r.json()["thoughts"]
    assert len(tag_filtered) == 1
    assert tag_filtered[0]["thought"] == "Finish report"

    # order by due date
    r = client.get(
        f"/profiles/{profile_id}/thoughts",
        params={"order": "dueDate"},
        auth=("u", "p"),
    )
    ordered = r.json()["thoughts"]
    assert len(ordered) == 2
    assert ordered[0]["thought"] == "Finish report"
    assert ordered[1]["thought"] == "Buy milk"
