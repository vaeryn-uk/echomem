import io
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

# Allow tests to override how long we wait for the server/daemon
# to start or finish processing via environment variable
_SERVER_TIMEOUT = float(os.getenv("NOMEM_TEST_TIMEOUT", "60"))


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


@pytest.fixture
def nomem_server(tmp_path: Path):
    """Start the full nomem server in a temporary directory."""
    server_port = _find_free_port()
    daemon_port = _find_free_port()
    _write_config(tmp_path, server_port, daemon_port)

    env = os.environ.copy()
    root = Path(__file__).resolve().parents[3]
    env["PYTHONPATH"] = str(root) + os.pathsep + env.get("PYTHONPATH", "")

    daemon_proc = subprocess.Popen(
        ["python", "-m", "server.daemon.app"], cwd=tmp_path, env=env
    )
    proc = subprocess.Popen(["python", "-m", "server.app"], cwd=tmp_path, env=env)
    base_url = f"http://127.0.0.1:{server_port}"

    deadline = time.time() + _SERVER_TIMEOUT
    while time.time() < deadline:
        if proc.poll() is not None:
            out, err = proc.communicate()
            daemon_proc.terminate()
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
        daemon_proc.terminate()
        raise RuntimeError("server failed to start in time")

    yield base_url

    proc.terminate()
    daemon_proc.terminate()
    try:
        proc.wait(timeout=_SERVER_TIMEOUT)
    except subprocess.TimeoutExpired:
        proc.kill()
    try:
        daemon_proc.wait(timeout=_SERVER_TIMEOUT)
    except subprocess.TimeoutExpired:
        daemon_proc.kill()


def _generate_audio(duration: float = 0.2, sample_rate: int = 16000) -> bytes:
    """Generate a simple sine-wave audio clip as WAV bytes."""
    num_samples = int(duration * sample_rate)
    buffer = io.BytesIO()
    with wave.open(buffer, "wb") as wf:
        wf.setnchannels(1)
        wf.setsampwidth(2)
        wf.setframerate(sample_rate)
        for i in range(num_samples):
            value = int(32767.0 * math.sin(2 * math.pi * 440 * i / sample_rate))
            wf.writeframes(struct.pack("<h", value))
    return buffer.getvalue()


@pytest.fixture
def sample_audio() -> bytes:
    """Return bytes for a tiny test audio file."""
    return _generate_audio()
