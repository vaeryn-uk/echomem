#!/usr/bin/env python3
"""Background daemon responsible for processing jobs like transcription."""

from __future__ import annotations

import json
import queue
import socket
import threading
from typing import Dict

from .config import DAEMON_HOST, DAEMON_PORT
from .logging import init_logging
from .storage import lock_profile, note_dir, read_json, write_json

_jobs: "queue.Queue[Dict[str, str]]" = queue.Queue()
_running = threading.Event()


def _receiver() -> None:
    """Accept JSON commands over a TCP socket and enqueue them."""
    with socket.socket(socket.AF_INET, socket.SOCK_STREAM) as srv:
        srv.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
        srv.bind((DAEMON_HOST.get(), DAEMON_PORT.get()))
        srv.listen()
        srv.settimeout(1.0)
        while _running.is_set():
            try:
                conn, _ = srv.accept()
            except socket.timeout:
                continue
            with conn:
                data = b""
                while True:
                    chunk = conn.recv(4096)
                    if not chunk:
                        break
                    data += chunk
                if not data:
                    continue
                try:
                    msg = json.loads(data.decode("utf-8"))
                    _jobs.put(msg)
                except json.JSONDecodeError:
                    continue


def _transcribe(profile_id: str, note_id: str) -> None:
    """Pretend to transcribe the audio note and store the text."""
    n_dir = note_dir(profile_id, note_id)
    meta_path = n_dir / "meta.json"
    audio_path = n_dir / "data.wav"
    if not meta_path.exists() or not audio_path.exists():
        return

    # Dummy transcription; real implementation would call a model.
    transcription = "transcribed audio"

    with lock_profile(profile_id):
        meta = read_json(meta_path)
        meta["text"] = transcription
        meta["wordCount"] = len(transcription.split())
        meta["transcriptionState"] = "complete"
        (n_dir / "data.txt").write_text(transcription, encoding="utf-8")
        write_json(meta_path, meta)


def _worker() -> None:
    while _running.is_set():
        try:
            job = _jobs.get(timeout=1.0)
        except queue.Empty:
            continue
        if job.get("cmd") == "transcribe":
            _transcribe(job.get("profile_id", ""), job.get("note_id", ""))


def main() -> None:
    _running.set()
    recv_thread = threading.Thread(target=_receiver, daemon=True)
    recv_thread.start()
    try:
        _worker()
    except KeyboardInterrupt:
        pass
    finally:
        _running.clear()
        recv_thread.join()


if __name__ == "__main__":
    init_logging("daemon")
    main()
