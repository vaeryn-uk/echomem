import subprocess

import requests

from server.config import THOUGHT_EXTRACTION_LLM_MODEL, reload_config
from server.ollama import ensure_ollama


def test_ensure_ollama_starts_and_pulls(monkeypatch, tmp_path):
    exe = tmp_path / "ollama.exe"
    exe.write_text("dummy")
    monkeypatch.setenv("ECHOMEM_SERVER_OLLAMA_EXECUTABLE", str(exe))
    monkeypatch.setenv("ECHOMEM_THOUGHT_EXTRACTION_LLM_URL", "http://localhost:11434/v1")
    reload_config()

    state = {"popen": False, "pull": False}

    def fake_popen(cmd):
        state["popen"] = True
        class Dummy:
            def poll(self):
                return None
            def terminate(self):
                pass
            def wait(self, timeout=None):
                pass
        return Dummy()

    def fake_get(url, timeout):
        if not state["popen"]:
            raise requests.ConnectionError()
        if state["pull"]:
            return type(
                "R",
                (),
                {"status_code": 200, "json": lambda self: {"models": [{"name": THOUGHT_EXTRACTION_LLM_MODEL.get()}]}},
            )()
        return type(
            "R", (), {"status_code": 200, "json": lambda self: {"models": []}}
        )()

    def fake_post(url, json, timeout=None):
        state["pull"] = True
        return type("R", (), {"status_code": 200})()

    monkeypatch.setattr(subprocess, "Popen", fake_popen)
    monkeypatch.setattr(requests, "get", fake_get)
    monkeypatch.setattr(requests, "post", fake_post)

    ensure_ollama()

    assert state["popen"]
    assert state["pull"]
