"""Simple mDNS broadcaster for the HTTP server."""

from __future__ import annotations

from dataclasses import dataclass
import logging
import socket
from typing import Optional

from zeroconf import ServiceInfo, Zeroconf


@dataclass
class MDNSService:
    """Advertise an HTTP service via mDNS."""

    hostname: str
    port: int
    _zeroconf: Optional[Zeroconf] = None
    _info: Optional[ServiceInfo] = None

    def start(self) -> None:
        """Start advertising the service via mDNS."""
        if self._zeroconf is not None:
            return

        try:
            addr = socket.gethostbyname(socket.gethostname())
        except OSError:
            addr = "127.0.0.1"

        self._zeroconf = Zeroconf()
        self._info = ServiceInfo(
            "_http._tcp.local.",
            f"{self.hostname}._http._tcp.local.",
            addresses=[socket.inet_aton(addr)],
            port=self.port,
            server=f"{self.hostname}.local.",
        )
        try:
            self._zeroconf.register_service(self._info)
        except Exception:  # pragma: no cover - defensive programming
            logging.exception("failed to register mdns service")
            self.stop()

    def stop(self) -> None:
        """Stop advertising the service."""
        if self._zeroconf and self._info:
            try:
                self._zeroconf.unregister_service(self._info)
            finally:
                self._zeroconf.close()
        self._zeroconf = None
        self._info = None
