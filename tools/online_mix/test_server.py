"""Local-only protocol and conversion tests. FFmpeg generates silence, no music needed."""
from concurrent.futures import ThreadPoolExecutor
import hashlib
import http.client
import json
from pathlib import Path
import re
import ssl
import subprocess
import sys
import tempfile
import threading
import unittest
from unittest.mock import patch

from library import Library, direct_mp3, probe
from server import MixServer, _digest, interactive_setup


def fixture(path: Path, title: str, duration: int = 12, audio_codec: str = "flac"):
    command = [
        "ffmpeg", "-v", "error", "-nostdin", "-f", "lavfi", "-i", "anullsrc=r=44100:cl=stereo",
    ]
    if path.suffix == ".mp4":
        command += ["-f", "lavfi", "-i", "color=black:s=32x32:r=1", "-c:v", "mpeg4"]
    command += ["-t", str(duration), "-metadata", "artist=Ștefan Test", "-metadata", f"title={title}",
                "-c:a", audio_codec]
    if audio_codec == "libmp3lame":
        command += ["-b:a", "320k"]
    subprocess.run(command + [str(path)], check=True)


class ServerTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        tmp = tempfile.TemporaryDirectory()
        cls.addClassCleanup(tmp.cleanup)
        cls.folder = Path(tmp.name)
        cls.root = cls.folder / "library"
        cls.root.mkdir()
        fixture(cls.root / "source.flac", "Lumină")
        fixture(cls.root / "live.flac", "Lumină (Live)")
        fixture(cls.root / "direct.mp3", "Orizont", audio_codec="libmp3lame")
        fixture(cls.root / "video.mp4", "Umbre", audio_codec="aac")
        (cls.root / "bad.mp3").write_bytes(b"unfinished file")
        cls.state = cls.folder / "server"
        cls.library = Library(cls.root, cls.state)
        cls.server = MixServer(cls.library, "127.0.0.1", 0)
        cls.addClassCleanup(cls.server.server_close)
        worker = threading.Thread(target=cls.server.serve_forever, daemon=True)
        worker.start()
        cls.addClassCleanup(cls.server.shutdown)
        cls.context = ssl.create_default_context(cafile=str(cls.state / "127.0.0.1.crt"))

    def request(self, path, body=None, headers=None, token=None):
        client = http.client.HTTPSConnection("127.0.0.1", self.server.server_port, context=self.context, timeout=10)
        try:
            auth = {"Authorization": f"Bearer {self.server.token if token is None else token}"}
            client.request("GET" if body is None else "POST", path,
                           json.dumps(body).encode() if body is not None else None, auth | (headers or {}))
            response = client.getresponse()
            return response.status, response.headers, response.read()
        finally:
            client.close()

    def resolve(self, title="Lumina", artist="Stefan Test", rate=256, duration=12_000, expected=200):
        status, _, body = self.request("/v1/resolve", {
            "artist": artist, "title": title, "durationMs": duration, "bitrateKbps": rate,
        })
        self.assertEqual(expected, status)
        return json.loads(body) if body else None

    def test_authentication_and_server_identity(self):
        self.assertEqual(401, self.request("/v1/status", token="wrong")[0])
        self.assertEqual(401, self.request("/v1/resolve", {}, token="")[0])
        self.assertEqual(401, self.request("/v1/audio/not-a-file", token="")[0])
        status, _, data = self.request("/v1/status")
        self.assertEqual(200, status)
        self.assertEqual({"songs": 4, "version": 1}, json.loads(data))
        self.assertEqual(1, self.library.skipped)
        with self.assertRaises(ValueError):
            MixServer(self.library, "0.0.0.0", 0)
        self.assertEqual(404, self.request("/v1/audio/../../secret")[0])
        with MixServer(self.library, "127.0.0.1", 0) as second:
            self.assertEqual(self.server.code.split("/")[1:], second.code.split("/")[1:])

    def test_recording_checks(self):
        self.assertEqual("Lumină", self.resolve("Lumină (feat. Guest)")["title"])
        self.assertEqual("Lumină (Live)", self.resolve("Lumină - Live")["title"])
        self.resolve("Lumină (Acoustic)", expected=404)
        self.resolve(artist="Unknown", expected=404)
        self.resolve(duration=232_000, expected=404)
        self.resolve(rate=192, expected=400)
        self.resolve(rate=True, expected=400)
        self.resolve(duration=False, expected=400)
        self.resolve(title="https://invalid.example/path.mp3", expected=404)
        self.assertEqual(400, self.request("/v1/resolve", {"url": "file:///test"})[0])

    def test_mp3_direct_and_two_conversion_qualities(self):
        match = self.resolve("Orizont", rate=320)
        self.assertEqual(self.root / "direct.mp3", self.library.render(match["id"], 320))
        for rate in (256, 320):
            match = self.resolve(rate=rate)
            cached = self.library.render(match["id"], rate)
            self.assertEqual(rate, probe(cached).bitrate)
            self.assertEqual("Lumină", probe(cached).title)
            self.assertEqual(cached.stat().st_size, match["sizeBytes"])
            with patch("library.subprocess.run", side_effect=AssertionError("unexpected encoding")):
                self.assertEqual(match, self.resolve(rate=rate))

    def test_digest_is_shared_by_the_lookup_transfer_and_resume(self):
        _digest.cache_clear()
        with patch("server.hashlib.file_digest", wraps=hashlib.file_digest) as digest:
            match = self.resolve("Orizont", rate=320)
            path = f"/v1/audio/{match['id']}/320"
            self.assertEqual(200, self.request(path)[0])
            self.assertEqual(206, self.request(path, headers={"Range": "bytes=123-456"})[0])
            self.assertEqual(1, digest.call_count)

    def test_oversized_cover_is_removed_without_reencoding_the_mp3(self):
        with tempfile.TemporaryDirectory() as work:
            folder = Path(work)
            source = folder / "direct.mp3"
            data = (self.root / "direct.mp3").read_bytes()
            self.assertEqual(b"ID3", data[:3])
            tag = 0
            for byte in data[6:10]:
                tag = (tag << 7) | byte
            padded = tag + 192 * 1024
            length = bytes((padded >> shift) & 127 for shift in (21, 14, 7, 0))
            source.write_bytes(data[:6] + length + data[10:10 + tag] + bytes(padded - tag) + data[10 + tag:])
            self.assertFalse(direct_mp3(source, 320))
            library = Library(folder, folder / "state")
            recording = library.match("Stefan Test", "Orizont", 12_000, 320)
            result = library.render(recording.identifier, 320)
            self.assertTrue(direct_mp3(result, 320))
            self.assertLess(result.stat().st_size, source.stat().st_size - 128 * 1024)
            def packets(path):
                return subprocess.check_output(["ffmpeg", "-v", "error", "-i", str(path),
                                                "-map", "0:a", "-c", "copy", "-f", "md5", "-"])
            self.assertEqual(packets(source), packets(result))

    def test_windows_setup_and_normal_command_line(self):
        with patch("server.lan_addresses", return_value=["192.168.10.2", "10.0.0.5"]), \
                patch("builtins.input", side_effect=[f'"{self.root}"', "2"]), patch("builtins.print"):
            self.assertEqual((self.root, "10.0.0.5"), interactive_setup())
        with tempfile.TemporaryDirectory() as state:
            process = subprocess.Popen([
                sys.executable, "-B", str(Path(__file__).with_name("server.py")),
                str(self.root), "--state-dir", state, "--port", "0",
            ], stdout=subprocess.PIPE, stderr=subprocess.PIPE, text=True)
            try:
                # The CLI prints the private code exactly once. Never echo it into a test report.
                for _ in range(5):
                    code = process.stdout.readline().strip()
                    if re.fullmatch(r"127\.0\.0\.1:\d+/[a-f0-9]{64}/[a-f0-9]{32}", code):
                        break
                else:
                    self.fail("Server did not return a local pairing code")
                address, pin, token = code.split("/")
                context = ssl.create_default_context(cafile=str(Path(state) / "127.0.0.1.crt"))
                client = http.client.HTTPSConnection(address, context=context, timeout=5)
                try:
                    client.connect()
                    self.assertTrue(hashlib.sha256(client.sock.getpeercert(binary_form=True)).hexdigest() == pin)
                    client.request("GET", "/v1/status", headers={"Authorization": f"Bearer {token}"})
                    self.assertEqual({"songs": 4, "version": 1}, json.loads(client.getresponse().read()))
                finally:
                    client.close()
            finally:
                process.terminate()
                process.communicate(timeout=10)

    def test_concurrent_conversion_of_video_and_integrity(self):
        with ThreadPoolExecutor(max_workers=4) as threads:
            results = list(threads.map(lambda _: self.resolve("Umbre"), range(4)))
        self.assertTrue(all(result == results[0] for result in results))
        match = results[0]
        status, headers, audio = self.request(f"/v1/audio/{match['id']}/256")
        self.assertEqual(200, status)
        self.assertEqual("audio/mpeg", headers["Content-Type"])
        self.assertEqual(match["sizeBytes"], len(audio))
        self.assertEqual(match["sha256"], hashlib.sha256(audio).hexdigest())
        self.assertEqual(1, len(list(self.library.cache.glob(f"{match['id']}-*.mp3"))))

    def test_range_resume_and_changed_file(self):
        match = self.resolve()
        path = f"/v1/audio/{match['id']}/256"
        _, full_headers, full = self.request(path)
        status, headers, first = self.request(path, headers={"Range": "bytes=0-999"})
        self.assertEqual(206, status)
        self.assertEqual(f"bytes 0-999/{len(full)}", headers["Content-Range"])
        status, _, rest = self.request(path, headers={"Range": "bytes=1000-", "If-Range": full_headers["ETag"]})
        self.assertEqual(206, status)
        self.assertEqual(full, first + rest)
        self.assertEqual(416, self.request(path, headers={"Range": "bytes=999999999-"})[0])
        status, _, reset = self.request(path, headers={"Range": "bytes=1000-", "If-Range": '"changed"'})
        self.assertEqual(200, status)
        self.assertEqual(full, reset)

    def test_changed_source_and_reindex(self):
        with tempfile.TemporaryDirectory() as work:
            folder = Path(work)
            source = folder / "test.flac"
            fixture(source, "Nou")
            library = Library(folder, folder / "state")
            item = library.match("Ștefan Test", "Nou", 12_000, 256)
            with patch("library.probe", side_effect=AssertionError("unexpected rescan")):
                self.assertEqual(library.recordings, Library(folder, folder / "state").recordings)
            source.write_bytes(b"truncated")
            with self.assertRaises(FileNotFoundError):
                library.render(item.identifier, 256)
            self.assertEqual(0, len(Library(folder, folder / "state").recordings))


if __name__ == "__main__":
    unittest.main()
