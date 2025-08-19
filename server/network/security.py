from __future__ import annotations

import base64
import datetime
import hashlib
import ipaddress
import logging
import os
from datetime import timedelta
from pathlib import Path
from typing import Iterable, Optional

from cryptography import x509
from cryptography.hazmat.primitives import hashes, serialization
from cryptography.hazmat.primitives.asymmetric import rsa
from cryptography.hazmat.primitives.serialization import load_pem_private_key
from cryptography.x509 import UniformResourceIdentifier
from cryptography.x509.oid import ExtendedKeyUsageOID, NameOID

from server.config import SERVER_REGENERATE_CA

CA_CERT_FILE = Path("nomem-ca.pem")
CA_KEY_FILE = Path("nomem-ca.key")
SERVER_CERT_FILE = Path("nomem-server.pem")
SERVER_KEY_FILE = Path("nomem-server.key")
CERT_EXPIRY_DAYS = 3650

# ===== helpers =====

def _write_private_key_pem(path: Path, key: rsa.RSAPrivateKey) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    data = key.private_bytes(
        encoding=serialization.Encoding.PEM,
        format=serialization.PrivateFormat.TraditionalOpenSSL,  # "BEGIN RSA PRIVATE KEY"
        encryption_algorithm=serialization.NoEncryption(),
    )
    path.write_bytes(data)

def _write_cert_pem(path: Path, cert: x509.Certificate) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_bytes(cert.public_bytes(serialization.Encoding.PEM))

def _load_ca() -> tuple[rsa.RSAPrivateKey, x509.Certificate]:
    ca_key = serialization.load_pem_private_key(CA_KEY_FILE.read_bytes(), password=None)
    ca_cert = x509.load_pem_x509_certificate(CA_CERT_FILE.read_bytes())
    return ca_key, ca_cert  # type: ignore[return-value]

# ===== public API =====

def _should_generate_ca(common_name: str, alt_name: str) -> bool:
    if SERVER_REGENERATE_CA.get():
        logging.info("CA generation explicitly requested")
        return True
    elif not CA_CERT_FILE.exists():
        logging.info("CA cert not found - regenerating")
        return True
    elif not CA_KEY_FILE.exists():
        logging.info("CA key not found - regenerating")
        return True
    elif SERVER_REGENERATE_CA.get():
        logging.info("CA regeneration requested")
        return True

    with CA_CERT_FILE.open("rb") as f:
        cert_data = f.read()

    try:
        cert = x509.load_pem_x509_certificate(cert_data)
    except ValueError:
        logging.info(f"CA exists but invalid - regenerating")
        return True

    cert_expiry = cert.not_valid_after.replace(tzinfo=datetime.timezone.utc)

    if cert_expiry < datetime.datetime.now(datetime.timezone.utc) + timedelta(hours=48):
        logging.info(f"CA exists but cert is expiring in less than 48 hours - regenerating")
        return True

    cert_common_name = cert.subject.rfc4514_string().removeprefix("CN=")
    cert_alt_names = cert.extensions.get_extension_for_class(x509.SubjectAlternativeName).value.get_values_for_type(
        x509.UniformResourceIdentifier
    )

    if len(cert_alt_names) == 0 or not cert_alt_names[0]:
        logging.info(f"CA exists but no alt name - regenerating")
        return True

    if cert_common_name != common_name:
        logging.info(f"CA exists but cert common name {cert_common_name} does not match {common_name} - regenerating")
        return True
    elif alt_name not in cert_alt_names:
        logging.info(f"CA exists but cert alt name {alt_name} was not found in certificate's alt names {cert_alt_names} - regenerating")
        return True

    with CA_KEY_FILE.open("rb") as f:
        ca_key_data = f.read()
    try:
        private_key = load_pem_private_key(ca_key_data, password=None)
    except ValueError:
        logging.info(f"CA private key is not valid - regenerating")
        return True

    pub_from_cert = cert.public_key().public_numbers()
    pub_from_key = private_key.public_key().public_numbers()

    if pub_from_key != pub_from_cert:
        logging.info(f"CA exists but cert public key does not match private key - regenerating")
        return True

    return False

def init_ca(common_name: str, server_id: str, expiry_days: int) -> None:
    """Ensure a certificate authority exists on disk (self-signed RSA 2048)."""

    # TODO: regenerate if expires soon, either file missing, or common name does not match.

    alt_name = f"urn:nomem:server:{server_id}"

    if not _should_generate_ca(common_name, alt_name):
        logging.info("CA exists and is valid - not regenerating")
        return


    now = datetime.datetime.now(datetime.timezone.utc)
    expiry = now + datetime.timedelta(days=expiry_days)
    logging.info(f"Generating new CA for {common_name} ({alt_name}) expiry={expiry.isoformat()} to {CA_CERT_FILE} and {CA_KEY_FILE}...")

    # Key
    ca_key = rsa.generate_private_key(public_exponent=65537, key_size=2048)

    # Subject/Issuer (self-signed)
    subject = x509.Name([x509.NameAttribute(NameOID.COMMON_NAME, common_name)])

    ca_cert = (
        x509.CertificateBuilder()
            .subject_name(subject)
            .issuer_name(subject)
            .public_key(ca_key.public_key())
            .serial_number(x509.random_serial_number())
            .not_valid_before(now - datetime.timedelta(minutes=5))
            .not_valid_after(expiry)
            .add_extension(x509.BasicConstraints(ca=True, path_length=None), critical=True)
            .add_extension(
                x509.KeyUsage(
                    digital_signature=False,
                    content_commitment=False,
                    key_encipherment=False,
                    data_encipherment=False,
                    key_agreement=False,
                    key_cert_sign=True,
                    crl_sign=True,
                    encipher_only=False,
                    decipher_only=False,
                ),
                critical=True,
            )
            .add_extension(
                x509.SubjectKeyIdentifier.from_public_key(ca_key.public_key()),
                critical=False,
            )
            .add_extension(
                x509.SubjectAlternativeName([UniformResourceIdentifier(alt_name)]),
                critical=False,
            )
            .sign(private_key=ca_key, algorithm=hashes.SHA256())
    )

    _write_private_key_pem(CA_KEY_FILE, ca_key)
    _write_cert_pem(CA_CERT_FILE, ca_cert)

def ca_fingerprint() -> Optional[str]:
    with CA_CERT_FILE.open("rb") as f:
        cert = x509.load_pem_x509_certificate(f.read())
        der = cert.public_bytes(serialization.Encoding.DER)
        return hashlib.sha256(der).hexdigest()

def generate_server_cert(hostnames: Iterable[str]) -> tuple[str, str]:
    """Generate a server cert signed by the CA for the provided hostnames."""
    names = [h for h in hostnames if h]

    if not names:
        raise ValueError("at least one hostname required")

    if not (CA_CERT_FILE.exists() and CA_KEY_FILE.exists()):
        raise FileNotFoundError("CA not found; call ensure_ca() first")

    ca_key, ca_cert = _load_ca()

    # Server key
    srv_key = rsa.generate_private_key(public_exponent=65537, key_size=2048)

    # Subject CN = first hostname
    subject = x509.Name([x509.NameAttribute(NameOID.COMMON_NAME, names[0])])

    # Build SANs (DNS and IPs)
    san_entries: list[x509.GeneralName] = []
    for h in names:
        try:
            ip = ipaddress.ip_address(h)
            san_entries.append(x509.IPAddress(ip))
        except ValueError:
            san_entries.append(x509.DNSName(h))

    now = datetime.datetime.now(datetime.timezone.utc)
    builder = (
        x509.CertificateBuilder()
            .subject_name(subject)
            .issuer_name(ca_cert.subject)
            .public_key(srv_key.public_key())
            .serial_number(x509.random_serial_number())
            .not_valid_before(now - datetime.timedelta(minutes=5))
            .not_valid_after(now + datetime.timedelta(days=365))
            .add_extension(x509.SubjectAlternativeName(san_entries), critical=False)
            .add_extension(
                x509.KeyUsage(
                    digital_signature=True,
                    content_commitment=False,
                    key_encipherment=True,     # for TLS
                    data_encipherment=False,
                    key_agreement=False,
                    key_cert_sign=False,
                    crl_sign=False,
                    encipher_only=False,
                    decipher_only=False,
                ),
                critical=True,
            )
            .add_extension(
                x509.ExtendedKeyUsage([ExtendedKeyUsageOID.SERVER_AUTH]),
                critical=False,
            )
            .add_extension(
                x509.AuthorityKeyIdentifier.from_issuer_public_key(ca_key.public_key()),
                critical=False,
            )
    )

    srv_cert = builder.sign(private_key=ca_key, algorithm=hashes.SHA256())

    _write_private_key_pem(SERVER_KEY_FILE, srv_key)
    _write_cert_pem(SERVER_CERT_FILE, srv_cert)

    logging.info(f"Server leaf cert generated for {names} and saved to {SERVER_CERT_FILE} and {SERVER_KEY_FILE}")

    return str(SERVER_CERT_FILE), str(SERVER_KEY_FILE)



def _b32_nopad(b: bytes) -> str:
    return base64.b32encode(b).decode("ascii").rstrip("=")

def _humanize_code(b32: str) -> str:
    # Take first 10 b32 chars (~50 bits) and group 4-4-4 (12 chars is also fine)
    s = b32[:12]
    return "-".join([s[i:i+4] for i in range(0, 12, 4)])

def generate_ca_code() -> dict:
    if not CA_CERT_FILE.exists():
        raise RuntimeError("CA not found; call ensure_ca() first")

    cert = x509.load_pem_x509_certificate(CA_CERT_FILE.read_bytes())
    cert_der = cert.public_bytes(serialization.Encoding.DER)
    fp_hex = hashlib.sha256(cert_der).hexdigest()

    nonce = base64.urlsafe_b64encode(os.urandom(16)).decode("ascii").rstrip("=")
    ts = datetime.datetime.now(datetime.timezone.utc).replace(microsecond=0).isoformat() + "Z"

    h = hashlib.sha256()
    h.update(cert_der)
    h.update(nonce.encode("ascii"))
    h.update(ts.encode("ascii"))
    digest = h.digest()

    # 50 bits ≈ 1 in 1.12e15 accidental match; truncate to first 7 bytes, then mask to 50 bits
    trunc = bytearray(digest[:7])
    trunc[6] &= 0b11000000  # keep top 2 bits of last byte → 7*8-6 = 50 bits
    code = _humanize_code(_b32_nopad(bytes(trunc)))

    return {
        "nonce": nonce,
        "ts": ts,
        "fp_hex": fp_hex,
        "code": code,
    }