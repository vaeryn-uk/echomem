#!/usr/bin/env python3
"""HTTP API server for echmem."""

from __future__ import annotations

import atexit
from argparse import ArgumentParser
from datetime import UTC, datetime
import logging
import os
from random import choices
import string
from typing import Any, Optional, Tuple
import uuid

from fastapi import Depends, FastAPI, HTTPException, Query, Request
from fastapi.responses import Response
from fastapi.security import HTTPBasic
from pydantic import BaseModel
from scripts.regsetup import description

import server.network
from server.network import MDNSService
from server.network.security import (
    CA_CERT_FILE,
    ca_fingerprint,
    generate_server_cert,
    init_ca,
)
from server.storage.storage import (
    KnownFile,
    Profile,
    all_profiles,
)

from .config import (
    DISABLE_OLLAMA_AUTOSTART,
    SERVER_CA_EXPIRY_DAYS,
    SERVER_DAEMON_TIMEOUT,
    SERVER_HOST,
    SERVER_ID,
    SERVER_NAME,
    SERVER_NO_HTTPS,
    SERVER_NO_MDNS,
    SERVER_PORT,
    arg_parser,
    reload_config,
    resolved_dict,
    write_to_file, dump_config, init_config,
)
from .daemon import ensure_daemon, send_to_daemon
from .daemon.job import Job, JobCmd
from .logging import init_logging
from .pagination import paginate
from .user_io import display_info, prompt_for_input

app = FastAPI()
security = HTTPBasic()

_mdns: MDNSService | None = None

def _init_mdns() -> None:
    if SERVER_NO_MDNS.get():
        logging.info("MDNS is disabled. Server will not be found on the local network.")
        return

    global _mdns

    host = f"{SERVER_NAME.get()}.echomem"
    if not host:
        return

    _mdns = MDNSService(host, SERVER_PORT.get())
    _mdns.start()


def _cleanup_mdns() -> None:
    if _mdns:
        _mdns.stop()


atexit.register(_cleanup_mdns)


def _auth() -> bool:
    # Placeholder: accept any/no credentials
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

def existing_profile(profile_id: str) -> Profile:
    try:
        return Profile(profile_id, create_if_not_exists=False)
    except FileNotFoundError:
        raise HTTPException(status_code=404, detail="profile not found")


@app.get("/config", dependencies=[Depends(_auth)])
def get_config() -> dict[str, dict[str, object]]:
    return resolved_dict()


@app.get("/ca.pem")
def get_ca_cert(request: Request) -> Response:
    if not CA_CERT_FILE.exists():
        raise HTTPException(status_code=404, detail="ca not available")

    request_fp = request.query_params.get("existing", "")
    if request_fp != ca_fingerprint():
        details = server.network.security.generate_ca_code(SERVER_ID.get())

        if request_fp:
            logging.info(f"A certificate request has been made with an fingerprint mismatch. Request: {request_fp}, Server: {ca_fingerprint()}")

        display_info(
            f"EchoMem security",
            f"A client has requested new certificate details{os.linesep}{os.linesep}Verification code: {details['code']}"
        )

        headers = {
            "X-CA-Nonce": details.get('nonce'),
            "X-CA-Fingerprint": details['fp_hex'],
        }
    else:
        headers = None

    return Response(CA_CERT_FILE.read_bytes(), media_type="application/x-pem-file", headers=headers)


@app.post("/profiles", status_code=201, dependencies=[Depends(_auth)])
async def create_profile(data: dict[str, str]) -> dict[str, str]:
    name = data.get("name")
    if not name:
        raise HTTPException(400, "profile name required")
    profile = Profile.new()

    prof_data = {
        "id": profile.id,
        "name": name,
        "created": datetime.now(UTC).isoformat(),
    }

    profile.update_meta(prof_data)

    return prof_data

@app.get("/profiles", dependencies=[Depends(_auth)])
def get_profiles(limit: int = 100, offset: int = 0) -> dict[str, object]:
    profs = [x.get_meta() for x in all_profiles()]
    return paginate(profs, limit=limit, offset=offset, total=len(profs))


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
        else:
            raise HTTPException(
                status_code=400,
                detail=f"Unsupported content type: {content_type}",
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
    updated_after: datetime | None = Query(default=None, alias="updatedAfter"),
    include_deleted: bool = Query(default=False, alias="includeDeleted"),
) -> dict[str, object]:
    profile = existing_profile(profile_id)
    thoughts, total = profile.list_thoughts(
        limit=limit,
        offset=offset,
        todos=todos,
        due_before=due_before,
        tags=tags,
        order=order,
        updated_after=updated_after,
        include_deleted=include_deleted,
    )
    return paginate(thoughts, limit=limit, offset=offset, total=total)


class ThoughtDeleteRequest(BaseModel):
    ids: list[str]


@app.delete("/profiles/{profile_id}/thoughts", dependencies=[Depends(_auth)])
def delete_thoughts(profile_id: str, body: ThoughtDeleteRequest) -> dict[str, int]:
    profile = existing_profile(profile_id)
    count = profile.delete_thoughts(body.ids)

    if count == 0:
        raise HTTPException(status_code=404, detail="no thoughts found")

    return {"deleted": count}


@app.get("/profiles/{profile_id}/notes/{note_id}/thoughts", dependencies=[Depends(_auth)])
def list_thoughts(
    profile_id: str,
    note_id: str,
    limit: int = 100,
    offset: int = 0,
) -> dict[str, object]:
    profile = existing_profile(profile_id)
    note_id = validate_uuid(note_id)
    thoughts, total = profile.list_thoughts(
        limit=limit,
        offset=offset,
        note_id=note_id,
    )
    try:
        note = profile.note(note_id, create_if_not_exists=False)
    except FileNotFoundError:
        raise HTTPException(status_code=404, detail="note not found")

    ensure_daemon(SERVER_DAEMON_TIMEOUT.get())

    jobs = note.get_meta().get("jobs", {})

    if any([job.get("state") == "failed" for job in jobs.values()]):
        note_status = "failed"
    elif jobs.get(JobCmd.ExtractThoughts.value, {}).get("state", "") == "done":
        note_status = "complete"
    else:
        note_status = "processing"

    return {
        **{"status": note_status},
        **paginate(thoughts, limit=limit, offset=offset, total=total),
    }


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
    if SERVER_NO_HTTPS.get():
        logging.info("HTTPS is disabled. Server will not be available over HTTPS.")
        return None, None

    cn = f"{SERVER_NAME.get()}.echomem.local"

    init_ca(cn, SERVER_ID.get(), SERVER_CA_EXPIRY_DAYS.get())

    hostnames = [
        SERVER_HOST.get(),
        server.network.get_lan_ip(),
        cn,
    ]

    return generate_server_cert(hostnames)

def _init_server_identity():
    if not SERVER_NAME.get():
        name = prompt_for_input(
            "Enter a name for this EchoMem server (e.g., 'myhome')",
        )

        if name:
           logging.info("Server name provided by user: " + name)
        else:
            name = "".join(choices(string.ascii_lowercase + string.digits, k=10))
            logging.info("No name provided by user. Automatically generated name for server: " + name)

        write_to_file(SERVER_NAME, name)
        logging.info("Saving server name to config file")


    if not SERVER_ID.get():
        server_id = str(uuid.uuid4())
        logging.info(f"Generated new server ID: {server_id}")
        logging.info("Saving server ID to config file")
        write_to_file(SERVER_ID, server_id)

    reload_config()

    logging.info(f"Running server {SERVER_NAME.get()} ({SERVER_ID.get()})")

def server_arg_parser() -> ArgumentParser:
    parser = arg_parser(add_help=True, prog="echomem", description="EchoMem server: transcribe & record notes")

    sub = parser.add_subparsers(dest="command")
    sub.add_parser("config", help="Print the currently-resolved ")
    sub.add_parser("init", help="Initialize an echomem server in the current directory")
    sub.add_parser("start", help="Start the echomem server from the current directory (default command)")

    return parser

def main() -> None:
    args = server_arg_parser().parse_args()

    if args.command == "config":
        dump_config()
        return
    elif args.command == "init":
        init_config()
        return
    # Go on to start server (default command).

    init_logging("server")

    if not DISABLE_OLLAMA_AUTOSTART.get():
        from .ollama import ensure_ollama
        logging.info("Ollama autostart requested. Checking if Ollama is installed and running. This may take a moment.")
        ensure_ollama()
        logging.info("Ollama autostart completed successfully.")

    _init_server_identity()

    import uvicorn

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
