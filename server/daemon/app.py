#!/usr/bin/env python3
"""Background daemon responsible for processing jobs like transcription."""

from __future__ import annotations

import datetime
import logging
import queue
import socket
import threading
import time
import portalocker
import atexit
import sys

from server.config import (
    DAEMON_HOST,
    DAEMON_PORT,
    THOUGHT_EXTRACTION_LLM_MODEL,
    THOUGHT_EXTRACTION_LLM_URL,
    DAEMON_LOG_FREQUENCY,
)
from server.llm import ModelOptions
from server.logging import init_logging
from server.storage.storage import KnownFile, Note, Profile
from server import jobs_db

from .job import Job, JobCmd
from .thought_extraction import extract_thoughts
from .transcribe import transcribe

_jobs: queue.Queue[str] = queue.Queue()
_running = threading.Event()
_lock_file = None


def _receiver() -> None:
    """Accept job IDs over a TCP socket and enqueue them."""
    with socket.socket(socket.AF_INET, socket.SOCK_STREAM) as srv:
        srv.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
        srv.bind((DAEMON_HOST.get(), DAEMON_PORT.get()))
        srv.listen()
        srv.settimeout(1.0)
        while _running.is_set():
            try:
                conn, _ = srv.accept()
            except TimeoutError:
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
                job_id = data.decode("utf-8").strip()
                if job_id:
                    _jobs.put(job_id)


def _do_transcribe(note: Note) -> None:
    audio_path = note.file_path(KnownFile.AUDIO, verify_exists=True)

    transcription = transcribe(audio_path)

    if not transcription:
        raise RuntimeError(
            f"empty transcription received from LLM for (profile={note.profile.id}, note={note.note_id})"
        )

    with note.lock():
        note.update_meta(
            {
                "wordCount": len(transcription.split()),
            },
        )
        with note.write_file(KnownFile.TRANSCRIBED_TEXT) as fh:
            fh.write(transcription)


def _do_extract_thoughts(note: Note) -> None:
    now = datetime.datetime.now(datetime.UTC)
    with note.get_text() as fh:
        thought_list = extract_thoughts(
            fh.read(),
            ModelOptions(
                THOUGHT_EXTRACTION_LLM_URL.get(), THOUGHT_EXTRACTION_LLM_MODEL.get()
            ),
        )

        with note.profile.write_to_db() as conn:
            conn.upsert_thoughts(now, thought_list, note.note_id)


def _worker() -> None:
    success_count, fail_count = 0, 0
    last_log_time = time.perf_counter()

    while _running.is_set():
        try:
            job_id = _jobs.get(timeout=1.0)
        except queue.Empty:
            pass
        else:
            job = jobs_db.claim(job_id)
            if not job:
                logging.warning(f"No job found for id {job_id}")
                continue

            logging.info(f"Processing job: {job}")
            start = time.perf_counter()

            profile = Profile(job.profile, create_if_not_exists=False)
            note: Note | None = None

            job.start()

            # first resolve a note if possible to persist job status.
            if job.note is not None:
                note = profile.note(job.note, create_if_not_exists=False)

            if note:
                note.update_job(job)

            try:
                if job.cmd == JobCmd.Transcribe:
                    _do_transcribe(note)
                elif job.cmd == JobCmd.ExtractThoughts:
                    _do_extract_thoughts(note)
                else:
                    logging.warning(f"Ignoring unknown job cmd `{job.cmd.value}`")
                    continue

                job.done()

                logging.info(
                    f"Completed job in {time.perf_counter() - start:.4f}s: {job}"
                )
                success_count += 1

                for sub in job.subsequent_jobs():
                    sub_id = jobs_db.enqueue(sub)
                    _jobs.put(sub_id)
            except Exception:
                job.fail()
                fail_count += 1
                logging.exception(
                    f"Job processing failed in {time.perf_counter() - start:.4f}s: {job} "
                )

            if note:
                note.update_job(job)

            # Whatever the outcome, the job cannot be processed again.
            jobs_db.delete(job_id)

        # Check every loop iteration if we need to log
        now = time.perf_counter()
        if now - last_log_time >= DAEMON_LOG_FREQUENCY.get():
            logging.info(
                f"Job count since last log: (success={success_count}, fail={fail_count})"
            )
            success_count, fail_count = 0, 0
            last_log_time = now


def main() -> None:
    init_logging("daemon")
    global _lock_file
    _lock_file = open("daemon.lock", "w")
    try:
        portalocker.lock(_lock_file, portalocker.LOCK_EX | portalocker.LOCK_NB)
    except portalocker.LockException:
        logging.error("daemon already running (daemon.lock is locked)")
        sys.exit(1)

    def _release_lock() -> None:
        global _lock_file
        if _lock_file is not None:
            try:
                portalocker.unlock(_lock_file)
            finally:
                _lock_file.close()
                _lock_file = None

    atexit.register(_release_lock)

    _running.set()
    for job_id in jobs_db.processing_jobs():
        logging.info(f"Detected incomplete job from previous daemon. re-queueing: {job_id}")
        _jobs.put(job_id)

    recv_thread = threading.Thread(target=_receiver, daemon=True)
    recv_thread.start()
    try:
        _worker()
    except KeyboardInterrupt:
        pass
    finally:
        _running.clear()
        recv_thread.join()
        _release_lock()
