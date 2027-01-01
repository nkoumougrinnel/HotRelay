"""Adresses du PC à saisir sur le téléphone hôte (GET /api/info, page d'accueil).

Relues à chaque appel : elles changent dès que le PC rejoint un autre hotspot.
Fonctionne sous Linux, Windows et macOS (psutil), sans Internet.
"""
import ipaddress
import socket

import psutil

# Noms de cartes Wi-Fi selon le système : wlan0 / wlp2s0 (Linux), « Wi-Fi » / « WLAN » (Windows)
WIFI_HINTS = ("wl", "wi-fi", "wifi", "wlan")
# Cartes virtuelles : à montrer en dernier, le téléphone ne peut pas les joindre
VIRTUAL_HINTS = ("docker", "br-", "veth", "virbr", "vbox", "virtualbox", "vmnet", "vmware",
                 "tun", "tap", "lxc", "lxd", "zt", "tailscale", "hyper-v", "vethernet")


def _rank(name: str) -> int:
    n = name.lower()
    if n.startswith("wl") or any(h in n for h in WIFI_HINTS[1:]):
        return 0  # Wi-Fi : c'est par là que le téléphone hôte joint le PC
    if any(h in n for h in VIRTUAL_HINTS):
        return 2
    return 1  # Ethernet ou inconnu


def sort_addresses(interfaces: dict[str, list[str]]) -> list[str]:
    """Garde les IPv4 privées, Wi-Fi d'abord, cartes virtuelles à la fin. Fonction pure, testée."""
    found: list[tuple[int, str, str]] = []
    for name, addrs in interfaces.items():
        for a in addrs:
            try:
                ip = ipaddress.IPv4Address(a)
            except ValueError:
                continue
            if ip.is_private and not ip.is_loopback and not ip.is_link_local:
                found.append((_rank(name), name, a))
    found.sort()
    result: list[str] = []
    for _, _, a in found:
        if a not in result:
            result.append(a)
    return result


def local_addresses() -> list[str]:
    up = {name for name, st in psutil.net_if_stats().items() if st.isup}
    interfaces = {name: [a.address for a in addrs if a.family == socket.AF_INET]
                  for name, addrs in psutil.net_if_addrs().items() if name in up}
    return sort_addresses(interfaces)
