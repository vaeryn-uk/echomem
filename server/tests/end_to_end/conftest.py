import io
import logging
import math
import os
import signal
import socket
import struct
import subprocess
import time
import wave
from pathlib import Path

import pytest
import requests

def _find_free_port() -> int:
    """Return an available TCP port bound to localhost."""
    with socket.socket(socket.AF_INET, socket.SOCK_STREAM) as s:
        s.bind(("127.0.0.1", 0))
        return s.getsockname()[1]


def _write_config(dir_: Path, server_port: int, daemon_port: int) -> None:
    """Write a minimal echomem.config.yaml for the test run."""
    cfg = f"""
server:
  host: 127.0.0.1
  port: {server_port}
  mdns_host: ""
daemon:
  host: 127.0.0.1
  port: {daemon_port}
transcription:
  model: tiny
  device: cpu
"""
    (dir_ / "echomem.config.yaml").write_text(cfg)

# Allow tests to override how long we wait for the server
# to start, finish or expected API states via environment variable
@pytest.fixture
def test_timeout():
    return float(os.getenv("ECHOMEM_TEST_TIMEOUT", "30"))


@pytest.fixture
def echomem_server(tmp_path: Path, test_timeout: float):
    def _popen_win(args, **kw) -> subprocess.Popen:
        # New process group so we can signal/kill the whole tree
        kw.setdefault("creationflags", subprocess.CREATE_NEW_PROCESS_GROUP)
        # (optional but useful) capture output for early-exit diagnostics
        kw.setdefault("stdout", None)
        kw.setdefault("stderr", None)
        kw.setdefault("text", True)
        return subprocess.Popen(args, **kw)

    """Start the full echomem server in a temporary directory."""
    server_port = _find_free_port()
    daemon_port = _find_free_port()

    _write_config(tmp_path, server_port, daemon_port)

    env = os.environ.copy()
    root = Path(__file__).resolve().parents[3]
    env["PYTHONPATH"] = str(root) + os.pathsep + env.get("PYTHONPATH", "")

    proc = _popen_win(
        ["uv", "run", "echomem-server", "--server.no_https", "--server.no_gui", "--server.no_interactive_tty"],
        cwd=tmp_path,
        env=env
    )
    base_url = f"http://127.0.0.1:{server_port}"

    try:
        deadline = time.time() + test_timeout
        while time.time() < deadline:
            if proc.poll() is not None:
                out, err = proc.communicate()
                raise RuntimeError(
                    f"server exited early\nstdout: {out.decode()}\nstderr: {err.decode()}"
                )
            try:
                r = requests.get(f"{base_url}/status", timeout=1)
                if r.status_code == 200:
                    break
            except Exception:
                pass
            time.sleep(0.5)
        else:
            raise RuntimeError("server failed to start in time")

        yield base_url
    finally:
        # Graceful: send CTRL+BREAK to the process group
        try:
            if proc.poll() is None:
                proc.send_signal(signal.CTRL_BREAK_EVENT)
                proc.wait(timeout=test_timeout / 2)
        except Exception:
            pass

        # Hard kill fallback: nuke the whole tree
        if proc.poll() is None:
            subprocess.run(
                ["taskkill", "/PID", str(proc.pid), "/T", "/F"],
                stdout=subprocess.DEVNULL,
                stderr=subprocess.DEVNULL,
            )
            proc.wait(timeout=5)


@pytest.fixture
def sample_audio() -> bytes:
    return (Path(__file__).parent / "data" / "sample_note.mp3").open('rb').read()
