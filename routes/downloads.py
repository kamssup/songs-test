"""Saving songs to your own device: one file, or an album / playlist / Liked Songs as a ZIP.

Admins can switch this off for listeners (Admin > Settings > "Listeners can save song files"); admins can always
save. Offline listening inside the app does not use these endpoints (it caches streams in the browser).
"""
from __future__ import annotations

import os
import re
import tempfile
import zipfile
from pathlib import Path

from flask import Blueprint, g, send_file

import core
from auth import login_required, is_admin
from core import ApiError, db, cfg, visible_sql

bp = Blueprint("downloads", __name__)

MAX_ZIP_TRACKS = 500
MAX_ZIP_BYTES = 4 * 1024 ** 3


def downloads_allowed(d) -> bool:
    return is_admin() or bool(core.get_setting(d, "allow_downloads"))


def _check(d):
    if not downloads_allowed(d):
        raise ApiError(403, "downloads_disabled", "Saving song files is turned off on this server.")


def _safe(s: str, fallback: str = "song") -> str:
    s = re.sub(r'[\x00-\x1f<>:"/\\|?*]+', "_", s or "").strip(" .")
    return (s or fallback)[:150]


def _artist_name(d, t) -> str:
    r = d.one("SELECT a.name FROM track_artists ta JOIN artists a ON a.id=ta.artist_id WHERE ta.track_id=? "
              "ORDER BY ta.position LIMIT 1", (t["id"],))
    return r["name"] if r else ""


def _file_for(d, t):
    """The best file to hand out: the original upload when it is kept, otherwise the main file."""
    for kind in ("original", "main"):
        r = d.one("SELECT * FROM track_files WHERE track_id=? AND kind=?", (t["id"], kind))
        if r:
            p = core.data_path(cfg(), r["path"])
            if p.is_file():
                return r, p
    return None, None


def _name(d, t, path: Path, number=None) -> str:
    artist = _artist_name(d, t)
    base = f"{artist} - {t['title']}" if artist else t["title"]
    if number is not None:
        base = f"{number:02d} - {base}"
    return _safe(base) + (path.suffix.lower() or ".audio")


@bp.get("/api/tracks/<int:tid>/download")
@login_required
def track_file(tid):
    d = db()
    _check(d)
    t = core.track_visible(d, tid, is_admin())
    if not t:
        raise ApiError(404, "not_found", "Track not found.")
    f, path = _file_for(d, t)
    if not f:
        raise ApiError(404, "no_audio", "Audio file is missing.")
    resp = send_file(path, mimetype=f["mime"], as_attachment=True, download_name=_name(d, t, path), conditional=True,
                     etag=f"dl-{f['id']}-{path.stat().st_size}")
    resp.headers["Cache-Control"] = "private, no-store"
    return resp


def _zip(d, rows, title: str, numbered: bool):
    rows = list(rows)
    if not rows:
        raise ApiError(404, "empty", "There are no songs to save.")
    if len(rows) > MAX_ZIP_TRACKS:
        raise ApiError(413, "too_many", f"A ZIP can hold at most {MAX_ZIP_TRACKS} songs. Save a smaller playlist.")
    files, total, used = [], 0, set()
    for i, t in enumerate(rows, 1):
        f, path = _file_for(d, t)
        if not f:
            continue
        name = _name(d, t, path, i if numbered else None)
        stem, n = name, 2
        while name.lower() in used:            # two songs with the same name
            name = f"{Path(stem).stem} ({n}){Path(stem).suffix}"
            n += 1
        used.add(name.lower())
        total += path.stat().st_size
        files.append((path, name))
    if not files:
        raise ApiError(404, "no_audio", "None of these songs has an audio file.")
    if total > MAX_ZIP_BYTES:
        raise ApiError(413, "too_large", "These songs are too large for one ZIP (4 GB). Save a smaller playlist.")
    tmpdir = core.data_path(cfg(), "cache")
    tmpdir.mkdir(parents=True, exist_ok=True)
    fd, tmp = tempfile.mkstemp(prefix="zip-", suffix=".zip", dir=str(tmpdir))
    try:
        with os.fdopen(fd, "wb") as out, zipfile.ZipFile(out, "w", zipfile.ZIP_STORED, allowZip64=True) as z:
            for path, name in files:           # audio is already compressed: store, don't deflate
                z.write(path, arcname=name)
        fh = open(tmp, "rb")
    finally:
        try:
            os.unlink(tmp)                     # the open handle keeps the data until the response is sent
        except OSError:
            pass
    resp = send_file(fh, mimetype="application/zip", as_attachment=True, download_name=_safe(title, "songs") + ".zip")
    resp.headers["Cache-Control"] = "private, no-store"
    return resp


@bp.get("/api/albums/<int:alid>/download.zip")
@login_required
def album_zip(alid):
    d = db()
    _check(d)
    al = d.one("SELECT * FROM albums WHERE id=?", (alid,))
    if not al:
        raise ApiError(404, "not_found", "Album not found.")
    rows = d.q(f"SELECT t.* FROM tracks t WHERE t.album_id=? AND {visible_sql(is_admin())} "
               "ORDER BY IFNULL(t.disc_no,1), IFNULL(t.track_no,9999), t.title COLLATE NOCASE, t.id", (alid,))
    return _zip(d, rows, al["title"], numbered=True)


@bp.get("/api/playlists/<int:pid>/download.zip")
@login_required
def playlist_zip(pid):
    from routes.playlists import playlist_track_ids
    d = db()
    _check(d)
    ids, name = playlist_track_ids(core.gs(), g.user["id"], pid, is_admin())
    rows = _rows_by_ids(d, ids)
    return _zip(d, rows, name, numbered=True)


@bp.get("/api/likes/download.zip")
@login_required
def likes_zip():
    d = db()
    _check(d)
    rows = d.q(f"SELECT t.* FROM likes l JOIN tracks t ON t.id=l.track_id WHERE l.user_id=? AND {visible_sql(is_admin())} "
               "ORDER BY l.ts DESC, t.id", (g.user["id"],))
    return _zip(d, rows, "Liked Songs", numbered=False)


def _rows_by_ids(d, ids):
    vis = visible_sql(is_admin())
    out = {}
    ids = list(ids)
    for i in range(0, len(ids), 500):
        ch = ids[i:i + 500]
        for r in d.q(f"SELECT t.* FROM tracks t WHERE t.id IN ({','.join('?' * len(ch))}) AND {vis}", ch):
            out[r["id"]] = r
    return [out[i] for i in ids if i in out]
