"""Loopback-only test server for PythonMixIntegrationTest. All audio is synthetic silence."""
from pathlib import Path
import shutil
import sys
import time

from library import Library
from server import Handler, MixServer
from test_server import fixture


class Interrupted(Handler):
    def send_audio(self, source, start, remaining):
        work = self.server.library.root.parent
        rate = self.path.split("/")[-1]
        with (work / "requests").open("a", encoding="ascii") as output:
            output.write(f"{rate} {start} {'resume' if self.headers.get('If-Range') else 'new'}\n")
        if start:
            return super().send_audio(source, start, remaining)
        # Hold the first song after ~10s and the second after ~4s. The app must hand
        # both to the player before the test lets the server complete either one.
        n = 393216 if rate == "320" else 131072
        super().send_audio(source, 0, n)
        until = time.monotonic() + 20
        while not (work / "release").exists() and time.monotonic() < until:
            time.sleep(0.02)
        if rate == "256":
            self.close_connection = True
        else:
            super().send_audio(source, n, remaining - n)


def main(work):
    if not all(shutil.which(exe) for exe in ("openssl", "ffmpeg", "ffprobe")):
        print("missing tools", flush=True)
        return
    root = work / "library"
    root.mkdir()
    fixture(root / "direct.mp3", "Orizont", 65, "libmp3lame")
    fixture(root / "video.mp4", "Umbre", 65, "aac")
    with MixServer(Library(root, work / "state"), "127.0.0.1", 0) as server:
        server.RequestHandlerClass = Interrupted
        print(server.code, flush=True)
        server.serve_forever()


if __name__ == "__main__":
    main(Path(sys.argv[1]))
