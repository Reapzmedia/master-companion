"""Run with: python3 -m unittest discover pc/relay"""
import json
import queue
import threading
import time
import unittest
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from unittest import mock

import wake_relay as wr

KEY = "00112233445566778899aabbccddeeff0011223344556677"


class FakeNtfy(BaseHTTPRequestHandler):
    subscribers, posted = [], queue.Queue()

    def log_message(self, *args):
        pass

    def do_GET(self):
        self.send_response(200)
        self.end_headers()
        q = queue.Queue()
        self.wfile.write(b'{"event":"open"}\n')
        self.wfile.flush()
        self.subscribers.append(q)
        while True:
            self.wfile.write(q.get())
            self.wfile.flush()

    def do_POST(self):
        text = self.rfile.read(int(self.headers["Content-Length"])).decode()
        self.posted.put((self.path, text))
        self.send_response(200)
        self.end_headers()


class Tests(unittest.TestCase):
    def test_same_vector_as_the_app(self):
        # RelayTest.kt checks the same strings, so both implementations stay compatible.
        self.assertEqual(wr.topic(KEY), "mc-e6cf8eede2e62d3a99b31eb567d13c5e000f3919")
        self.assertEqual(wr.encode({"type": "wake", "id": "abc", "ts": 1700000000}, KEY), (
            "eyJ0eXBlIjoid2FrZSIsImlkIjoiYWJjIiwidHMiOjE3MDAwMDAwMDB9"
            ".f5eb4172af861720ed5280495bf97a84f1cda03c89b602a6ee6324f021715897"))

    def test_rejects_forged_old_and_broken_messages(self):
        good = wr.encode({"type": "wake", "id": "a", "ts": 1000}, KEY)
        self.assertIsNotNone(wr.decode(good, KEY, 1100))
        self.assertIsNone(wr.decode(good, KEY, 1200))
        self.assertIsNone(wr.decode(good, KEY[::-1], 1000))
        self.assertIsNone(wr.decode(good[:-1] + "x", KEY, 1000))
        self.assertIsNone(wr.decode("é.nonsense", KEY, 1000))

    def test_wakes_once_and_reports_back(self):
        server = ThreadingHTTPServer(("127.0.0.1", 0), FakeNtfy)
        server.daemon_threads = True
        threading.Thread(target=server.serve_forever, daemon=True).start()
        hub = wr.Hub(f"http://127.0.0.1:{server.server_port}", KEY, "A1:B2:C3:D4:E5:F6", "192.0.2.1", "255.255.255.255")
        with mock.patch.object(wr, "send_wake") as send, mock.patch.object(wr, "is_up", return_value=True):
            threading.Thread(target=hub.run, daemon=True).start()
            while not FakeNtfy.subscribers:
                time.sleep(0.01)
            text = wr.encode({"type": "wake", "id": "r1", "ts": int(time.time())}, KEY)
            for _ in range(2):  # Delivered twice, as happens after a reconnect.
                FakeNtfy.subscribers[0].put(json.dumps({"event": "message", "message": text}).encode() + b"\n")
            replies = [wr.decode(FakeNtfy.posted.get(timeout=5)[1], KEY, time.time()) for _ in range(2)]
            time.sleep(0.3)
        send.assert_called_once()
        self.assertEqual([r["type"] for r in replies], ["sent", "online"])
        self.assertTrue(FakeNtfy.posted.empty())

    def test_magic_packet(self):
        packet = wr.magic_packet("a1-b2-c3-d4-e5-f6")
        self.assertEqual(len(packet), 102)
        self.assertEqual(packet[:12].hex(), "ffffffffffffa1b2c3d4e5f6")
        with self.assertRaises(ValueError):
            wr.magic_packet("a1:b2")


if __name__ == "__main__":
    unittest.main()
