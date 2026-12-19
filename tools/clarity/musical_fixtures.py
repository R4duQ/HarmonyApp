"""Make original deterministic musical passages for the Clarity test adapter.

Usage: python tools/clarity/musical_fixtures.py <new_folder>
Only requires NumPy. Writes synthetic 48 kHz stereo WAVs, never scans a library.
"""
import argparse
import json
import wave
from pathlib import Path

import numpy as np

RATE = 48000
DURATION = 12
TAU = np.pi * 2


def phrase(style):
    rng = np.random.default_rng(8149 + style)
    mix = np.zeros((RATE * DURATION, 2))

    def put(start, span, pan, signal):
        i = round(start * RATE)
        n = min(len(mix) - i, round(span * RATE))
        if n <= 0:
            return
        t = np.arange(n) / RATE
        fade = np.minimum(1, (n - np.arange(n)) / (0.008 * RATE))
        x = signal(t) * fade
        mix[i:i+n, 0] += x * np.sqrt((1 - pan) / 2)
        mix[i:i+n, 1] += x * np.sqrt((1 + pan) / 2)

    def pluck(t, hz):
        phase = TAU * hz * t
        return (1 - np.exp(-450 * t)) * (
            np.exp(-3.1 * t) * np.sin(phase)
            + 0.53 * np.exp(-5.4 * t) * np.sin(2.003 * phase)
            + 0.28 * np.exp(-7 * t) * np.sin(3.008 * phase)
            + 0.19 * np.exp(-9 * t) * np.sin(5.019 * phase)
            + 0.07 * np.exp(-14 * t) * np.sin(8.013 * phase)
        )

    def hat(t):
        noise = rng.normal(size=len(t)+1)
        return 0.085 * np.diff(noise) * np.exp(-36*t)

    def snare(t):
        return (0.31 * rng.normal(size=len(t)) + 0.5 * np.sin(190*TAU*t)) * np.exp(-17*t)

    def kick(t):
        return 1.6 * np.exp(-9*t) * np.sin(TAU*(48*t + 1.8*(1 - np.exp(-58*t))))

    beat = 0.5 if style != 1 else 0.375
    for i in range(round(DURATION / beat)):
        start = i * beat
        root = (110.0, 130.8128, 97.9989, 146.8324)[(i // 4) % 4]
        chord = (1, 1.1892 if (i // 4) % 4 in (0, 3) else 1.2599, 1.4983, 1.8877)
        if style != 1:
            for j, ratio in enumerate(chord):
                if i % 4 == 0:
                    f = root * ratio * 2
                    put(start, 4*beat+0.12, -0.75 + j*0.48,
                        lambda t: 0.21 * (1-np.exp(-6*t)) * np.exp(-0.88*t) *
                        (np.sin(TAU*f*t) + np.sin(TAU*(f+0.83)*t) + 0.35*np.sin(TAU*2*f*t)))
        if style != 2 or i % 4 == 0:
            put(start, beat, 0, lambda t: (0.55 if style != 2 else 0.28) * pluck(t, root * 0.5))
        if style != 1 or i % 2:
            for j in range(2):
                freq = root * chord[(i*3+j) % 4] * (4 if j else 2)
                vol = (0.27 if style == 1 else 0.52) * (1 if i % 3 else 0.68)
                put(start+beat*j/2, 1.15, 0.54 if j else -0.46, lambda t: vol * pluck(t, freq))
        if style != 2:
            if i % 2 == 0 or i % 8 == 7:
                put(start, 0.4, 0, kick)
            if i % 4 in (1, 3):
                put(start, 0.31, 0.14, snare)
            for j in range(4 if style == 1 else 2):
                put(start+beat*j/(4 if style == 1 else 2), 0.14, -0.38+j*0.20, hat)
    # Slow dynamics and a quiet ending make gross level pumping easier to detect.
    t = np.arange(len(mix)) / RATE
    mix *= (0.8 - 0.18 * np.cos(t * TAU / 6))[:, None]
    mix[-RATE:] *= np.linspace(1, 0, RATE)[:, None]
    return np.rint(mix * (0.61 * 32767 / np.max(np.abs(mix)))).astype("<i2")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("folder", type=Path)
    folder = parser.parse_args().folder
    audio = folder / "wav-48000"
    audio.mkdir(parents=True, exist_ok=False)
    cases = []
    for i, name in enumerate(("keys", "rhythm", "sustain")):
        path = audio / (name + ".wav")
        with wave.open(str(path), "wb") as stream:
            stream.setparams((2, 2, RATE, 0, "NONE", "NONE"))
            stream.writeframes(phrase(i).tobytes())
        for mode, quality in (("Standard", "Normal"), ("Standard", "Better"), ("Standard", "Best"),
                              ("Live", "Normal"), ("Master", "Best")):
            cases.append(dict(id=f"{name}_{mode}_{quality}".lower(), intrare=path.name,
                              setari=dict(mod=mode, calitateRealtime=quality)))
    doc = dict(valoriImplicite=dict(activ=True, traseu="Realtime", recover=50, tame=50), cazuri=cases)
    (folder / "cazuri.json").write_text(json.dumps(doc, indent=2), encoding="utf-8")


if __name__ == "__main__":
    main()
