"""Verify aligned 24-bit renders, effective controls and same-input device parity.

Usage: python verify_matrix.py <Windows output> <Android output> <new report.json>
Uses the 48 kHz Harmony Clarity Lab cases. Requires NumPy.
"""
import argparse
import hashlib
import json
from pathlib import Path
import wave

import numpy as np


def read(path):
    with wave.open(str(path), "rb") as src:
        assert src.getsampwidth() == 3 and src.getframerate() == 48000
        x = np.frombuffer(src.readframes(src.getnframes()), "u1")
        x = x.reshape(-1, src.getnchannels(), 3).astype("i4")
    return ((x[..., 0] << 8) | (x[..., 1] << 16) | (x[..., 2] << 24)).astype("f8") / (2 ** 31)


def details(folder):
    data = json.loads((folder / "measurements.json").read_text(encoding="utf-8-sig"))
    info = {r["id"]: r for r in data["results"]}
    assert len(info) == len(data["results"])
    for key, row in info.items():
        assert row["input"] == row["output"] and row["clipped"] == 0, key
        assert row["firstOutput"] == row["latency"], key
        if key.startswith("impuls_"):
            assert row["padding"] == (96 if row["mode"] == 1 else 1008), key
        if key in {"aux_comutare", "automatizare", "bypass"}:
            assert row["variableBlocksVerified"], key
    return info


def timing(info):
    active = [r for r in info.values() if r["latency"] > 0]
    def median(key):
        return round(float(np.median([r[key] for r in active])), 4)

    return dict(blocks=sum(r["blocks"] for r in active),
                overruns=sum(r["overruns"] for r in active),
                medianP95us=median("p95us"), medianP99us=median("p99us"),
                worstP99us=max(r["p99us"] for r in active),
                maxBlockUs=max(r["maxUs"] for r in active),
                cpuPctByMode={key: round(4.8*info[key]["cpuMs"] / info[key]["input"] * 1000, 3)
                              for key in info if key.startswith(("keys_", "sustain_", "rhythm_"))
                              and info[key].get("cpuMs") is not None})


def response(x, frequencies):
    y = x[-48000:, 0]
    time = np.arange(len(y)) / 48000
    window = np.hanning(len(y))
    return np.array([20 * np.log10(abs(np.sum(window * y * np.exp(-2j*np.pi*time*f))))
                     for f in frequencies])


def resonance(x):
    # RMS energy around the sustained 3 kHz partial relative to neighbouring
    # pink noise, excluding the tone's spectral skirt and the onset/offset.
    y = x[52800:187200]
    power = np.sum(abs(np.fft.rfft(y * np.hanning(len(y))[:, None], axis=0)) ** 2, axis=1)
    f = np.fft.rfftfreq(len(y), 1 / 48000)
    def energy(low, high):
        return 10 * np.log10(np.sum(power[(f >= low) & (f < high)]))
    return energy(2960, 3040) - (energy(1800, 2400) + energy(3750, 4800)) / 2


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--allow-rounding", action="store_true",
                        help="Also accept at most one 24-bit step on ≤0.01%% of samples per WAV. "
                             "Always report the exact mismatches.")
    for key in ("windows", "android", "report"):
        parser.add_argument(key, type=Path)
    opt = parser.parse_args()
    pc, phone = details(opt.windows), details(opt.android)
    assert set(pc) == set(phone)
    sums, mismatches, errors = {}, [], {}
    total_samples = 0
    for key in sorted(pc):
        for field in ("input", "output", "latency", "firstOutput", "padding", "mode", "quality",
                      "analysisTicks", "eqTicks", "active", "side", "variableBlocksVerified"):
            assert pc[key][field] == phone[key][field], (key, field)
        name = key + ".wav"
        a, b = [hashlib.sha256((folder / name).read_bytes()).hexdigest()
                for folder in (opt.windows, opt.android)]
        sums[key] = a
        with wave.open(str(opt.windows / name), "rb") as wav:
            assert wav.getnframes() == pc[key]["output"] + pc[key]["padding"], key
            samples = wav.getnframes() * wav.getnchannels()
            total_samples += samples
        if a != b:
            mismatches.append(key)
            left, right = read(opt.windows / name), read(opt.android / name)
            assert left.shape == right.shape, key
            delta = left - right
            count = int(np.count_nonzero(delta))
            maximum = int(np.max(abs(delta)) * (2 ** 23))
            db = round(float(10 * np.log10(np.mean(delta**2))), 4) if count else None
            errors[key] = dict(samples=samples, differentSamples=count, maxSteps=maximum, rmsDbFS=db,
                               androidSHA256=b, roundingOnly=(0 < count * 10000 <= samples and maximum == 1))

    def signal(key):
        return read(opt.windows / (key + ".wav"))

    for k in ("off", "limite_egale", "bias_min_boost0", "bias_max_boost0",
              "brighten_min_boost0", "brighten_max_boost0"):
        assert sums[k] == sums["zero"], k
    for k in ("limite_boost", "bias_min_boost10", "bias_max_boost10",
              "brighten_min_boost10", "brighten_max_boost10"):
        assert sums[k] == sums["boost_plus10"], k
    assert np.all(signal("stanga")[:, 1] == 0) and np.all(signal("dreapta")[:, 0] == 0)
    assert np.all(signal("aux_fara_scurgeri") == 0) and sums["aux_a"] != sums["aux_b"]
    assert pc["bias_activ_min"]["bias"] < pc["bias_activ_max"]["bias"]
    assert pc["brighten_activ_min"]["brightness"] < pc["brighten_activ_max"]["brightness"]
    assert pc["antifaza"]["active"]
    assert np.array_equal(signal("activ_stereo")[:, 0], signal("antifaza")[:, 0])
    frequencies = [100, 1000, 8000]
    levels = response(signal("zero"), frequencies)
    tones = {k: (response(signal(k), frequencies) - levels).round(5).tolist()
             for k in ("gain_3", "boost_minus10", "boost_plus10", "limite_interior", "limite_exterior")}
    assert np.allclose(tones["gain_3"], 3.0, atol=0.001)
    assert tones["boost_plus10"][0] > tones["boost_plus10"][1]
    assert tones["boost_minus10"][0] < tones["boost_minus10"][1]
    amounts = [0, 25, 50, 100, 150, 200]
    r = np.array([np.diff(response(signal(f"recover_{v}"), (590, 739.41)))[0] for v in amounts])
    t = np.array([resonance(signal(f"tame_{v}")) for v in amounts])
    assert np.all(np.diff(r) > 0) and np.all(np.diff(t) < 0)
    result = dict(count=len(pc), byteIdentical=len(pc)-len(mismatches), differences=mismatches,
                  samples=total_samples, differentSamples=sum(e["differentSamples"] for e in errors.values()),
                  maxSteps=max((e["maxSteps"] for e in errors.values()), default=0), errorByCase=errors,
                  frequenciesHz=frequencies, toneChangeDb=tones, amounts=amounts,
                  recoverRelativeDb=(r-r[0]).round(4).tolist(), tameRelativeDb=(t-t[0]).round(4).tolist(),
                  timing=dict(windows=timing(pc), android=timing(phone)))
    print(json.dumps(result, indent=2))
    result["windowsWavSHA256"] = sums
    with opt.report.open("x", encoding="utf-8") as file:
        json.dump(result, file, indent=2, allow_nan=False)
    if mismatches and not (opt.allow_rounding and all(e["roundingOnly"] for e in errors.values())):
        raise SystemExit("Audio differs, inspect the aligned comparison report")


if __name__ == "__main__":
    main()
