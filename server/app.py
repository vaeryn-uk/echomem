#!/usr/bin/env python3
"""HTTP API server for nomem."""

from __future__ import annotations

from datetime import datetime, timezone
import json
import logging
import socket
import subprocess
import sys
import time
from typing import Dict

from fastapi import Depends, FastAPI, HTTPException, Request
from fastapi.security import HTTPBasic, HTTPBasicCredentials

from .config import (
    DAEMON_HOST,
    DAEMON_PORT,
    SERVER_DAEMON_TIMEOUT,
    SERVER_HOST,
    SERVER_PORT,
    resolved_dict,
)
from .logging import init_logging
from .storage import (
    generate_profile_id,
    init_note_storage,
    lock_profile,
    note_dir,
    profile_dir,
    read_json,
    write_json,
)

app = FastAPI()
security = HTTPBasic()


def _ensure_daemon() -> None:
    try:
        with socket.create_connection(
            (DAEMON_HOST.get(), DAEMON_PORT.get()), timeout=SERVER_DAEMON_TIMEOUT.get()
        ):
            return
    except OSError:
        pass
    # spawn daemon in same working directory
    subprocess.Popen([sys.executable, "-m", "server.daemon"])
    # wait a moment for daemon to come up
    for _ in range(10):
        try:
            with socket.create_connection(
                (DAEMON_HOST.get(), DAEMON_PORT.get()),
                timeout=SERVER_DAEMON_TIMEOUT.get(),
            ):
                return
        except OSError:
            time.sleep(0.5)


def _send_daemon(msg: Dict[str, str]) -> None:
    _ensure_daemon()

    try:
        with socket.create_connection(
            (DAEMON_HOST.get(), DAEMON_PORT.get()), timeout=SERVER_DAEMON_TIMEOUT.get()
        ) as sock:
            sock.sendall(json.dumps(msg).encode("utf-8"))
    except OSError:
        logging.exception("failed to send message to daemon")
        pass


def _auth(_: HTTPBasicCredentials = Depends(security)):
    # Placeholder: accept any credentials
    return True


_ensure_daemon()


@app.get("/config", dependencies=[Depends(_auth)])
def get_config() -> Dict[str, Dict[str, object]]:
    return resolved_dict()


@app.post("/profiles", status_code=201, dependencies=[Depends(_auth)])
async def create_profile(data: Dict[str, str]) -> Dict[str, str]:
    username = data.get("username")
    if not username:
        raise HTTPException(400, "username required")
    profile_id = generate_profile_id()
    prof = {
        "id": profile_id,
        "username": username,
        "created": datetime.now(timezone.utc).isoformat(),
    }
    p_dir = profile_dir(profile_id)
    with lock_profile(profile_id):
        write_json(p_dir / "profile.json", prof)
    return prof


@app.get("/profiles/{profile_id}", dependencies=[Depends(_auth)])
def get_profile(profile_id: str) -> Dict[str, str]:
    path = profile_dir(profile_id) / "profile.json"
    if not path.exists():
        raise HTTPException(404, "profile not found")
    return read_json(path)


@app.post(
    "/profiles/{profile_id}/notes/{note_id}",
    status_code=201,
    dependencies=[Depends(_auth)],
)
async def create_note(
    profile_id: str, note_id: str, request: Request
) -> Dict[str, object]:
    if not (profile_dir(profile_id) / "profile.json").exists():
        raise HTTPException(404, "profile not found")
    content_type = request.headers.get("content-type", "")
    raw = await request.body()

    with init_note_storage(profile_id, note_id) as n_dir:
        n_dir.mkdir(parents=True, exist_ok=True)
        if content_type.startswith("text/plain"):
            text = raw.decode("utf-8")
            size = len(raw)
            word_count = len(text.split())
            meta = {
                "id": note_id,
                "profileId": profile_id,
                "contentType": content_type,
                "rawType": "text",
                "text": text,
                "size": size,
                "wordCount": word_count,
                "transcriptionState": "not-applicable",
            }
            (n_dir / "raw.txt").write_text(text, encoding="utf-8")
            write_json(n_dir / "meta.json", meta)
        else:
            size = len(raw)
            (n_dir / "data.wav").write_bytes(raw)
            meta = {
                "id": note_id,
                "profileId": profile_id,
                "contentType": content_type,
                "rawType": "audio",
                "text": "",
                "size": size,
                "wordCount": 0,
                "transcriptionState": "pending",
            }
            write_json(n_dir / "meta.json", meta)

    if meta["transcriptionState"] == "pending":
        _send_daemon(
            {"cmd": "transcribe", "profile_id": profile_id, "note_id": note_id}
        )

    return meta


@app.get("/profiles/{profile_id}/notes/{note_id}", dependencies=[Depends(_auth)])
def get_note(profile_id: str, note_id: str) -> Dict[str, object]:
    meta_path = note_dir(profile_id, note_id) / "meta.json"
    if not meta_path.exists():
        raise HTTPException(404, "note not found")
    meta = read_json(meta_path)
    data_txt = note_dir(profile_id, note_id) / "data.txt"
    data = (
        data_txt.read_text(encoding="utf-8")
        if data_txt.exists()
        else meta.get("text", "")
    )
    return {"meta": meta, "data": data}


def main() -> None:
    import uvicorn

    init_logging("server")
    uvicorn.run(app, host=SERVER_HOST.get(), port=SERVER_PORT.get(), log_config=None)


if __name__ == "__main__":
    main()
