"""Index local recordings and serve one stable, seekable MP3 per quality."""
from __future__ import annotations

from collections import defaultdict
from concurrent.futures import ThreadPoolExecutor
from dataclasses import asdict, dataclass
import hashlib
import json
import math
import os
from pathlib import Path
import re
import subprocess
import tempfile
import threading
import time
import unicodedata

BITRATES = (256, 320)
MAX_BYTES = 64 * 1024 * 1024
CACHE_BYTES = 2 * 1024 * 1024 * 1024
EXTENSIONS = {
    ".aac", ".aif", ".aiff", ".alac", ".flac", ".m4a", ".m4v", ".mka",
    ".mkv", ".mov", ".mp3", ".mp4", ".ogg", ".opus", ".wav", ".webm", ".wma",
}
CREDIT = re.compile(r"\s+(?:feat\.?|ft\.?|featuring|with|cu|x|vs\.?)\s+|\s*[,&;]\s*", re.I)
GUEST = re.compile(r"[\[({](?:feat\.?|ft\.?|featuring|with|cu)\s+[^\])}]*[\])}]", re.I)


def normalized(text: str) -> str:
    text = unicodedata.normalize("NFD", text).lower()
    text = "".join(c for c in text if not unicodedata.category(c).startswith("M"))
    return " ".join("".join(c if c.isalnum() else " " for c in text).split())


def identity(artist: str, title: str) -> tuple[str, str]:
    # Only guest credits are discarded. Live, edit, remix and other versions matter.
    return normalized(CREDIT.split(artist, 1)[0]), normalized(GUEST.sub(" ", title))


@dataclass(frozen=True)
class Track:
    artist: str
    title: str
    album: str
    duration_ms: int
    bitrate: int
    sample_rate: int


@dataclass(frozen=True)
class Recording:
    path: Path
    stamp: str
    track: Track

    @property
    def identifier(self) -> str:
        return hashlib.sha256(f"{self.path}\0{self.stamp}".encode()).hexdigest()


def probe(path: Path) -> Track:
    result = subprocess.run([
        "ffprobe", "-v", "error", "-protocol_whitelist", "file",
        "-select_streams", "a:0", "-show_entries",
        "format=duration:format_tags=artist,title,album:stream=codec_name,bit_rate,sample_rate,duration:stream_tags=artist,title,album",
        "-of", "json", str(path),
    ], check=True, capture_output=True, timeout=20)
    data = json.loads(result.stdout)
    stream = data["streams"][0]
    container = data.get("format", {})
    tags = {k.lower(): v.strip() for item in (container, stream) for k, v in item.get("tags", {}).items()}
    fallback_artist, separator, fallback_title = path.stem.partition(" - ")
    artist = tags.get("artist") or (fallback_artist if separator else "")
    title = tags.get("title") or (fallback_title if separator else path.stem)
    seconds = float(stream.get("duration") or container.get("duration") or 0)
    if not all(identity(artist, title)) or not math.isfinite(seconds) or not 0 < seconds <= 1600:
        raise ValueError("Missing identity or unsupported duration")
    bitrate = round(int(stream.get("bit_rate", 0)) / 1000) if stream["codec_name"] == "mp3" else 0
    return Track(artist, title, tags.get("album", ""), round(seconds * 1000), bitrate, int(stream["sample_rate"]))


def stamp_for(path: Path) -> str:
    stat = path.stat()
    return f"{stat.st_size}-{stat.st_mtime_ns}"


def direct_mp3(path: Path, bitrate: int) -> bool:
    """Keep normal MP3s byte-identical. Large covers delay the first playable frame."""
    with path.open("rb") as source:
        header = source.read(10)
        if header.startswith(b"ID3"):
            if len(header) != 10 or any(b > 127 for b in header[6:]):
                return False
            size = 0
            for byte in header[6:]:
                size = (size << 7) | byte
            if size > 128 * 1024:
                return False
            source.seek(10 + size)
        else:
            source.seek(0)
        frame = source.read(4)
        return (len(frame) == 4 and frame[0] == 255 and frame[1] & 254 == 250
                and frame[2] >> 4 == (13 if bitrate == 256 else 14) and frame[2] & 12 != 12)


class Library:
    """The client can request indexed recordings only, never a path or a network URL."""

    def __init__(self, root: Path, state: Path):
        self.root = root.resolve(strict=True)
        self.state = state.resolve()
        if not self.root.is_dir() or self.root == self.state or self.root.is_relative_to(self.state):
            raise ValueError("Choose a music folder separate from the server state")
        self.cache = self.state / "audio"
        self.cache.mkdir(parents=True, exist_ok=True)
        self.by_name: dict[tuple[str, str], list[Recording]] = defaultdict(list)
        self.recordings: dict[str, Recording] = {}
        self.locks = [threading.Lock() for _ in range(32)]
        self.encoding = threading.BoundedSemaphore(2)
        self.cleanup = threading.Lock()
        self._scan()

    def _scan(self) -> None:
        index = self.state / "index.json"
        try:
            old = json.loads(index.read_text(encoding="utf-8"))
            if not isinstance(old, dict):
                old = {}
        except (OSError, ValueError):
            old = {}

        def read(path: Path) -> Recording | None:
            try:
                if path.is_symlink() or not path.is_file() or path.resolve() != path:
                    return None
                stamp = stamp_for(path)
                saved = old.get(str(path))
                if isinstance(saved, dict) and saved.get("stamp") == stamp:
                    try:
                        return Recording(path, stamp, Track(**saved["track"]))
                    except (KeyError, TypeError):
                        pass
                return Recording(path, stamp, probe(path))
            except (OSError, subprocess.SubprocessError, KeyError, ValueError, IndexError, TypeError):
                return None

        paths = sorted(p for p in self.root.rglob("*")
                       if p.suffix.lower() in EXTENSIONS and not p.is_relative_to(self.state))
        rows = {}
        with ThreadPoolExecutor(max_workers=4) as pool:
            for recording in pool.map(read, paths):
                if recording is None:
                    continue
                track = recording.track
                self.recordings[recording.identifier] = recording
                self.by_name[identity(track.artist, track.title)].append(recording)
                rows[str(recording.path)] = {"stamp": recording.stamp, "track": asdict(track)}
        self.skipped = len(paths) - len(rows)
        temporary = index.with_suffix(".tmp")
        temporary.write_text(json.dumps(rows, ensure_ascii=False), encoding="utf-8")
        temporary.replace(index)

    def match(self, artist: str, title: str, duration: int, bitrate: int) -> Recording | None:
        candidates = self.by_name.get(identity(artist, title), ())
        valid = [item for item in candidates if not duration or abs(item.track.duration_ms - duration) <= 4000]
        if not valid:
            return None
        return min(valid, key=lambda item: (
            abs(item.track.duration_ms - duration) if duration else 0,
            item.track.bitrate != bitrate,
            item.track.bitrate != 0,
        ))

    def render(self, identifier: str, bitrate: int) -> Path:
        recording = self.recordings[identifier]
        if bitrate not in BITRATES:
            raise ValueError("Unsupported MP3 bitrate")
        source, track = recording.path, recording.track
        if source.resolve() != source or stamp_for(source) != recording.stamp:
            raise FileNotFoundError("The library changed. Rescan before serving this file.")
        if (source.suffix.lower() == ".mp3" and track.bitrate == bitrate
                and source.stat().st_size <= MAX_BYTES and direct_mp3(source, bitrate)):
            return source

        target = self.cache / f"{identifier}-{bitrate}.mp3"
        # A tap and the queue can request the same recording at the same time.
        with self.locks[int(identifier[:2], 16) % len(self.locks)]:
            with self.cleanup:
                if target.is_file():
                    stat = target.stat()
                    if 0 < stat.st_size <= MAX_BYTES:
                        if time.time() - stat.st_mtime > 60:
                            os.utime(target)
                        return target
            with self.encoding, tempfile.TemporaryDirectory(dir=self.cache) as work:
                staged = Path(work) / "audio.mp3"
                audio = (["-c:a", "copy"] if track.bitrate == bitrate else
                         ["-c:a", "libmp3lame", "-b:a", f"{bitrate}k", "-ac", "2",
                          "-ar", str(track.sample_rate if track.sample_rate in (32000, 44100, 48000) else 44100)])
                command = [
                    "ffmpeg", "-nostdin", "-v", "error", "-xerror", "-protocol_whitelist", "file",
                    "-i", str(source), "-map", "0:a:0", "-map_metadata", "-1", "-map_chapters", "-1",
                    "-metadata", f"artist={track.artist}", "-metadata", f"title={track.title}",
                    "-metadata", f"album={track.album}", "-id3v2_version", "3",
                ]
                subprocess.run([*command, *audio, str(staged)], check=True, timeout=120, capture_output=True)
                if not direct_mp3(staged, bitrate) and track.bitrate == bitrate:
                    # A stream whose *average* bitrate matched may actually be variable-rate.
                    subprocess.run([*command, "-y", "-c:a", "libmp3lame", "-b:a", f"{bitrate}k",
                                    "-ac", "2", "-ar", "44100", str(staged)],
                                   check=True, timeout=120, capture_output=True)
                if (stamp_for(source) != recording.stamp or not 0 < staged.stat().st_size <= MAX_BYTES
                        or not direct_mp3(staged, bitrate)):
                    raise ValueError("Source changed or output exceeds the size limit")
                staged.replace(target)
            self._prune(target)
            return target

    def _prune(self, keep: Path) -> None:
        with self.cleanup:
            entries = []
            for item in self.cache.glob("*.mp3"):
                if not re.fullmatch(r"[a-f0-9]{64}-(256|320)\.mp3", item.name):
                    continue
                stat = item.stat()
                entries.append((stat.st_mtime, item, stat.st_size))
            used = sum(size for _, _, size in entries)
            for _, item, size in sorted(entries):
                if used <= CACHE_BYTES:
                    break
                if item == keep:
                    continue
                try:
                    item.unlink()
                    used -= size
                except OSError:
                    # An active Windows transfer holds its file open.
                    continue
