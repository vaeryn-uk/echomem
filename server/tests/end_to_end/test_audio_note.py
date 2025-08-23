import time
from uuid import uuid4

import requests

from server.tests import utils


@utils.require_local_ollama
def test_audio_note_end_to_end(echomem_server, sample_audio, test_timeout):
    base_url = echomem_server
    auth = ("user", "pass")

    # create profile
    r = requests.post(f"{base_url}/profiles", json={"name": "test"}, auth=auth)
    r.raise_for_status()
    profile_id = r.json()["id"]

    note_id = str(uuid4())
    r = requests.post(
        f"{base_url}/profiles/{profile_id}/notes/{note_id}",
        data=sample_audio,
        headers={"Content-Type": "audio/mp4"},
        auth=auth,
    )
    r.raise_for_status()

    # wait for background processing to complete
    deadline = time.time() + test_timeout
    while time.time() < deadline:
        note_resp = requests.get(
            f"{base_url}/profiles/{profile_id}/notes/{note_id}", auth=auth
        )
        note_resp.raise_for_status()
        data = note_resp.json()
        jobs = data["meta"].get("jobs", {})

        t_state = jobs.get("transcribe", {}).get("state")
        e_state = jobs.get("extract-thoughts", {}).get("state")

        assert t_state != "failed", "transcription failed"
        assert e_state != "failed", "thought extraction failed"

        if t_state == "done" and e_state == "done" and data.get("data"):
            break
        time.sleep(1)
    else:
        raise AssertionError("processing did not complete in time")

    # ensure note shows up in listing
    list_resp = requests.get(f"{base_url}/profiles/{profile_id}/notes", auth=auth)
    list_resp.raise_for_status()
    notes = list_resp.json().get("data", [])
    assert any(n["id"] == note_id for n in notes)

    # ensure at least one todo exists for the profile now
    thoughts_resp = requests.get(
        f"{base_url}/profiles/{profile_id}/thoughts?todos=1", auth=auth
    )
    thoughts_resp.raise_for_status()
    thoughts = thoughts_resp.json().get("data", [])
    assert len(thoughts) > 0, "no todos were extracted"
    assert all(t.get("profile_id") == profile_id for t in thoughts)

    # ensure at least one non-todo thought exists for the profile now
    thoughts_resp = requests.get(
        f"{base_url}/profiles/{profile_id}/thoughts?todos=0", auth=auth
    )
    thoughts_resp.raise_for_status()
    thoughts = thoughts_resp.json().get("data", [])
    assert len(thoughts) > 0, "no non-todo thoughts were extracted"
    assert all(t.get("profile_id") == profile_id for t in thoughts)
