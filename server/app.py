#!/usr/bin/env python3
"""HTTP API server for nomem."""

from __future__ import annotations

import atexit
from datetime import datetime, timezone
import json
import logging
import socket
import subprocess
import sys
import time
from subprocess import Popen
from typing import Dict, Optional

from fastapi import Depends, FastAPI, HTTPException, Request
from fastapi.security import HTTPBasic, HTTPBasicCredentials

from .config import (
    DAEMON_HOST,
    DAEMON_PORT,
    SERVER_DAEMON_TIMEOUT,
    SERVER_HOST,
    SERVER_PORT,
    resolved_dict,
    arg_parser,
)
from .logging import init_logging
from .storage import (
    generate_profile_id,
    lock_profile,
    profile_dir,
    read_json,
    write_json,
    Note,
)

app = FastAPI()
security = HTTPBasic()

_daemon_proc : Optional[Popen] = None

def _ensure_daemon() -> None:
    global _daemon_proc

    try:
        with socket.create_connection(
            (DAEMON_HOST.get(), DAEMON_PORT.get()), timeout=SERVER_DAEMON_TIMEOUT.get()
        ):
            return
    except OSError:
        pass

    # spawn daemon in same working directory
    _daemon_proc = subprocess.Popen([sys.executable, "-m", "server.daemon"])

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


def _cleanup_daemon():
    if not _daemon_proc:
        return

    # note: cannot use logging here as too late in the stack.
    if _daemon_proc.poll() is None:  # still running
        print(f"server attempting to shutdown daemon (pid: {str(_daemon_proc.pid)}) cleanly")
        _daemon_proc.terminate()     # send SIGTERM
        try:
            _daemon_proc.wait(timeout=5)
        except subprocess.TimeoutExpired:
            print("server attempting to force daemon shutdown")
            _daemon_proc.kill()      # force kill if needed
        print("daemon shutdown")


# TODO: Register this before uvicorn shutdown or somewhere early?
atexit.register(_cleanup_daemon)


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

    content_type = request.headers.get("content-type", "").split(";")[0].strip()

    note = Note(profile_id, note_id)
    with note.init_storage() as n_dir:
        if content_type == "text/plain":        # Read the body as text
            text_data = await request.body()
            text_data = text_data.decode("utf-8")
            meta = {
                "id": note_id,
                "profileId": profile_id,
                "contentType": "text/plain",
                "rawType": "text",
                "text": text_data,
                "size": len(text_data.encode("utf-8")),
                "wordCount": len(text_data.split()),
                "transcriptionState": "done",
            }
            (n_dir / "data.txt").write_text(text_data, encoding="utf-8")

        elif content_type == "audio/mp4" :
            # Read the body as binary — this works for chunked transfer as well
            audio_path = n_dir / "data.mp4"
            with audio_path.open("wb") as f:
                async for chunk in request.stream():
                    f.write(chunk)

            size = audio_path.stat().st_size
            meta = {
                "id": note_id,
                "profileId": profile_id,
                "contentType": "audio/mp4",
                "rawType": "audio",
                "text": "",
                "size": size,
                "wordCount": 0,
                "transcriptionState": "pending",
            }

    note.update_meta(meta)

    if meta["transcriptionState"] == "pending":
        _send_daemon(
            {"cmd": "transcribe", "profile_id": profile_id, "note_id": note_id}
        )

    return meta


@app.get("/profiles/{profile_id}/notes/{note_id}", dependencies=[Depends(_auth)])
def get_note(profile_id: str, note_id: str) -> Dict[str, object]:
    note = Note(profile_id, note_id, create_if_not_exists=False)
    meta = note.get_meta()
    data_txt = note.dir / "data.txt"
    data = (
        data_txt.read_text(encoding="utf-8") if data_txt.exists() else meta.get("text", "")
    )
    return {"meta": meta, "data": data}


def main() -> None:
    import uvicorn

    _ = arg_parser().parse_args() # Just validating.

    init_logging("server")

    _ensure_daemon()

    uvicorn.run(app, host=SERVER_HOST.get(), port=SERVER_PORT.get(), log_config=None)

