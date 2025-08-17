import io
import logging
import math
import os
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
    """Write a minimal nomem.config.yaml for the test run."""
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
    (dir_ / "nomem.config.yaml").write_text(cfg)

# Allow tests to override how long we wait for the server
# to start, finish or expected API states via environment variable
@pytest.fixture
def test_timeout():
    return float(os.getenv("NOMEM_TEST_TIMEOUT", "30"))


@pytest.fixture
def nomem_server(tmp_path: Path, test_timeout: float):
    """Start the full nomem server in a temporary directory."""
    server_port = _find_free_port()
    daemon_port = _find_free_port()

    _write_config(tmp_path, server_port, daemon_port)

    env = os.environ.copy()
    root = Path(__file__).resolve().parents[3]
    env["PYTHONPATH"] = str(root) + os.pathsep + env.get("PYTHONPATH", "")

    proc = subprocess.Popen(["uv", "run", "nomem-server"], cwd=tmp_path, env=env)
    base_url = f"http://127.0.0.1:{server_port}"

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
        proc.terminate()
        raise RuntimeError("server failed to start in time")

    yield base_url

    proc.terminate()
    try:
        proc.wait(timeout=test_timeout)
    except subprocess.TimeoutExpired:
        proc.kill()


@pytest.fixture
def sample_audio() -> bytes:
    return (Path(__file__).parent / "data" / "sample_note.mp3").open('rb').read()
