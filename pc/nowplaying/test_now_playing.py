"""Run with: python -m unittest discover pc/nowplaying

Runs the real script against a fake phone. Only the part that asks Windows for the song is replaced.
"""
import base64
import json
import os
import shutil
import subprocess
import threading
import unittest
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path

SCRIPT = Path(__file__).with_name("now_playing.ps1")
POWERSHELL = shutil.which("powershell")


class FakePhone(BaseHTTPRequestHandler):
    calls, status, cover = [], 200, False

    def log_message(self, *args):
        pass

    def do_POST(self):
        body = self.rfile.read(int(self.headers["Content-Length"]))
        FakePhone.calls.append((self.path, self.headers["X-Auth-Token"], json.loads(body.decode("utf-8"))))
        answer = json.dumps({"status": "ok", "message": "", "cover": FakePhone.cover}).encode()
        self.send_response(FakePhone.status)
        self.send_header("Content-Length", str(len(answer)))
        self.end_headers()
        self.wfile.write(answer)


@unittest.skipUnless(POWERSHELL and os.name == "nt", "needs Windows PowerShell")
class Tests(unittest.TestCase):
    def setUp(self):
        FakePhone.calls, FakePhone.status, FakePhone.cover = [], 200, False
        self.server = ThreadingHTTPServer(("127.0.0.1", 0), FakePhone)
        threading.Thread(target=self.server.serve_forever, daemon=True).start()
        self.config = f"@{{ Ip = '127.0.0.1'; Port = {self.server.server_port}; Token = 'secret' }}"

    def tearDown(self):
        self.server.shutdown()
        self.server.server_close()

    def run_script(self, code):
        # Through a file-less command in UTF-16, so quotes and accents arrive as they are.
        text = f"$ProgressPreference = 'SilentlyContinue'; . '{str(SCRIPT).replace(chr(39), chr(39) * 2)}'\n{code}"
        encoded = base64.b64encode(text.encode("utf-16-le")).decode()
        done = subprocess.run(
            [POWERSHELL, "-NoProfile", "-ExecutionPolicy", "Bypass", "-EncodedCommand", encoded],
            capture_output=True, text=True, timeout=60, check=False)
        self.assertEqual(done.returncode, 0, done.stderr)
        return done.stdout.strip()

    def test_sends_the_song_with_the_token(self):
        self.run_script(
            "function Get-Song { @{ title = 'D\u00e9j\u00e0 \"vu\" \u5915'; artist = 'A'; playing = $true; durationMs = 1000; positionMs = 5 } }\n"
            f"Start-Loop {self.config} -Once")
        path, token, body = FakePhone.calls[0]
        self.assertEqual((path, token), ("/now-playing", "secret"))
        self.assertEqual(body["title"], 'D\u00e9j\u00e0 "vu" \u5915')
        self.assertIs(body["playing"], True)
        self.assertEqual(len(FakePhone.calls), 1)

    def test_sends_the_cover_when_asked(self):
        FakePhone.cover = True
        self.run_script(
            "function Get-Song { @{ title = 'T'; artist = 'A'; playing = $true; durationMs = 1000; positionMs = 5 } }\n"
            "function Get-Cover { @{ title = 'T'; artist = 'A'; image = 'AAAA' } }\n"
            f"Start-Loop {self.config} -Once")
        self.assertEqual([c[0] for c in FakePhone.calls], ["/now-playing", "/now-playing/cover"])

    def test_says_what_is_wrong(self):
        song = "function Get-Song { @{ title = 'T'; artist = 'A'; playing = $true; durationMs = 1; positionMs = 0 } }\n"
        FakePhone.status = 401
        self.assertIn("refused the token", self.run_script(song + f"Start-Loop {self.config} -Once"))
        FakePhone.status = 404
        self.assertIn("too old", self.run_script(song + f"Start-Loop {self.config} -Once"))
        gone = "@{ Ip = '127.0.0.1'; Port = 1; Token = 'x' }"
        self.assertIn("Can't reach the phone", self.run_script(song + f"Start-Loop {gone} -Once"))

    def test_decides_what_is_news(self):
        out = self.run_script("""
            $a = @{ title = 'T'; artist = 'A'; playing = $true; positionMs = 1000; durationMs = 9 }
            function With($key, $value) { $b = $a.Clone(); $b[$key] = $value; $b }
            $p = With playing $false
            (Test-News $null $a 0), (Test-News $a (With positionMs 4100) 3), (Test-News $a (With positionMs 60000) 3),
            (Test-News $a (With playing $false) 0), (Test-News $a (With title 'U') 0), (Test-News $a $a 15), (Test-News $p $p 15 $false), (Test-News $p $p 60 $false) -join ' '
            $t = [DateTimeOffset]::Now
            (Get-Position 1000 9000 $true $t.AddSeconds(-2) $t), (Get-Position 1000 9000 $false $t.AddSeconds(-2) $t),
            (Get-Position 1000 9000 $true $t.AddSeconds(-60) $t), (Get-Position 1000 9000 $true ([DateTimeOffset]::MinValue) $t) -join ' '
            (Test-Spotify 'Spotify.exe'), (Test-Spotify 'SpotifyAB.SpotifyMusic_zpdnekdrzrea0!Spotify'), (Test-Spotify 'chrome.exe'), (Test-Spotify 'NotSpotify.exe') -join ' '
        """).splitlines()
        self.assertEqual(out[0], "True False True True True True False True")
        self.assertEqual(out[1], "3000 1000 9000 1000")
        self.assertEqual(out[2], "True True False False")

    def test_covers_fit_into_one_message(self):
        out = self.run_script("""
            Add-Type -AssemblyName System.Drawing
            $b = New-Object Drawing.Bitmap 900, 900
            $r = New-Object Random 1
            for ($y = 0; $y -lt 900; $y += 6) { for ($x = 0; $x -lt 900; $x += 6) {
                $c = [Drawing.Color]::FromArgb($r.Next(256), $r.Next(256), $r.Next(256))
                for ($i = 0; $i -lt 6; $i++) { for ($j = 0; $j -lt 6; $j++) { if (($i + $j) % 3 -eq 0) { $b.SetPixel($x + $i, $y + $j, $c) } } } } }
            $s = New-Object IO.MemoryStream
            $b.Save($s, [Drawing.Imaging.ImageFormat]::Png); $s.Position = 0
            $j = ConvertTo-Cover $s
            "$($j.Length -le 45000) $($j[0]) $($j[1])"
        """)
        self.assertEqual(out, "True 255 216")


if __name__ == "__main__":
    unittest.main()
