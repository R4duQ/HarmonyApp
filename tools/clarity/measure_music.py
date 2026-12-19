"""Summarise integrated loudness, true peak and transient changes in the musical fixtures.

python tools/clarity/measure_music.py <fixture folder> <render folder> <new report.json>
Requires NumPy and an ffmpeg build with the ebur128 filter on PATH.
"""
import argparse
import json
import re
import statistics
import subprocess
import wave
from pathlib import Path

import numpy as np


def levels(path):
    report = subprocess.run(
        ["ffmpeg", "-hide_banner", "-nostats", "-i", str(path),
         "-af", "ebur128=peak=true:framelog=verbose", "-f", "null", "-"],
        stderr=subprocess.PIPE, check=True, text=True, errors="replace"
    ).stderr.rsplit("Summary:", 1)[-1]

    def read(key):
        return float(re.search(key + r":\s*([-0-9.]+)", report)[1])

    return {"LUFS": read("I"), "dBTP": read("Peak"), "LRA": read("LRA")}


def envelope(path):
    with wave.open(str(path), "rb") as src:
        assert src.getnchannels() == 2 and src.getframerate() == 48000
        width = src.getsampwidth()
        assert width in (2, 3)
        data = np.frombuffer(src.readframes(src.getnframes()), "u1").reshape(-1, width).astype("i4")
    pcm = (data[:, 0] | (data[:, 1] << 8))
    if width == 3:
        pcm |= data[:, 2] << 16
    x = (pcm << (32 - width * 8)).astype("f8") / (2 ** 31)
    # 10 ms windows with independent channel powers, never L+R.
    windows = x.reshape(-1, 960)
    rms = 10 * np.log10(np.maximum(np.mean(windows ** 2, axis=1), 1e-14))
    peak = 20 * np.log10(np.maximum(np.max(np.abs(windows), axis=1), 1e-7))
    return rms, peak


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    for key in ("lab", "renders", "report"):
        parser.add_argument(key, type=Path)
    args = parser.parse_args()
    cases = json.loads((args.lab / "cazuri.json").read_text(encoding="utf-8-sig"))["cazuri"]
    sources = {}
    records = []
    for case in cases:
        key = case["id"]
        if not key.startswith(("keys_", "sustain_", "rhythm_")):
            continue
        name = case["intrare"]
        if name not in sources:
            ref = args.lab / "wav-48000" / name
            sources[name] = levels(ref), envelope(ref)
        initial, (r0, p0) = sources[name]
        output = args.renders / (key + ".wav")
        final = levels(output)
        r1, p1 = envelope(output)
        attacks = (np.diff(r0, prepend=-140) > 5) & (r0 > -40)
        delta = np.round(p1[attacks] - p0[attacks], 4)
        records.append(dict(
            id=key, source=initial, output=final,
            changeLU=round(final["LUFS"] - initial["LUFS"], 2),
            rms10msChangePercentilesDb=np.round(np.percentile((r1-r0)[r0 > -55], [5, 50, 95]), 3).tolist(),
            onsets=int(np.sum(attacks)),
            medianOnsetPeakChangeDb=round(float(np.median(delta)), 3) if len(delta) else None,
        ))
    assert len(records) == 15
    differences = [abs(r["changeLU"]) for r in records]
    summary = dict(medianAbsLU=statistics.median(differences), maxAbsLU=max(differences),
                   maxDbTP=max(r["output"]["dBTP"] for r in records))
    print(summary)
    for r in records:
        print(r["id"], r["changeLU"], r["medianOnsetPeakChangeDb"])
    with args.report.open("x", encoding="utf-8") as file:
        json.dump({"summary": summary, "measurements": records}, file, indent=2, allow_nan=False)


if __name__ == "__main__":
    main()
