#!/usr/bin/env python3
"""Background daemon responsible for processing jobs like transcription."""

from __future__ import annotations

import datetime
import json
import logging
import queue
import socket
import threading
import time

from server.config import (
    DAEMON_HOST,
    DAEMON_PORT,
    THOUGHT_EXTRACTION_LLM_MODEL,
    THOUGHT_EXTRACTION_LLM_URL, DAEMON_LOG_FREQUENCY,
)
from server.llm import ModelOptions
from server.logging import init_logging
from server.storage.storage import KnownFile, Note, Profile

from .job import Job, JobCmd
from .thought_extraction import extract_thoughts
from .transcribe import transcribe

_jobs: queue.Queue[Job] = queue.Queue()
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
                try:
                    msg = json.loads(data.decode("utf-8"))
                    try:
                        job = Job.from_json_dict(msg)
                    except ValueError:
                        logging.exception(f"ignoring invalid job: {msg}")
                        continue
                    _jobs.put(job)
                except json.JSONDecodeError:
                    continue


def _do_transcribe(note: Note) -> None:
    audio_path = note.file_path(KnownFile.AUDIO, verify_exists=True)

    transcription = transcribe(audio_path)

    if not transcription:
        raise RuntimeError(f"empty transcription received from LLM for (profile={note.profile.id}, note={note.note_id})")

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
            job = _jobs.get(timeout=1.0)
        except queue.Empty:
            pass
        else:
            logging.info(f"processing job: {job}")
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
                    logging.warning(f"ignoring unknown job cmd `{job.cmd.value}`")
                    continue

                job.done()

                logging.info(
                    f"completed job in {time.perf_counter() - start:.4f}s: {job}"
                )
                success_count += 1

                for sub in job.subsequent_jobs():
                    _jobs.put(sub)
            except RuntimeError:
                job.fail()
                fail_count += 1
                logging.exception(
                    f"job processing failed in {time.perf_counter() - start:.4f}s: {job} "
                )

            if note:
                note.update_job(job)


        # Check every loop iteration if we need to log
        now = time.perf_counter()
        if now - last_log_time >= DAEMON_LOG_FREQUENCY.get():
            logging.info(f"job count since last log: (success={success_count}, fail={fail_count})")
            success_count, fail_count = 0, 0
            last_log_time = now


def main() -> None:
    init_logging("daemon")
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
