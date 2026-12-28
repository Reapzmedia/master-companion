#!/usr/bin/env python3
"""Wake hub for a Raspberry Pi, NAS or router: does the job of the phone that stays home.

    python3 wake_relay.py --mac A1:B2:C3:D4:E5:F6 --ip 192.168.1.20

The first run prints a pairing code; paste it into the app under Wake PC, "This phone goes places".
Needs Python 3.8 or newer and nothing else. The protocol is described in Relay.kt.
"""
import argparse
import base64
import hashlib
import hmac
import json
import os
import re
import secrets
import socket
import sys
import threading
import time
import urllib.error
import urllib.request
from pathlib import Path

MAX_AGE = 120
BOOT_TIMEOUT = 90


def topic(key):
    return "mc-" + hashlib.sha256(f"topic:{key}".encode()).hexdigest()[:40]


def sign(payload, key):
    return hmac.new(key.encode(), payload.encode(), hashlib.sha256).hexdigest()


def encode(message, key):
    raw = json.dumps(message, separators=(",", ":")).encode()
    payload = base64.urlsafe_b64encode(raw).decode().rstrip("=")
    return f"{payload}.{sign(payload, key)}"


def decode(text, key, now):
    """Returns the message, or None unless it is correctly signed and recent."""
    payload, _, signature = text.partition(".")
    if not payload or not hmac.compare_digest(signature.encode(), sign(payload, key).encode()):
        return None
    try:
        message = json.loads(base64.urlsafe_b64decode(payload + "=" * (-len(payload) % 4)))
        return message if abs(now - int(message["ts"])) <= MAX_AGE else None
    except (ValueError, KeyError, TypeError):
        return None


def magic_packet(mac):
    digits = re.sub(r"[:\-. ]", "", mac)
    if not re.fullmatch(r"[0-9a-fA-F]{12}", digits):
        raise ValueError(f"not a MAC address: {mac}")
    return b"\xff" * 6 + bytes.fromhex(digits) * 16


def send_wake(mac, broadcast):
    packet = magic_packet(mac)
    with socket.socket(socket.AF_INET, socket.SOCK_DGRAM) as s:
        s.setsockopt(socket.SOL_SOCKET, socket.SO_BROADCAST, 1)
        for _ in range(3):
            for port in (9, 7):
                s.sendto(packet, (broadcast, port))
            time.sleep(0.08)


def is_up(ip):
    for port in (445, 135, 3389, 22):
        try:
            socket.create_connection((ip, port), timeout=0.6).close()
            return True
        except ConnectionRefusedError:
            return True  # Refusing a connection takes a running machine.
        except OSError:
            continue
    return False


class Hub:
    def __init__(self, server, key, mac, ip, broadcast):
        self.url = f"{server}/{topic(key)}"
        self.key, self.mac, self.ip, self.broadcast = key, mac, ip, broadcast
        self.handled = {}

    def reply(self, kind, request_id, ms=None):
        message = {"type": kind, "id": request_id, "ts": int(time.time())}
        if ms is not None:
            message["ms"] = ms
        for _ in range(3):
            try:
                body = encode(message, self.key).encode()
                urllib.request.urlopen(urllib.request.Request(self.url, body), timeout=15).close()
                return
            except OSError:
                time.sleep(1)

    def serve(self, request_id):
        started = time.monotonic()
        try:
            send_wake(self.mac, self.broadcast)
        except OSError as e:
            print(f"Could not send the wake packet: {e}", flush=True)
            self.reply("error", request_id)
            return
        print("Wake packet sent", flush=True)
        self.reply("sent", request_id)
        if not self.ip:
            self.reply("unverified", request_id)
            return
        while time.monotonic() - started < BOOT_TIMEOUT:
            if is_up(self.ip):
                self.reply("online", request_id, int((time.monotonic() - started) * 1000))
                print("The PC is up", flush=True)
                return
            time.sleep(1)
        self.reply("timeout", request_id)

    def handle(self, text):
        message = decode(text, self.key, time.time())
        if not message or message.get("type") != "wake" or message.get("id") in self.handled:
            return
        now = time.time()
        self.handled = {k: t for k, t in self.handled.items() if now - t < MAX_AGE * 3}
        self.handled[message["id"]] = now
        threading.Thread(target=self.serve, args=(message["id"],), daemon=True).start()

    def listen_once(self):
        # ntfy sends a keepalive every 45 s, so a longer silence means the connection died.
        with urllib.request.urlopen(f"{self.url}/json?since=1m", timeout=100) as stream:
            for line in stream:
                event = json.loads(line)
                if event.get("event") == "open":
                    print("Listening", flush=True)
                elif event.get("event") == "message":
                    self.handle(event.get("message", ""))

    def run(self):
        delay = 2
        while True:
            started = time.monotonic()
            try:
                self.listen_once()
            except (OSError, ValueError) as e:
                print(f"Connection lost ({e})", flush=True)
            delay = 2 if time.monotonic() - started > 60 else min(delay * 2, 60)
            time.sleep(delay)


def load_key(path):
    if path.exists():
        return path.read_text().strip()
    key = secrets.token_hex(24)
    fd = os.open(path, os.O_WRONLY | os.O_CREAT | os.O_EXCL, 0o600)
    with os.fdopen(fd, "w") as f:
        f.write(key)
    return key


def main():
    p = argparse.ArgumentParser(description="Wakes your PC when the Master Companion app asks from anywhere.")
    p.add_argument("--mac", required=True, help="MAC address of the PC")
    p.add_argument("--ip", default="", help="IP address of the PC, to confirm that it started")
    p.add_argument("--broadcast", default="255.255.255.255", help="broadcast address, for example 192.168.1.255")
    p.add_argument("--server", default="https://ntfy.sh", help="ntfy server")
    p.add_argument("--key-file", type=Path, default=Path.home() / ".master-companion-key")
    a = p.parse_args()
    try:
        magic_packet(a.mac)
    except ValueError as e:
        sys.exit(str(e))
    server, key = a.server.rstrip("/"), load_key(a.key_file)
    print(f"Pairing code, keep it private:\n\n  mcwake1|{server}|{key}\n", flush=True)
    try:
        Hub(server, key, a.mac, a.ip, a.broadcast).run()
    except KeyboardInterrupt:
        pass


if __name__ == "__main__":
    main()
