#!/usr/bin/env python3
"""HTTP API server for nomem."""

from __future__ import annotations

import atexit
import ctypes
import os
import threading
from datetime import UTC, datetime
import logging
from typing import Any, Optional, Tuple
import uuid

from fastapi import Depends, FastAPI, HTTPException, Query, Request
from fastapi.responses import Response
from fastapi.security import HTTPBasic, HTTPBasicCredentials

import server.network
from server.network import MDNSService
from server.storage.storage import (
    KnownFile,
    Profile,
)

from .config import (
    SERVER_CA_COMMON_NAME,
    SERVER_DAEMON_TIMEOUT,
    SERVER_HOST,
    SERVER_MDNS_HOST,
    SERVER_PORT,
    arg_parser,
    resolved_dict, SERVER_CA_REQUEST_WINDOWS_DIALOG,
)
from .daemon import ensure_daemon, send_to_daemon
from .daemon.job import Job, JobCmd
from .logging import init_logging
from .pagination import paginate
from server.network.security import CA_CERT_FILE, ensure_ca, generate_server_cert

app = FastAPI()
security = HTTPBasic()

_mdns: MDNSService | None = None


def _init_mdns() -> None:
    global _mdns

    host = SERVER_MDNS_HOST.get()
    if not host:
        return

    _mdns = MDNSService(host, SERVER_PORT.get())
    _mdns.start()


def _cleanup_mdns() -> None:
    if _mdns:
        _mdns.stop()


atexit.register(_cleanup_mdns)


def _auth(_: HTTPBasicCredentials = Depends(security)) -> bool:
    # Placeholder: accept any credentials
    return True


@app.get("/status")
def status() -> dict:
    return {
        "status": "todo",
    }


def validate_uuid(uuid_str: str) -> str:
    try:
        u = uuid.UUID(uuid_str, version=4)
    except ValueError:
        raise HTTPException(status_code=400, detail="invalid note id")

    return str(u)


@app.get("/config", dependencies=[Depends(_auth)])
def get_config() -> dict[str, dict[str, object]]:
    return resolved_dict()


@app.get("/ca.pem")
def get_ca_cert(request: Request) -> Response:
    if not CA_CERT_FILE.exists():
        raise HTTPException(status_code=404, detail="ca not available")

    if request.query_params.get("request_code", "").lower() in ["1", "true"]:
        details = server.network.security.generate_ca_code()

        if SERVER_CA_REQUEST_WINDOWS_DIALOG.get():
            def _show_code_dialog():
                msg = f"A client has requested certificate details{os.linesep}{os.linesep}Verification code: {details['code']}"
                ctypes.windll.user32.MessageBoxW(None, msg, 'nomem security', 0)

            t = threading.Thread(target=_show_code_dialog, daemon=True)
            t.start()

        logging.warning(f"Client requested CA details. Verification code: {details['code']}")

        headers = {
            "X-CA-Nonce": details.get('nonce'),
            "X-CA-Timestamp": details['ts'],
            "X-CA-Fingerprint": details['fp_hex'],
        }
    else:
        headers = None

    return Response(CA_CERT_FILE.read_bytes(), media_type="application/x-pem-file", headers=headers)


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
    profile_id: str, request: Request, note_id: str
) -> dict[str, object]:
    note_id = validate_uuid(note_id)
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
            raw = await request.body()
            if not raw:  # empty request body
                raise HTTPException(status_code=400, detail="Empty text body")
            text_data = raw.decode("utf-8")

            meta["contentType"] = "text/plain"
            meta["size"] = len(text_data.encode("utf-8"))
            meta["wordCount"] = len(text_data.split())

            with note.write_file(KnownFile.RAW_TEXT) as f:
                f.write(text_data)

            send_to_daemon(
                Job.new(JobCmd.ExtractThoughts, profile_id, note_id),
                SERVER_DAEMON_TIMEOUT.get(),
            )

        elif content_type == "audio/mp4":
            wrote = 0
            # Read the body as binary — this works for chunked transfer as well
            with note.write_file(KnownFile.AUDIO) as f:
                async for chunk in request.stream():
                    wrote += len(chunk)
                    f.write(chunk)

            if wrote == 0:
                raise HTTPException(status_code=400, detail="Empty audio body")

            size = note.file_path(KnownFile.AUDIO).stat().st_size

            meta["size"] = size
            meta["contentType"] = "audio/mp4"
            meta["wordCount"] = None

            send_to_daemon(
                Job.new(JobCmd.Transcribe, profile_id, note_id),
                SERVER_DAEMON_TIMEOUT.get(),
            )

    note.update_meta(meta)

    return meta


@app.get("/profiles/{profile_id}/notes", dependencies=[Depends(_auth)])
def list_notes(profile_id: str, limit: int = 100, offset: int = 0) -> dict[str, object]:
    profile = Profile(profile_id)
    notes, total = profile.list_notes(limit=limit, offset=offset)
    return paginate(notes, limit=limit, offset=offset, total=total)


@app.get("/profiles/{profile_id}/thoughts", dependencies=[Depends(_auth)])
def list_thoughts(
    profile_id: str,
    limit: int = 100,
    offset: int = 0,
    todos: Optional[bool] = Query(default=None),
    due_before: datetime | None = None,
    tags: list[str] | None = Query(default=None),
    order: str = "createdDate",
) -> dict[str, object]:
    profile = Profile(profile_id)
    thoughts, total = profile.list_thoughts(
        limit=limit,
        offset=offset,
        todos=todos,
        due_before=due_before,
        tags=tags,
        order=order,
    )
    return paginate(thoughts, limit=limit, offset=offset, total=total)


@app.get("/profiles/{profile_id}/notes/{note_id}", dependencies=[Depends(_auth)])
def get_note(profile_id: str, note_id: str) -> dict[str, object]:
    note_id = validate_uuid(note_id)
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

    result = {"meta": meta}

    try:
        with note.get_text() as fh:
            result["data"] = fh.read()
    except FileNotFoundError:
        logging.info(f"note {note_id} has no text")
        pass

    return result


def _init_https() -> Tuple[Optional[str], Optional[str]]:
    cn = SERVER_CA_COMMON_NAME.get()
    if cn:
        ensure_ca(cn)
        hostnames = [SERVER_HOST.get()]
        mdns_host = SERVER_MDNS_HOST.get()

        hostnames.append(server.network.get_lan_ip())

        if mdns_host:
            hostnames.append(f"{mdns_host}.local")

        return generate_server_cert(hostnames)
    else:
        logging.info("no CA common name configured, running without HTTPS")

    return None, None


def main() -> None:
    import uvicorn

    _ = arg_parser().parse_args()  # Just validating.

    init_logging("server")

    ensure_daemon(SERVER_DAEMON_TIMEOUT.get())
    _init_mdns()
    (cert_file, key_file) = _init_https()

    uvicorn.run(
        app,
        host=SERVER_HOST.get(),
        port=SERVER_PORT.get(),
        log_config=None,
        ssl_certfile=cert_file,
        ssl_keyfile=key_file,
    )
