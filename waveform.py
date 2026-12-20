"""Waveform seek bar: the loud and quiet parts of a song as a row of bars.

Worked out once per song with ffmpeg: the stored file is decoded to low-rate mono sound in memory (2,000 samples a
second), cut into BARS slices, and each slice's loudness (RMS, gently compressed) becomes a number from 0 to 100.
Nothing is converted or written to disk except the numbers, saved in `track_waveforms`. A new file for the song
(for example after an admin replaces it) means a new waveform. Without ffmpeg the website and app show their plain
seek bar instead.
"""
from __future__ import annotations

import logging
import math
import subprocess
import threading
from array import array

import core
from core import jdump, jload, now

log = logging.getLogger("songs.waveform")

BARS = 80
RATE = 2000
MAX_SECONDS = 60 * 60          # longer recordings are read up to one hour
TIMEOUT_S = 60
_lock = threading.Semaphore(1)  # one ffmpeg at a time per process, so a small server stays responsive


def peaks_from_pcm(buf: bytes, bars: int = BARS) -> list[int] | None:
    """16-bit little-endian mono sound -> `bars` numbers 0..100. None for silence or too little sound."""
    samples = array("h")
    samples.frombytes(buf[: len(buf) - len(buf) % 2])
    n = len(samples)
    if n < bars:
        return None
    rms = []
    for b in range(bars):
        lo, hi = (b * n) // bars, ((b + 1) * n) // bars
        s = 0.0
        for v in samples[lo:hi]:
            s += v * v
        rms.append(math.sqrt(s / max(1, hi - lo)) / 32768.0)
    top = max(rms)
    if top <= 0:
        return None
    return [round(8 + 92 * (v / top) ** 0.7) for v in rms]


def _source(gs, tid):
    d = gs.db
    for kind in ("main", "original"):
        r = d.one("SELECT id, path FROM track_files WHERE track_id=? AND kind=?", (tid, kind))
        if r:
            p = core.data_path(gs.cfg, r["path"])
            if p.is_file():
                return r["id"], p
    return None, None


def compute(gs, path) -> list[int] | None:
    ff = gs.cfg.ffmpeg
    if not ff:
        return None
    cmd = [ff, "-v", "error", "-nostdin", "-i", str(path), "-t", str(MAX_SECONDS), "-vn", "-ac", "1", "-ar", str(RATE),
           "-f", "s16le", "-"]
    try:
        r = subprocess.run(cmd, capture_output=True, timeout=TIMEOUT_S)
    except (OSError, subprocess.TimeoutExpired) as e:
        log.warning("waveform: ffmpeg failed for %s: %s", path, e)
        return None
    if r.returncode != 0 or not r.stdout:
        return None
    return peaks_from_pcm(r.stdout)


def cached(gs, tid, file_id=None):
    r = gs.db.one("SELECT bars, file_id FROM track_waveforms WHERE track_id=?", (tid,))
    if not r or (file_id is not None and r["file_id"] is not None and r["file_id"] != file_id):
        return None
    bars = jload(r["bars"], [])
    return bars if isinstance(bars, list) and bars else None


def get(gs, tid) -> list[int] | None:
    """The song's bars, worked out now if they aren't saved yet. None when there is no file or no ffmpeg."""
    file_id, path = _source(gs, tid)
    if not path:
        return None
    hit = cached(gs, tid, file_id)
    if hit:
        return hit
    if not gs.cfg.ffmpeg:
        return None
    with _lock:
        hit = cached(gs, tid, file_id)   # another request may have finished it while this one waited
        if hit:
            return hit
        bars = compute(gs, path)
        if bars:
            gs.db.x("INSERT OR REPLACE INTO track_waveforms(track_id,bars,file_id,created_at) VALUES (?,?,?,?)",
                    (tid, jdump(bars), file_id, now()))
        return bars
