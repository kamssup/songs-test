"""Audio streaming (Range/ETag/quality tiers) and cover images."""
from __future__ import annotations

import time

from flask import Blueprint, g, request, send_file

import core
import workers
from auth import login_required, is_admin
from core import ApiError, cfg, db

bp = Blueprint("stream", __name__)
QUALITIES = ("original", "high", "normal", "low")


def pick_file(gs, tid, quality, fmt=None):
    d = gs.db
    if fmt == "opus" and quality != "original":
        # the small streaming copies (streamcopy.py); "low" is for poor connections and data saver
        order = ("low", "high") if quality == "low" else ("high", "low")
        import streamcopy
        lost = False
        for tier in order:
            r = d.one("SELECT * FROM track_files WHERE track_id=? AND kind='stream' AND tier=?", (tid, tier))
            if r and streamcopy.healthy(gs, r):
                if quality != "low" and tier == "low" and lost:
                    break   # the high copy is gone: make it again rather than settle for the small one
                return r
            if r:
                lost = True
                streamcopy.forget_lost(gs, tid)   # its file went missing or was cut short: make that copy again
        if streamcopy.enabled(gs):
            streamcopy.want(gs, tid)
        if lost:
            r = d.one("SELECT * FROM track_files WHERE track_id=? AND kind='stream' AND tier='low'", (tid,))
            if r and streamcopy.healthy(gs, r):
                return r
        r = d.one("SELECT * FROM track_files WHERE track_id=? AND kind='opus'", (tid,))
        if r:
            return r
        # no copy yet: the uploaded file, never a conversion the listener would have to wait for
        r = d.one("SELECT * FROM track_files WHERE track_id=? AND kind='main'", (tid,))
        if not r:
            raise ApiError(404, "no_audio", "Audio not available for this track.")
        return r
    if fmt in ("opus", "flac"):
        r = d.one("SELECT * FROM track_files WHERE track_id=? AND kind=?", (tid, fmt))
        if r:
            return r
    if quality in ("normal", "low") and core.transcoding(gs):
        return workers.transcode_tier(gs, tid, quality)
    if quality == "original":
        r = d.one("SELECT * FROM track_files WHERE track_id=? AND kind='original'", (tid,))
        if r:
            return r
    r = d.one("SELECT * FROM track_files WHERE track_id=? AND kind='main'", (tid,))
    if not r:
        raise ApiError(404, "no_audio", "Audio not available for this track.")
    return r


def serve_track(tid, admin, quality, fmt=None):
    gs = core.gs()
    t = core.track_visible(gs.db, tid, admin)
    if not t:
        raise ApiError(404, "not_found", "Track not found.")
    if quality not in QUALITIES:
        raise ApiError(400, "bad_quality", "quality must be original|high|normal|low.")
    return send_audio(gs, t, pick_file(gs, tid, quality, fmt))


def send_audio(gs, t, f):
    """A song's file, with byte ranges. `t` is the track row, `f` its track_files row."""
    path = core.data_path(gs.cfg, f["path"])
    if not path.is_file():
        raise ApiError(404, "no_audio", "Audio file is missing.")
    st = path.stat()
    resp = send_file(path, mimetype=f["mime"], conditional=True, etag=f"{f['id']}-{st.st_size}-{int(st.st_mtime)}",
                     max_age=3600, last_modified=st.st_mtime)
    resp.headers["Accept-Ranges"] = "bytes"
    resp.headers["X-Songs-Copy"] = f"stream-{f['tier']}" if f["kind"] == "stream" else f["kind"]
    resp.headers["Cache-Control"] = "private, max-age=3600"
    if t["replay_gain"] is not None:
        resp.headers["X-ReplayGain-dB"] = str(t["replay_gain"])
    return resp


@bp.get("/api/tracks/<int:tid>/stream")
@login_required
def stream(tid):
    return serve_track(tid, is_admin(), request.args.get("quality", "high"), request.args.get("format"))


# Whether a user may see an image barely changes, but a screen of covers asks dozens of times at once; remembering
# the answer for a short while keeps those requests to one file read each.
_ALLOWED_TTL = 120.0
_allowed_cache: dict[tuple, tuple[float, bool]] = {}


def image_allowed(d, r, uid, admin) -> bool:
    key = (getattr(d, "path", ""), r["id"], uid, bool(admin))
    hit = _allowed_cache.get(key)
    t = time.monotonic()
    if hit and t - hit[0] < _ALLOWED_TTL:
        return hit[1]
    ok = _image_allowed(d, r, uid, admin)
    if ok:              # only a yes is remembered, so a cover that becomes visible shows at once
        if len(_allowed_cache) > 20000:
            _allowed_cache.clear()
        _allowed_cache[key] = (t, ok)
    return ok


def _image_allowed(d, r, uid, admin) -> bool:
    if admin or r["owner_id"] == uid:
        return True
    if r["kind"] == "avatar":
        owner = r["owner_id"]
        if d.one("SELECT 1 FROM jam_members a JOIN jam_members b ON a.code=b.code WHERE a.user_id=? AND b.user_id=? LIMIT 1",
                 (uid, owner)):
            return True
        # the owner and the members of a collaborative playlist see each other
        return bool(d.one("""SELECT 1 FROM playlists p WHERE p.collaborative=1 AND (
                               (p.user_id=? AND EXISTS (SELECT 1 FROM playlist_members m WHERE m.playlist_id=p.id AND m.user_id=?))
                            OR (p.user_id=? AND EXISTS (SELECT 1 FROM playlist_members m WHERE m.playlist_id=p.id AND m.user_id=?))
                            OR (EXISTS (SELECT 1 FROM playlist_members m WHERE m.playlist_id=p.id AND m.user_id=?)
                                AND EXISTS (SELECT 1 FROM playlist_members m WHERE m.playlist_id=p.id AND m.user_id=?)))
                            LIMIT 1""", (uid, owner, owner, uid, uid, owner)))
    iid, vis = r["id"], core.VISIBLE
    if d.one(f"SELECT 1 FROM tracks t WHERE t.cover_id=? AND {vis} LIMIT 1", (iid,)):
        return True
    if d.one(f"SELECT 1 FROM albums al WHERE al.cover_id=? AND EXISTS (SELECT 1 FROM tracks t WHERE t.album_id=al.id AND {vis}) LIMIT 1", (iid,)):
        return True
    if d.one("SELECT 1 FROM artists WHERE image_id=? LIMIT 1", (iid,)):
        return True
    # Your own playlists' covers, and the covers of playlists their owners made public (anyone can open those).
    return bool(d.one("SELECT 1 FROM playlists WHERE cover_id=? AND (user_id=? OR is_public=1) LIMIT 1", (iid, uid)))


@bp.get("/api/covers/<int:iid>")
@login_required
def cover(iid):
    d = db()
    r = d.one("SELECT * FROM images WHERE id=?", (iid,))
    if not r or not r["path"] or not image_allowed(d, r, g.user["id"], is_admin()):
        raise ApiError(404, "not_found", "Image not found.")
    try:
        size = int(request.args.get("size", 300))
    except ValueError:
        size = 300
    size = next((s for s in workers.IMG_SIZES if size <= s), workers.IMG_SIZES[-1])
    f = core.data_path(cfg(), r["path"]) / f"{size}.jpg"
    if not f.is_file():
        raise ApiError(404, "not_found", "Image not found.")
    resp = send_file(f, mimetype="image/jpeg", conditional=True, etag=f"{iid}-{size}-{r['sha256'][:12] if r['sha256'] else ''}", max_age=86400)
    # An image id never gets new content (a new cover is a new image), so browsers and the app keep it for good.
    resp.headers["Cache-Control"] = "private, max-age=31536000, immutable"
    return resp
