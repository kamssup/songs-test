"""Streaming copies: small Opus files made once per song in the background, so phones on slow or metered connections
get a song in a fraction of the bytes of the uploaded MP3 or FLAC.

Two copies per song: "high" (Opus 128 kbps, close to the original for most ears) and "low" (Opus 48 kbps, for poor
connections and data saver). They sit next to the song in <data>/library/<k>/<id>/ and are listed in track_files with
kind 'stream'. One process makes them at a time (a lock in the data folder), one song after another, at low CPU
priority, and only when ffmpeg is installed and the "stream_copies" setting is on. Songs someone asked for come first,
then songs played most recently, then the rest. A song that fails is tried again a week later.

The stream route (routes/stream.py) serves a copy when the client asks for format=opus and the copy exists, and the
uploaded file otherwise, so nothing waits for a copy to be made.
"""
from __future__ import annotations

import logging
import os
import subprocess
import threading
import time
from pathlib import Path

import core

log = logging.getLogger("songs.streams")

TIERS = {"high": 128, "low": 48}
MIME = "audio/ogg; codecs=opus"
RETRY_AFTER = 7 * 86400
IDLE_WAIT = 60


def enabled(gs) -> bool:
    return bool(gs.cfg.ffmpeg) and bool(core.get_setting(gs.db, "stream_copies"))


def folder(c, tid: int) -> Path:
    return c.data / "library" / str(tid // 1000) / str(tid)


def want(gs, tid: int):
    """Ask for a song's copies to be made next (it was just streamed without one)."""
    try:
        gs.db.x("INSERT INTO stream_queue(track_id, wanted_at) VALUES (?,?) ON CONFLICT(track_id) DO UPDATE SET "
                "wanted_at=excluded.wanted_at WHERE stream_queue.failed_at IS NULL", (tid, core.now()))
    except Exception:   # noqa: BLE001 - a busy database must never break streaming
        log.debug("could not queue stream copy for %s", tid, exc_info=True)


def healthy(gs, r) -> bool:
    """A streaming copy's file is there and as long as when it was made (not cut short by a full disk or a bad copy)."""
    p = core.data_path(gs.cfg, r["path"])
    try:
        return p.is_file() and (not r["size"] or p.stat().st_size == r["size"])
    except OSError:
        return False


def forget_lost(gs, tid: int) -> int:
    """Drops the records of a song's copies whose files are gone or cut short, so they are made again. Returns how many."""
    n = 0
    for r in gs.db.q("SELECT id, path, size FROM track_files WHERE track_id=? AND kind='stream'", (tid,)):
        if not healthy(gs, r):
            gs.db.x("DELETE FROM track_files WHERE id=?", (r["id"],))
            n += 1
    return n


def check_files(gs) -> int:
    """Looks for copies whose files are gone (a restored backup, a cleaned folder) and lets them be made again."""
    n = 0
    for r in gs.db.q("SELECT DISTINCT track_id FROM track_files WHERE kind='stream'"):
        n += forget_lost(gs, r["track_id"])
    return n


def missing_sql() -> str:
    return ("NOT EXISTS (SELECT 1 FROM track_files s WHERE s.track_id=t.id AND s.kind='stream' AND s.tier='high') OR "
            "NOT EXISTS (SELECT 1 FROM track_files s WHERE s.track_id=t.id AND s.kind='stream' AND s.tier='low')")


def next_track(d) -> int | None:
    t = core.now()
    base = (f"FROM tracks t JOIN track_files m ON m.track_id=t.id AND m.kind='main' "
            f"LEFT JOIN stream_queue q ON q.track_id=t.id "
            f"WHERE t.deleted_at IS NULL AND ({missing_sql()}) AND (q.failed_at IS NULL OR q.failed_at<?)")
    r = d.one(f"SELECT t.id {base} AND q.wanted_at IS NOT NULL ORDER BY q.wanted_at DESC LIMIT 1", (t - RETRY_AFTER,))
    if r:
        return r["id"]
    r = d.one(f"SELECT t.id, (SELECT MAX(ts) FROM play_history h WHERE h.track_id=t.id) lp {base} "
              f"ORDER BY lp IS NULL, lp DESC, t.id DESC LIMIT 1", (t - RETRY_AFTER,))
    return r["id"] if r else None


def _nice():
    try:
        os.nice(15)
    except OSError:
        pass


def encode(c, src: Path, dst: Path, kbps: int):
    tmp = dst.with_name(dst.name + ".part")
    cmd = [c.ffmpeg, "-nostdin", "-v", "error", "-y", "-i", str(src), "-map", "0:a:0", "-vn", "-map_metadata", "-1",
           "-c:a", "libopus", "-b:a", f"{kbps}k", "-vbr", "on", "-application", "audio", "-f", "ogg", str(tmp)]
    r = subprocess.run(cmd, stdin=subprocess.DEVNULL, capture_output=True, timeout=1800,
                       preexec_fn=_nice if os.name == "posix" else None)
    if r.returncode != 0 or not tmp.is_file() or tmp.stat().st_size == 0:
        tmp.unlink(missing_ok=True)
        raise RuntimeError((r.stderr or b"").decode(errors="replace").strip()[-300:] or "ffmpeg failed")
    os.replace(tmp, dst)


def make(gs, tid: int) -> list[str]:
    """Make the song's missing copies. Returns the tiers made."""
    c, d = gs.cfg, gs.db
    src_row = (d.one("SELECT path FROM track_files WHERE track_id=? AND kind='original'", (tid,))
               or d.one("SELECT path FROM track_files WHERE track_id=? AND kind='main'", (tid,)))
    if not src_row:
        return []
    src = core.data_path(c, src_row["path"])
    if not src.is_file():
        raise RuntimeError("The song's audio file is missing.")
    forget_lost(gs, tid)   # a copy is done only when its file is really there
    have = {r["tier"] for r in d.q("SELECT tier FROM track_files WHERE track_id=? AND kind='stream'", (tid,))}
    out_dir = folder(c, tid)
    out_dir.mkdir(parents=True, exist_ok=True)
    made = []
    for tier, kbps in TIERS.items():
        if tier in have:
            continue
        dst = out_dir / f"stream-{tier}.opus"
        encode(c, src, dst, kbps)
        size = dst.stat().st_size
        with d.tx():
            d.x("DELETE FROM track_files WHERE track_id=? AND kind='stream' AND tier=?", (tid, tier))
            d.x("INSERT INTO track_files(track_id,kind,tier,path,mime,codec,bitrate,size,created_at,last_access) "
                "VALUES (?,?,?,?,?,?,?,?,?,?)",
                (tid, "stream", tier, core.rel_path(c, dst), MIME, "opus", kbps * 1000, size, core.now(), core.now()))
        made.append(tier)
    d.x("DELETE FROM stream_queue WHERE track_id=?", (tid,))
    return made


def run_once(gs) -> int | None:
    """Make one song's copies. Returns its id, or None when there is nothing to do."""
    d = gs.db
    tid = next_track(d)
    if tid is None:
        return None
    try:
        made = make(gs, tid)
        if made:
            log.info("streaming copies made for song %s (%s)", tid, ", ".join(made))
    except Exception as e:  # noqa: BLE001
        log.warning("streaming copy failed for song %s: %s", tid, e)
        d.x("INSERT INTO stream_queue(track_id, wanted_at, failed_at, error) VALUES (?,?,?,?) ON CONFLICT(track_id) "
            "DO UPDATE SET failed_at=excluded.failed_at, error=excluded.error", (tid, core.now(), core.now(), str(e)[:300]))
    return tid


def status(gs) -> dict:
    d = gs.db
    total = d.one("SELECT COUNT(*) n FROM tracks t JOIN track_files m ON m.track_id=t.id AND m.kind='main' "
                  "WHERE t.deleted_at IS NULL")["n"]
    done = d.one("SELECT COUNT(*) n FROM tracks t WHERE t.deleted_at IS NULL AND EXISTS (SELECT 1 FROM track_files s "
                 "WHERE s.track_id=t.id AND s.kind='stream' AND s.tier='high') AND EXISTS (SELECT 1 FROM track_files s "
                 "WHERE s.track_id=t.id AND s.kind='stream' AND s.tier='low')")["n"]
    failed = d.one("SELECT COUNT(*) n FROM stream_queue WHERE failed_at IS NOT NULL")["n"]
    size = d.one("SELECT COALESCE(SUM(size),0) n FROM track_files WHERE kind='stream'")["n"]
    return {"enabled": enabled(gs), "ffmpeg": bool(gs.cfg.ffmpeg), "done": done, "total": total, "failed": failed,
            "bytes": size}


def _lock(c):
    import fcntl
    p = c.data / "streams.lock"
    fd = os.open(p, os.O_RDWR | os.O_CREAT, 0o600)
    try:
        fcntl.flock(fd, fcntl.LOCK_EX | fcntl.LOCK_NB)
    except OSError:
        os.close(fd)
        return None
    return fd


def loop(gs, stop: threading.Event):
    """Body of the background thread. Several Songs processes may run it; only the one holding the lock works."""
    fd = None
    checked = 0.0
    while not stop.is_set():
        if fd is None:
            fd = _lock(gs.cfg) if os.name == "posix" else -1
            if fd is None:
                stop.wait(IDLE_WAIT)
                continue
        if enabled(gs) and time.time() - checked > 86400:
            # once a day: copies whose files went missing are made again
            checked = time.time()
            try:
                n = check_files(gs)
                if n:
                    log.info("%d streaming copies were missing and will be made again", n)
            except Exception:   # noqa: BLE001
                log.exception("checking streaming copies")
        try:
            busy = enabled(gs) and run_once(gs) is not None
        except Exception:   # noqa: BLE001
            log.exception("streaming copies")
            busy = False
        stop.wait(0.5 if busy else IDLE_WAIT)
    if fd not in (None, -1):
        os.close(fd)


def start(gs, stop: threading.Event):
    threading.Thread(target=loop, args=(gs, stop), name="gs-streams", daemon=True).start()
    return time.time()
