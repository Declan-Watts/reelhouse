#!/usr/bin/env python3
"""Generate the UI sounds shared by the Android TV app and the web app.

Soft, short sine blips with a fast decay, kept quiet so they sit under the TV volume.
Run from the repo root: python3 scripts/gen-sounds.py
"""
import math
import struct
import wave
from pathlib import Path

RATE = 44100
OUT_DIRS = [Path("app/src/main/res/raw"), Path("web/public/sounds")]


def tone(notes, peak_db):
    """notes: list of (start_s, freq_hz, length_s, decay_s, partial_gain)."""
    end = max(start + length for start, _, length, _, _ in notes)
    samples = [0.0] * int(end * RATE + RATE * 0.005)
    for start, freq, length, decay, partial in notes:
        offset = int(start * RATE)
        for i in range(int(length * RATE)):
            t = i / RATE
            attack = min(1.0, t / 0.002)
            env = attack * math.exp(-t / decay)
            value = math.sin(2 * math.pi * freq * t) + partial * math.sin(2 * math.pi * freq * 1.5 * t)
            samples[offset + i] += env * value / (1 + partial)
    top = max(abs(s) for s in samples) or 1.0
    gain = 10 ** (peak_db / 20) / top
    return [s * gain for s in samples]


SOUNDS = {
    # Focus moved to another item.
    "nav_move": tone([(0, 1600, 0.045, 0.010, 0.35)], -18),
    # OK / select.
    "nav_select": tone([(0, 880, 0.05, 0.016, 0.2), (0.045, 1320, 0.07, 0.020, 0.2)], -15),
    # Back.
    "nav_back": tone([(0, 1320, 0.05, 0.016, 0.2), (0.045, 880, 0.07, 0.020, 0.2)], -17),
    # Pressed against an edge, nothing to move to.
    "nav_bump": tone([(0, 220, 0.07, 0.018, 0.0)], -20),
}


def write(path, samples):
    with wave.open(str(path), "wb") as out:
        out.setnchannels(1)
        out.setsampwidth(2)
        out.setframerate(RATE)
        out.writeframes(b"".join(struct.pack("<h", int(max(-1, min(1, s)) * 32767)) for s in samples))


for directory in OUT_DIRS:
    directory.mkdir(parents=True, exist_ok=True)
    for name, samples in SOUNDS.items():
        write(directory / f"{name}.wav", samples)
print("wrote", ", ".join(SOUNDS), "to", ", ".join(map(str, OUT_DIRS)))
