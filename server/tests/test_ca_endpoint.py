from fastapi.testclient import TestClient

from server.app import app
from server.network.security import CA_CERT_FILE, ensure_ca


def test_ca_endpoint_missing(tmp_path, monkeypatch):
    monkeypatch.chdir(tmp_path)
    client = TestClient(app)
    r = client.get("/ca.pem")
    assert r.status_code == 404


def test_ca_endpoint(tmp_path, monkeypatch):
    monkeypatch.chdir(tmp_path)
    ensure_ca("Test CA")
    assert CA_CERT_FILE.exists()
    client = TestClient(app)
    r = client.get("/ca.pem")
    assert r.status_code == 200
    assert b"BEGIN CERTIFICATE" in r.content
