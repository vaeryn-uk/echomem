"""Network-related helpers for the server."""
import socket

from .mdns import MDNSService

# Get LAN IP (replace '192.168.' prefix with your network’s)
def get_lan_ip():
    s = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
    s.connect(("8.8.8.8", 80))
    ip = s.getsockname()[0]
    s.close()
    return ip

__all__ = ["MDNSService"]
