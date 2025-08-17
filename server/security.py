from __future__ import annotations

import logging
from pathlib import Path
import subprocess
from typing import Iterable

CA_CERT_FILE = Path("nomem-ca.pem")
CA_KEY_FILE = Path("nomem-ca.key")
SERVER_CERT_FILE = Path("nomem-server.pem")
SERVER_KEY_FILE = Path("nomem-server.key")


def ensure_ca(common_name: str) -> None:
    """Ensure a certificate authority exists on disk."""
    if CA_CERT_FILE.exists() and CA_KEY_FILE.exists():
        return

    logging.info("generating root CA certificate")
    subprocess.run(
        [
            "openssl",
            "req",
            "-x509",
            "-new",
            "-nodes",
            "-days",
            "3650",
            "-subj",
            f"/CN={common_name}",
            "-keyout",
            str(CA_KEY_FILE),
            "-out",
            str(CA_CERT_FILE),
            "-sha256",
        ],
        check=True,
    )


def generate_server_cert(hostnames: Iterable[str]) -> tuple[str, str]:
    """Generate a server cert signed by the CA for the provided hostnames."""
    hostnames = [h for h in hostnames if h]
    if not hostnames:
        raise ValueError("at least one hostname required")

    san = ",".join(f"DNS:{h}" for h in hostnames)

    # Write subjectAltName to a temporary file for openssl
    from tempfile import NamedTemporaryFile

    with NamedTemporaryFile("w", delete=False) as ext:
        ext.write(f"subjectAltName={san}\n")
        ext_path = Path(ext.name)

    try:
        subprocess.run(
            ["openssl", "genrsa", "-out", str(SERVER_KEY_FILE), "2048"],
            check=True,
        )
        csr_path = Path("server.csr")
        subprocess.run(
            [
                "openssl",
                "req",
                "-new",
                "-key",
                str(SERVER_KEY_FILE),
                "-out",
                str(csr_path),
                "-subj",
                f"/CN={hostnames[0]}",
            ],
            check=True,
        )
        subprocess.run(
            [
                "openssl",
                "x509",
                "-req",
                "-in",
                str(csr_path),
                "-CA",
                str(CA_CERT_FILE),
                "-CAkey",
                str(CA_KEY_FILE),
                "-CAcreateserial",
                "-out",
                str(SERVER_CERT_FILE),
                "-days",
                "365",
                "-sha256",
                "-extfile",
                str(ext_path),
            ],
            check=True,
        )
    finally:
        if csr_path.exists():
            csr_path.unlink()
        if ext_path.exists():
            ext_path.unlink()
        srl = Path("nomem-ca.srl")
        if srl.exists():
            srl.unlink()

    return str(SERVER_CERT_FILE), str(SERVER_KEY_FILE)
