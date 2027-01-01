"""Links a Chromecast or Google speaker can play.

A Chromecast fetches the song itself and has no login cookie. So the app and the website ask here for links that each
open one song (or its cover) without signing in. Anyone on the same Wi-Fi can read what a Chromecast is playing,
address included, so a link opens nothing else, lasts CAST_TTL, and stops working when the session that asked for it
ends (sign out, "sign out everywhere", a disabled account).
"""
from __future__ import annotations

import hashlib
import hmac
import logging

from flask import Blueprint, g, jsonify, request, send_file

import core
import workers
from auth import is_admin, login_required
from core import ApiError, body, cfg, db, now
from routes.stream import image_allowed, pick_file, send_audio

bp = Blueprint("cast", __name__)
log = logging.getLogger("songs.cast")
CAST_TTL = 12 * 3600.0
MAX_LINKS = 20
COVER_SIZE = 800
# What Google's standard receiver plays (developers.google.com/cast/docs/media). Not AIFF, and not Apple Lossless.
CASTABLE = {"mp3", "aac", "flac", "vorbis", "opus"}
CASTABLE_PCM = {"audio/wav", "audio/x-wav", "audio/wave"}


def castable(f) -> bool:
    codec = (f["codec"] or "").lower()
    if codec.startswith("pcm"):
        return (f["mime"] or "").split(";")[0].strip() in CASTABLE_PCM
    return codec in CASTABLE


def pick_cast_file(gs, tid):
    """The best file of a song that a Chromecast can play."""
    f = pick_file(gs, tid, "high")
    if castable(f):
        return f
    f = pick_file(gs, tid, "high", "opus")   # the small streaming copy; asks for one when there is none yet
    if castable(f):
        return f
    if gs.cfg.ffmpeg:
        try:
            return workers.transcode_tier(gs, tid, "normal")
        except ApiError:
            raise
        except Exception as e:   # noqa: BLE001 - a file ffmpeg can't read
            log.warning("no castable copy of song %s: %s", tid, e)
    raise ApiError(415, "not_castable", "A Chromecast can't play this song's file format.")


def _sign(key: str, kind: str, rid: int, exp: int) -> str:
    return hmac.new(key.encode(), f"cast:{kind}:{rid}:{exp}".encode(), hashlib.sha256).hexdigest()[:40]


def _link(sess, kind: str, rid: int, exp: int) -> str:
    return f"/api/cast/{kind}/{rid}?s={sess['id']}&e={exp}&k={_sign(sess['token_hash'], kind, rid, exp)}"


def _opened_by(kind: str, rid: int):
    """The user whose link this is. Every way a link can be wrong gets the same answer."""
    sid, exp = core.to_int(request.args.get("s")), core.to_int(request.args.get("e"))
    u = None
    if sid is not None and exp is not None and exp > now():
        u = db().one("SELECT s.token_hash,s.expires_at,u.* FROM sessions s JOIN users u ON u.id=s.user_id WHERE s.id=?", (sid,))
    if (not u or u["expires_at"] < now() or u["disabled"] or not u["approved"]
            or not hmac.compare_digest(_sign(u["token_hash"], kind, rid, exp).encode(), (request.args.get("k") or "").encode())):
        raise ApiError(403, "bad_link", "This link has expired.")
    return u


def _for_receiver(resp):
    # the receiver is a web page on Google's address
    resp.headers["Access-Control-Allow-Origin"] = "*"
    resp.headers["Access-Control-Expose-Headers"] = "Content-Length, Content-Range, Accept-Ranges"
    resp.headers["Cross-Origin-Resource-Policy"] = "cross-origin"
    return resp


@bp.post("/api/cast/links")
@login_required
def links():
    """{track_ids: [..]} -> {links: {id: {url, type, cover}}, expires_in}. Songs that can't be cast are left out."""
    raw = body().get("track_ids")
    if not isinstance(raw, list) or not 1 <= len(raw) <= MAX_LINKS:
        raise ApiError(422, "bad_value", f"track_ids must be a list of 1-{MAX_LINKS} song ids.")
    ids = {i for i in (core.to_int(x) for x in raw) if i is not None}
    gs, d = core.gs(), db()
    sess = d.one("SELECT id,token_hash FROM sessions WHERE id=?", (g.session_id,))
    if not sess:
        raise ApiError(401, "unauthorized", "Sign in required.")
    exp = int(now() + CAST_TTL)
    out, refused = {}, {}
    for tid in ids:
        t = core.track_visible(d, tid, is_admin())
        if not t:
            refused[str(tid)] = "missing"
            continue
        try:
            f = pick_cast_file(gs, tid)
        except ApiError as e:
            refused[str(tid)] = "format" if e.code == "not_castable" else "missing"
            continue
        out[str(tid)] = {"url": _link(sess, "track", tid, exp), "type": f["mime"].split(";")[0],
                         "cover": _link(sess, "cover", t["cover_id"], exp) if t["cover_id"] else None}
    return jsonify(links=out, refused=refused, expires_in=int(CAST_TTL))


@bp.get("/api/cast/track/<int:tid>")
def track(tid):
    u = _opened_by("track", tid)
    gs = core.gs()
    t = core.track_visible(gs.db, tid, u["role"] == "admin")
    if not t:
        raise ApiError(404, "not_found", "Track not found.")
    return _for_receiver(send_audio(gs, t, pick_cast_file(gs, tid)))


@bp.get("/api/cast/cover/<int:iid>")
def cover(iid):
    u = _opened_by("cover", iid)
    d = db()
    r = d.one("SELECT * FROM images WHERE id=?", (iid,))
    if not r or not r["path"] or not image_allowed(d, r, u["id"], u["role"] == "admin"):
        raise ApiError(404, "not_found", "Image not found.")
    f = core.data_path(cfg(), r["path"]) / f"{COVER_SIZE}.jpg"
    if not f.is_file():
        raise ApiError(404, "not_found", "Image not found.")
    return _for_receiver(send_file(f, mimetype="image/jpeg", conditional=True, max_age=86400))
