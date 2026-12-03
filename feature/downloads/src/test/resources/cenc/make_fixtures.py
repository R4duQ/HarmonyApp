#!/usr/bin/env python3
"""Builds the encrypted AC-4 test files from a clear one.

    python3 -I make_fixtures.py sample_ac4.mp4 OUT_DIR

The source is `sample_ac4.mp4` from AndroidX Media's test assets (Apache 2.0,
libraries/test_data/src/test/assets/media/mp4/). Its 19 AC-4 frames and its
dac4 box are packed into MP4 files encrypted the way Common Encryption
(ISO/IEC 23001-7) says, with the key below. FFmpeg's own decryption reads them
back to the same frames (see the test's notes), so they are checked against an
independent implementation, not only against Harmony's.
"""
import struct
import subprocess
import sys
from cryptography.hazmat.primitives.ciphers import Cipher, algorithms, modes

KEY = bytes.fromhex("00112233445566778899aabbccddeeff")
KID = bytes.fromhex("ffeeddccbbaa99887766554433221100")


def box(kind, body):
    return struct.pack(">I", 8 + len(body)) + kind.encode("latin-1") + body


def full(kind, version, flags, body):
    return box(kind, struct.pack(">I", (version << 24) | flags) + body)


def frames_and_dac4(path):
    packets = subprocess.check_output([
        "ffprobe", "-v", "error", "-select_streams", "a:0", "-show_entries", "packet=pos,size", "-of", "csv=p=0", path,
    ]).decode().split()
    data = open(path, "rb").read()
    frames = []
    for line in packets:
        size, pos = (int(x) for x in line.split(",")[:2])
        frames.append(data[pos:pos + size])
    i = data.find(b"dac4")
    size = struct.unpack(">I", data[i - 4:i])[0]
    return frames, data[i + 4:i - 4 + size]


def ctr(iv, data):
    return Cipher(algorithms.AES(KEY), modes.CTR(iv + bytes(16 - len(iv)))).encryptor().update(data)


def cbc(iv, data):
    return Cipher(algorithms.AES(KEY), modes.CBC(iv)).encryptor().update(data)


def encrypt(frame, scheme, index, clear_head):
    """Returns (encrypted frame, senc entry body)."""
    if scheme == "cenc":
        iv = struct.pack(">Q", 0x1000 + index * 7919)
        if clear_head:
            enc = frame[:8] + ctr(iv, frame[8:])
            return enc, iv + struct.pack(">HHI", 1, 8, len(frame) - 8)
        return ctr(iv, frame), iv
    # cbcs, 1:9 pattern, constant IV, whole sample as one subsample
    iv = CBCS_IV
    blocks = len(frame) // 16
    out = bytearray(frame)
    chain = [16 * b for b in range(0, blocks, 10)]
    enc = cbc(iv, b"".join(frame[s:s + 16] for s in chain))
    for n, s in enumerate(chain):
        out[s:s + 16] = enc[16 * n:16 * n + 16]
    return bytes(out), struct.pack(">HHI", 1, 0, len(frame))


CBCS_IV = bytes.fromhex("0f0e0d0c0b0a09080706050403020100")


def sinf(scheme):
    if scheme == "cenc":
        tenc = full("tenc", 0, 0, b"\x00\x00" + b"\x01\x08" + KID)
    else:
        tenc = full("tenc", 1, 0, b"\x00" + bytes([(1 << 4) | 9]) + b"\x01\x00" + KID + bytes([16]) + CBCS_IV)
    return box("sinf", box("frma", b"ac-4") + full("schm", 0, 0, scheme.encode() + struct.pack(">I", 0x10000)) + box("schi", tenc))


def senc(entries, subsamples):
    return full("senc", 0, 2 if subsamples else 0, struct.pack(">I", len(entries)) + b"".join(entries))


def sample_entry(dac4, scheme):
    fixed = bytes(6) + struct.pack(">H", 1) + bytes(8) + struct.pack(">HHI", 2, 16, 0) + struct.pack(">I", 48000 << 16)
    return box("enca", fixed + box("dac4", dac4) + sinf(scheme))


def moov(dac4, scheme, stbl_tables, mvex=b""):
    stsd = full("stsd", 0, 0, struct.pack(">I", 1) + sample_entry(dac4, scheme))
    stbl = box("stbl", stsd + stbl_tables)
    minf = box("minf", full("smhd", 0, 0, bytes(4)) + box("dinf", full("dref", 0, 0, struct.pack(">I", 1) + full("url ", 0, 1, b""))) + stbl)
    mdia = box("mdia", full("mdhd", 0, 0, bytes(8) + struct.pack(">II", 48000, 0) + bytes(4)) +
               full("hdlr", 0, 0, bytes(4) + b"soun" + bytes(12) + b"\x00") + minf)
    tkhd = full("tkhd", 0, 7, bytes(8) + struct.pack(">I", 1) + bytes(68))
    mvhd = full("mvhd", 0, 0, bytes(8) + struct.pack(">II", 1000, 0) + struct.pack(">IH", 0x10000, 0x100) + bytes(70) + struct.pack(">I", 2))
    pssh = full("pssh", 1, 0, bytes(16) + struct.pack(">I", 1) + KID + struct.pack(">I", 0))
    return box("moov", mvhd + pssh + box("trak", tkhd + mdia) + mvex)


FTYP = box("ftyp", b"mp42" + bytes(4) + b"mp42isom")


def plain(frames, dac4, scheme, clear_head=False):
    enc = [encrypt(f, scheme, i, clear_head) for i, f in enumerate(frames)]
    payload = b"".join(e for e, _ in enc)
    sizes = full("stsz", 0, 0, struct.pack(">II", 0, len(frames)) + b"".join(struct.pack(">I", len(f)) for f in frames))
    stts = full("stts", 0, 0, struct.pack(">III", 1, len(frames), 2048))
    stsc = full("stsc", 0, 0, struct.pack(">IIII", 1, 1, len(frames), 1))
    subsamples = scheme == "cbcs" or clear_head

    def build(offset):
        stco = full("stco", 0, 0, struct.pack(">II", 1, offset))
        return FTYP + moov(dac4, scheme, stts + stsc + sizes + stco + senc([s for _, s in enc], subsamples))

    head = build(0)
    head = build(len(head) + 8)
    return head + box("mdat", payload)


def fragmented(frames, dac4, scheme):
    mvex = box("mvex", full("trex", 0, 0, struct.pack(">IIIII", 1, 1, 2048, 0, 0)))
    empty = full("stts", 0, 0, bytes(4)) + full("stsc", 0, 0, bytes(4)) + full("stsz", 0, 0, bytes(8)) + full("stco", 0, 0, bytes(4))
    out = FTYP + moov(dac4, scheme, empty, mvex)
    for seq, start in enumerate(range(0, len(frames), 10)):
        part = frames[start:start + 10]
        enc = [encrypt(f, scheme, start + i, False) for i, f in enumerate(part)]

        def build(data_offset):
            trun = full("trun", 0, 0x201, struct.pack(">Ii", len(part), data_offset) + b"".join(struct.pack(">I", len(f)) for f in part))
            tfhd = full("tfhd", 0, 0x20000, struct.pack(">I", 1))
            traf = box("traf", tfhd + full("tfdt", 1, 0, struct.pack(">Q", start * 2048)) + trun + senc([s for _, s in enc], scheme == "cbcs"))
            return box("moof", full("mfhd", 0, 0, struct.pack(">I", seq + 1)) + traf)

        moof = build(0)
        moof = build(len(moof) + 8)
        out += moof + box("mdat", b"".join(e for e, _ in enc))
    return out


if __name__ == "__main__":
    source, out_dir = sys.argv[1], sys.argv[2]
    frames, dac4 = frames_and_dac4(source)
    open(f"{out_dir}/ac4-frames.bin", "wb").write(b"".join(struct.pack(">I", len(f)) + f for f in frames))
    open(f"{out_dir}/ac4-cenc.mp4", "wb").write(plain(frames, dac4, "cenc"))
    open(f"{out_dir}/ac4-cbcs.mp4", "wb").write(plain(frames, dac4, "cbcs"))
    open(f"{out_dir}/ac4-cenc-fragmented.mp4", "wb").write(fragmented(frames, dac4, "cenc"))
    open(f"{out_dir}/ac4-cbcs-fragmented.mp4", "wb").write(fragmented(frames, dac4, "cbcs"))
    open(f"{out_dir}/ac4-cenc-clear-head.mp4", "wb").write(plain(frames, dac4, "cenc", clear_head=True))
