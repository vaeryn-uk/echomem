#!/usr/bin/env python3
"""HTTP API server for nomem."""

from __future__ import annotations

import atexit
from datetime import UTC, datetime
import json
import logging
import socket
import subprocess
from subprocess import Popen
import time
from typing import Any

from fastapi import Depends, FastAPI, HTTPException, Request
from fastapi.security import HTTPBasic, HTTPBasicCredentials

from server.network import MDNSService
from server.storage.storage import (
    KnownFile,
    Profile,
)

from .config import (
    DAEMON_HOST,
    DAEMON_PORT,
    SERVER_DAEMON_TIMEOUT,
    SERVER_HOST,
    SERVER_MDNS_HOST,
    SERVER_PORT,
    arg_parser,
    resolved_dict,
)
from .daemon.job import Job, JobCmd
from .logging import init_logging

app = FastAPI()
security = HTTPBasic()

_daemon_proc: Popen | None = None
_mdns: MDNSService | None = None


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
    _daemon_proc = subprocess.Popen(["nomem-daemon"])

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


def _init_mdns() -> None:
    global _mdns

    host = SERVER_MDNS_HOST.get()
    if not host:
        return

    _mdns = MDNSService(host, SERVER_PORT.get())
    _mdns.start()


def _cleanup_daemon() -> None:
    if not _daemon_proc:
        return

    # note: cannot use logging here as too late in the stack.
    if _daemon_proc.poll() is None:  # still running
        _daemon_proc.terminate()  # send SIGTERM
        try:
            _daemon_proc.wait(timeout=5)
        except subprocess.TimeoutExpired:
            _daemon_proc.kill()  # force kill if needed


# TODO: Register this before uvicorn shutdown or somewhere early?
atexit.register(_cleanup_daemon)


def _cleanup_mdns() -> None:
    if _mdns:
        _mdns.stop()


atexit.register(_cleanup_mdns)


def _send_daemon(job: Job) -> None:
    _ensure_daemon()

    try:
        with socket.create_connection(
            (DAEMON_HOST.get(), DAEMON_PORT.get()),
            timeout=SERVER_DAEMON_TIMEOUT.get(),
        ) as sock:
            sock.sendall(json.dumps(job.to_json_dict()).encode("utf-8"))
    except OSError:
        logging.exception("failed to send message to daemon")


def _auth(_: HTTPBasicCredentials = Depends(security)) -> bool:
    # Placeholder: accept any credentials
    return True


@app.get("/status")
def status() -> dict:
    return {
        "status": "todo",
    }


@app.get("/config", dependencies=[Depends(_auth)])
def get_config() -> dict[str, dict[str, object]]:
    return resolved_dict()


@app.post("/profiles", status_code=201, dependencies=[Depends(_auth)])
async def create_profile(data: dict[str, str]) -> dict[str, str]:
    username = data.get("username")
    if not username:
        raise HTTPException(400, "username required")
    profile = Profile.new()

    prof_data = {
        "id": profile.id,
        "username": username,
        "created": datetime.now(UTC).isoformat(),
    }

    profile.update_meta(prof_data)

    return prof_data


@app.get("/profiles/{profile_id}", dependencies=[Depends(_auth)])
def get_profile(profile_id: str) -> dict[str, str]:
    return Profile(profile_id).get_meta()


@app.post(
    "/profiles/{profile_id}/notes/{note_id}",
    status_code=201,
    dependencies=[Depends(_auth)],
)
async def create_note(
    profile_id: str, note_id: str, request: Request
) -> dict[str, object]:
    try:
        profile = Profile(profile_id)
    except FileNotFoundError:
        raise HTTPException(404, "profile not found")
    note = profile.note(note_id)

    content_type = request.headers.get("content-type", "").split(";")[0].strip()

    meta: dict[str, Any] = {
        "id": note_id,
        "createdAt": datetime.now(UTC).isoformat(),
        "profileId": profile_id,
    }

    with note.init_storage():
        if content_type == "text/plain":  # Read the body as text
            text_data = await request.body()
            text_data = text_data.decode("utf-8")

            meta["contentType"] = "text/plain"
            meta["size"] = len(text_data.encode("utf-8"))
            meta["wordCount"] = len(text_data.split())

            with note.write_file(KnownFile.RAW_TEXT) as f:
                f.write(text_data)

        elif content_type == "audio/mp4":
            # Read the body as binary — this works for chunked transfer as well
            with note.write_file(KnownFile.AUDIO) as f:
                async for chunk in request.stream():
                    f.write(chunk)

            size = note.file_path(KnownFile.AUDIO).stat().st_size

            meta["size"] = size
            meta["contentType"] = "audio/mp4"
            meta["wordCount"] = None

            _send_daemon(Job.new(JobCmd.Transcribe, profile_id, note_id))

    note.update_meta(meta)

    return meta


@app.get("/profiles/{profile_id}/notes", dependencies=[Depends(_auth)])
def list_notes(profile_id: str, limit: int = 100, offset: int = 0) -> dict[str, object]:
    profile = Profile(profile_id)
    notes = profile.list_notes(limit=limit, offset=offset)
    return {"notes": notes}


@app.get("/profiles/{profile_id}/notes/{note_id}", dependencies=[Depends(_auth)])
def get_note(profile_id: str, note_id: str) -> dict[str, object]:
    note = Profile(profile_id).note(note_id, create_if_not_exists=False)
    meta = note.get_meta()

    if "jobs" in meta:
        for job in meta["jobs"].values():
            if "args" in job:
                del job["args"]
            if "profile" in job:
                del job["profile"]
            if "note" in job:
                del job["note"]

    with note.get_text() as fh:
        return {"meta": meta, "data": fh.read()}


def main() -> None:
    import uvicorn

    _ = arg_parser().parse_args()  # Just validating.

    init_logging("server")

    _ensure_daemon()
    _init_mdns()

    uvicorn.run(app, host=SERVER_HOST.get(), port=SERVER_PORT.get(), log_config=None)
