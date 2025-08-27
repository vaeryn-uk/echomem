import logging
import socket
import subprocess
import time
from subprocess import Popen
import atexit

from server.config import DAEMON_HOST, DAEMON_PORT
from server.daemon.job import Job
from server import jobs_db

_exit_registered = False
_daemon_proc: Popen | None = None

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

def ensure_daemon(timeout: float) -> None:
    """
    Call from a process that spawns & manages a daemon.
    """
    global _daemon_proc
    global _exit_registered

    if not _exit_registered:
        atexit.register(_cleanup_daemon)
        _exit_registered = True

    try:
        with socket.create_connection(
                (DAEMON_HOST.get(), DAEMON_PORT.get()), timeout=timeout
        ):
            return
    except OSError:
        pass

    logging.info("Server detected no daemon running: starting new daemon")

    # spawn daemon in same working directory
    _daemon_proc = subprocess.Popen(["echomem-daemon"])

    logging.info(f"Daemon started with pid {_daemon_proc.pid}")

    # wait a moment for daemon to come up
    for _ in range(10):
        try:
            with socket.create_connection(
                (DAEMON_HOST.get(), DAEMON_PORT.get()),
                timeout=timeout,
            ):
                return
        except OSError:
            time.sleep(timeout / 2)

def send_to_daemon(job_to_send: Job, timeout : float) -> None:
    """
    Send a job to the daemon managed by the calling process.
    """
    job_id = jobs_db.enqueue(job_to_send)
    ensure_daemon(timeout)

    try:
        with socket.create_connection(
            (DAEMON_HOST.get(), DAEMON_PORT.get()),
            timeout=timeout,
        ) as sock:
            sock.sendall(job_id.encode("utf-8"))
    except OSError:
        logging.exception("failed to send message to daemon")
