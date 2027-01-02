"""Harmony Online Mix. Serve a local music folder on your phone or over your private network."""
from __future__ import annotations

import argparse
from functools import lru_cache
import hashlib
import hmac
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
import ipaddress
import json
from pathlib import Path
import re
import secrets
import shutil
import socket
import ssl
import subprocess
import sys
import threading

from library import BITRATES, Library

LAN = tuple(ipaddress.ip_network(net) for net in ("192.168.0.0/16", "10.0.0.0/8", "172.16.0.0/12"))


def lan_addresses() -> list[str]:
    try:
        rows = socket.getaddrinfo(socket.gethostname(), None, socket.AF_INET, socket.SOCK_STREAM)
    except OSError:
        return []
    addresses = {row[4][0] for row in rows}
    return sorted(host for host in addresses if any(ipaddress.IPv4Address(host) in network for network in LAN))


def interactive_setup() -> tuple[Path, str]:
    print("Harmony Online Mix | Python MP3\n")
    print("Alege dosarul cu muzica ta. Poti trage dosarul in fereastra si apoi apasa Enter.")
    folder = input("Dosar: ").strip().strip('"')
    if not folder or not Path(folder).is_dir():
        raise ValueError("Dosarul nu a fost gasit.")
    print("Alege adresa IPv4 a calculatorului din reteaua telefonului.")
    addresses = lan_addresses()
    for index, address in enumerate(addresses):
        print(f"  {index + 1}. {address}")
    choice = input("Numarul din lista sau adresa IPv4: ").strip()
    if choice.isdigit() and 0 < int(choice) <= len(addresses):
        choice = addresses[int(choice) - 1]
    return Path(folder), choice


def file_digest(path: Path) -> str:
    stat = path.stat()
    return _digest(path, stat.st_mtime_ns, stat.st_size)


@lru_cache(maxsize=512)
def _digest(path: Path, modified_ns: int, size: int) -> str:
    """Reuse the digest from the lookup for the GET and any restarts of that transfer."""
    with path.open("rb") as source:
        return hashlib.file_digest(source, "sha256").hexdigest()


class Handler(BaseHTTPRequestHandler):
    server: MixServer
    protocol_version = "HTTP/1.1"

    def log_message(self, format, *args):
        # Never log the request body, connection code, addresses or track identifiers.
        pass

    def reply(self, status: int, data: dict | None = None) -> None:
        body = json.dumps(data).encode() if data is not None else b""
        self.send_response(status)
        self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(body)))
        self.send_header("Cache-Control", "no-store")
        self.send_header("Connection", "close")
        self.end_headers()
        if body:
            self.wfile.write(body)

    def authorized(self) -> bool:
        supplied = self.headers.get("Authorization", "").encode()
        if hmac.compare_digest(supplied, f"Bearer {self.server.token}".encode()):
            return True
        self.reply(401)
        return False

    def do_POST(self):
        try:
            length = int(self.headers.get("Content-Length", "0"))
            if not 0 < length <= 8192 or self.headers.get("Transfer-Encoding"):
                return self.reply(400)
            # Consume a bounded body before closing. A reset during a POST would hide a 401
            # from the phone and turn an invalid pairing into a spurious network failure.
            body = self.rfile.read(length)
            if not self.authorized():
                return
            if self.path != "/v1/resolve":
                return self.reply(404)
            query = json.loads(body)
            artist, title = query["artist"], query["title"]
            duration = query.get("durationMs", 0)
            bitrate = query["bitrateKbps"]
            if not all(isinstance(s, str) and 0 < len(s.strip()) <= 512 for s in (artist, title)):
                return self.reply(400)
            if type(bitrate) is not int or bitrate not in BITRATES or type(duration) is not int or duration < 0:
                return self.reply(400)
        except (ValueError, KeyError, TypeError, RecursionError):
            return self.reply(400)
        recording = self.server.library.match(artist, title, duration, bitrate)
        if recording is None:
            return self.reply(404)
        try:
            path = self.server.library.render(recording.identifier, bitrate)
            track = recording.track
            data = {
                "id": recording.identifier, "artist": track.artist, "title": track.title,
                "durationMs": track.duration_ms, "bitrateKbps": bitrate,
                "sizeBytes": path.stat().st_size, "sha256": file_digest(path),
            }
        except FileNotFoundError:
            return self.reply(404)
        except (subprocess.SubprocessError, ValueError):
            return self.reply(422)
        except OSError:
            return self.reply(503)
        self.reply(200, data)

    def do_GET(self):
        if not self.authorized():
            return
        if self.path == "/v1/status":
            return self.reply(200, {"version": 1, "songs": len(self.server.library.recordings)})
        matched = re.fullmatch(r"/v1/audio/([a-f0-9]{64})/(256|320)", self.path)
        if not matched:
            return self.reply(404)
        identifier, rate = matched.groups()
        try:
            path = self.server.library.render(identifier, int(rate))
            size = path.stat().st_size
            tag = f'"{file_digest(path)}"'
            source = path.open("rb")
        except (KeyError, FileNotFoundError):
            return self.reply(404)
        except (subprocess.SubprocessError, ValueError):
            return self.reply(422)
        except OSError:
            return self.reply(503)
        with source:
            requested = self.headers.get("Range")
            if self.headers.get("If-Range", tag) != tag:
                requested = None
            start, end = 0, size - 1
            if requested is not None:
                interval = re.fullmatch(r"bytes=([0-9]{1,15})-([0-9]{0,15})", requested)
                if interval:
                    start = int(interval.group(1))
                    if interval.group(2):
                        end = min(int(interval.group(2)), end)
                if not interval or start > end:
                    self.send_response(416)
                    self.send_header("Content-Range", f"bytes */{size}")
                    self.send_header("Content-Length", "0")
                    self.end_headers()
                    return
            self.send_response(206 if requested else 200)
            self.send_header("Content-Type", "audio/mpeg")
            self.send_header("Content-Length", str(end - start + 1))
            self.send_header("Accept-Ranges", "bytes")
            self.send_header("Cache-Control", "private, no-store")
            self.send_header("ETag", tag)
            if requested:
                self.send_header("Content-Range", f"bytes {start}-{end}/{size}")
            self.end_headers()
            self.send_audio(source, start, end - start + 1)

    def send_audio(self, source, start: int, remaining: int):
        source.seek(start)
        while remaining:
            chunk = source.read(min(65536, remaining))
            if not chunk:
                self.close_connection = True
                break
            self.wfile.write(chunk)
            remaining -= len(chunk)


def certificate(state: Path, host: str) -> tuple[ssl.SSLContext, str]:
    cert = state / f"{host}.crt"
    key = state / f"{host}.key"
    if not cert.exists() or not key.exists():
        subprocess.run([
            "openssl", "req", "-x509", "-newkey", "rsa:2048", "-nodes", "-days", "825",
            "-subj", "/CN=Harmony Online Mix", "-addext", f"subjectAltName=IP:{host}",
            "-keyout", str(key), "-out", str(cert),
        ], check=True, capture_output=True)
    context = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
    context.minimum_version = ssl.TLSVersion.TLSv1_2
    context.load_cert_chain(cert, key)
    fingerprint = hashlib.sha256(ssl.PEM_cert_to_DER_cert(cert.read_text())).hexdigest()
    return context, fingerprint


class MixServer(ThreadingHTTPServer):
    """Only serve the explicitly selected interface. Pair by copying a single private code."""
    daemon_threads = True

    def __init__(self, library: Library, host: str, port: int):
        ip = ipaddress.IPv4Address(host)
        if not ip.is_loopback and not any(ip in net for net in LAN):
            raise ValueError("Use 127.0.0.1 on this device or a private IPv4 address on your network")
        self.library = library
        self.slots = threading.BoundedSemaphore(12)
        self.context, fingerprint = certificate(library.state, host)
        token_file = library.state / "access-token"
        if not token_file.exists():
            with token_file.open("x", encoding="ascii") as output:
                output.write(secrets.token_hex(16))
        self.token = token_file.read_text(encoding="ascii").strip()
        if not re.fullmatch("[a-f0-9]{32}", self.token):
            raise ValueError("Invalid access-token file")
        super().__init__((host, port), Handler)
        self.code = f"{host}:{self.server_port}/{fingerprint}/{self.token}"

    def get_request(self):
        raw, address = super().get_request()
        raw.settimeout(15)
        return self.context.wrap_socket(raw, server_side=True, do_handshake_on_connect=False), address

    def process_request(self, request, client_address):
        if not self.slots.acquire(blocking=False):
            self.shutdown_request(request)
            return
        try:
            super().process_request(request, client_address)
        except Exception:
            self.slots.release()
            raise

    def process_request_thread(self, request, client_address):
        try:
            super().process_request_thread(request, client_address)
        finally:
            self.slots.release()

    def handle_error(self, request, client_address):
        if not isinstance(sys.exception(), (ConnectionError, ssl.SSLError, socket.timeout)):
            super().handle_error(request, client_address)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("folder", nargs="?", type=Path, help="Local music folder with artist and title tags")
    parser.add_argument("--setup", action="store_true", help="Choose the music folder and PC address interactively")
    parser.add_argument("--host", default="127.0.0.1", help="Local IPv4 interface. Default: this device only")
    parser.add_argument("--port", type=int, default=8765)
    parser.add_argument("--state-dir", type=Path, help="Private index, pairing and conversion cache directory")
    args = parser.parse_args()
    if sys.version_info < (3, 11):
        parser.error("Use Python 3.11 or newer")
    for program in ("ffprobe", "ffmpeg", "openssl"):
        if not shutil.which(program):
            parser.error(f"{program} must be on PATH")
    try:
        if args.setup:
            args.folder, args.host = interactive_setup()
        if args.folder is None:
            parser.error("Choose a music folder or run with --setup")
        if args.state_dir is None:
            folder_id = hashlib.sha256(str(args.folder.resolve(strict=True)).encode()).hexdigest()[:16]
            args.state_dir = Path.home() / ".harmony-online-mix" / folder_id
        args.state_dir.mkdir(mode=0o700, parents=True, exist_ok=True)
        print("Indexez fisierele locale...", flush=True)
        library = Library(args.folder, args.state_dir)
        print(f"Piese indexate: {len(library.recordings)}. Fisiere omise: {library.skipped}.")
        if not library.recordings:
            parser.error("Nu am gasit piese cu artist si titlu. Verifica dosarul sau foloseste numele Artist - Titlu.")
        with MixServer(library, args.host, args.port) as server:
            if args.host.startswith("127."):
                print("Serverul accepta conexiuni doar de pe acest dispozitiv.")
            print("In Harmony, deschide Setari > Mixuri > Server Python. Copiaza codul privat de mai jos.", flush=True)
            print(server.code, flush=True)
            print("Lasa aceasta fereastra deschisa in timpul redarii. Oprire cu Ctrl+C.", flush=True)
            server.serve_forever()
    except KeyboardInterrupt:
        pass
    except (ValueError, OSError, EOFError, subprocess.SubprocessError) as error:
        parser.error(str(error))


if __name__ == "__main__":
    main()
