"""Prepare one private, staged recording requested by Harmony."""
import os
from pathlib import Path
import subprocess
import sys


def matching_mp3(source: Path, bitrate: int, duration_ms: int) -> bool:
    """Check all the frames before passing through a CBR file unchanged."""
    indexes = {256: 13, 320: 14}
    rates = (44100, 48000, 32000)
    size = source.stat().st_size
    if not 128 < size <= 64 * 1024 * 1024:
        return False
    with source.open("rb") as audio:
        tag = audio.read(10)
        offset = 0
        if tag.startswith(b"ID3"):
            if len(tag) != 10 or any(value > 127 for value in tag[6:]):
                return False
            for value in tag[6:]:
                offset = (offset << 7) | value
            offset += 10
        if offset > 128 * 1024 or abs((size - offset) * 8 // bitrate - duration_ms) > 2000:
            return False
        frames = 0
        while offset < size:
            audio.seek(offset)
            header = audio.read(4)
            if header.startswith(b"TAG") and size - offset == 128:
                return frames > 0
            if len(header) != 4 or header[0] != 255 or header[1] & 254 != 250:
                return False
            rate = (header[2] >> 2) & 3
            if header[2] >> 4 != indexes[bitrate] or rate == 3:
                return False
            offset += 144000 * bitrate // rates[rate] + ((header[2] >> 1) & 1)
            frames += 1
        return offset == size and frames > 0


def main():
    encoder, input_path, output_path, kbps, duration_ms, background = sys.argv[1:]
    source, output = Path(input_path), Path(output_path)
    bitrate = int(kbps)
    if bitrate not in (256, 320):
        raise ValueError("Unsupported bitrate")
    if background == "1" and hasattr(os, "nice"):
        try:
            os.nice(6)
        except OSError:
            pass
    if matching_mp3(source, bitrate, int(duration_ms)):
        source.replace(output)
        return
    command = [
        encoder, "-nostdin", "-v", "error", "-xerror",
        "-protocol_whitelist", "file",
        "-format_whitelist", "mp3,flac,wav,aac,aiff,mov,ogg,matroska,asf,dsf,dsdiff,ac3,eac3",
        "-threads", "1", "-i", str(source), "-map", "0:a:0", "-map_metadata", "-1", "-map_chapters", "-1",
        "-vn", "-c:a", "libmp3lame", "-b:a", f"{bitrate}k", "-ar", "44100", "-ac", "2",
        "-t", "1600", "-fs", str(64 * 1024 * 1024), "-f", "mp3", str(output),
    ]
    env = os.environ.copy()
    if "HARMONY_FFMPEG_LD" in env:
        env["LD_LIBRARY_PATH"] = env.pop("HARMONY_FFMPEG_LD")
    env.pop("PYTHONHOME", None)
    if os.name == "posix":
        # Keep the same PID so Harmony can cancel the encoder with the worker.
        os.execve(encoder, command, env)
    subprocess.run(command, env=env, check=True)


if __name__ == "__main__":
    main()
