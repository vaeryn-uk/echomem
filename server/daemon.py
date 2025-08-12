#!/usr/bin/env python3
"""Background daemon responsible for processing jobs like transcription."""

from __future__ import annotations

import json
import logging
import os
import queue
import socket
import threading
import time
from typing import Dict

from .common import TranscriptionState
from .config import DAEMON_HOST, DAEMON_PORT
from .logging import init_logging
from .storage import lock_profile, note_dir, read_json, write_json, lock_note, note_meta_path, update_note_meta
from .transcribe import transcribe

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


def _do_transcription(profile_id: str, note_id: str) -> None:
    """Pretend to transcribe the audio note and store the text."""
    n_dir = note_dir(profile_id, note_id)
    audio_path = note_dir(profile_id, note_id) / "data.mp4"

    if not audio_path.exists():
        raise FileNotFoundError(f"data.mp4 not found in {n_dir}")

    update_note_meta(profile_id, note_id, {"transcriptionState": TranscriptionState.IN_PROGRESS})

    try:
        transcription = transcribe(audio_path)
    except:
        update_note_meta(profile_id, note_id, {"transcriptionState": TranscriptionState.FAILED})
        raise

    update_note_meta(profile_id, note_id, {
        "transcriptionState": TranscriptionState.DONE,
        "wordCount": len(transcription.split()),
    })

    # TODO: note locking not atomic.
    with lock_note(profile_id, note_id, must_exist=True):
        with (n_dir / "data.txt").open("w", encoding="utf-8") as fh:
            fh.write(transcription)


def _worker() -> None:
    processed_count = 0
    last_log_time = time.perf_counter()

    while _running.is_set():
        try:
            job = _jobs.get(timeout=1.0)
        except queue.Empty:
            pass
        else:
            logging.info(f"processing job: {job}")
            start = time.perf_counter()

            try:
                if job.get("cmd") == "transcribe":
                    _do_transcription(job.get("profile_id", ""), job.get("note_id", ""))
                else:
                    logging.warning(f"ignoring unknown job cmd `{job.get('cmd')}`")
                    continue
            except Exception:
                logging.exception(f"exception whilst processing job {job}")

            logging.info(f"completed job in {time.perf_counter() - start:.4f}s: {job}")

            processed_count += 1

        # Check every loop iteration whether at least 5 seconds have passed
        now = time.perf_counter()
        if now - last_log_time >= 5.0:
            logging.info(f"{processed_count} jobs processed since last log")
            processed_count = 0
            last_log_time = now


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
