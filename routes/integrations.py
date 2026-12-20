"""Navidrome and Downtify, the parts of Songs run by addons.py.

- /navidrome/...            Navidrome itself (web player and Subsonic API for other apps), served on the Songs address
- /api/me/navidrome         a listener's own sign-in for other music apps
- /api/admin/navidrome      status, sync, accounts
- /api/admin/downtify/...   find songs by name or link and add them to the library
"""
from __future__ import annotations

import re

from flask import Blueprint, Response, g, jsonify, request

import addons
import auth
import bundled
import children
import core
import downtify
import navidrome
import workers
from auth import admin_required, login_required
from core import ApiError, body, cfg, db, gs, now

bp = Blueprint("integrations", __name__)

# The site treats 502, 503 and 504 as "the server can't be reached", so these parts answer with other codes:
# 409 while a part is installing, starting or off, and 424 when the part itself answered with an error.
NOT_READY, PART_ERROR = 409, 424

HOP = {"connection", "keep-alive", "proxy-authenticate", "proxy-authorization", "te", "trailers", "transfer-encoding",
       "upgrade", "host", "content-length"}
STRIP_IN = HOP | {"remote-user", "x-real-ip", "x-forwarded-for", "x-forwarded-proto", "x-forwarded-host", "cookie"}
URL_RE = re.compile(r"^https?://", re.I)


def _addons():
    a = addons.get(gs())
    if not a:
        raise ApiError(NOT_READY, "addons_off", "Navidrome and Downtify are not running in this Songs process.")
    return a


def _uid():
    return g.user["id"]


def _audit(action, target=None, **detail):
    core.audit(db(), action, target, detail, user_id=_uid())


# =========================================================================== Navidrome, served at /navidrome
def _same_site() -> bool:
    site = request.headers.get("Sec-Fetch-Site")
    return site in (None, "same-origin", "none")


# "/navidrome/" needs its own rule: <path:rest> never matches an empty rest, and the site's page catch-all would answer.
@bp.route(navidrome.BASE_PATH, defaults={"rest": ""}, methods=["GET", "POST", "PUT", "PATCH", "DELETE", "HEAD", "OPTIONS"])
@bp.route(navidrome.BASE_PATH + "/", defaults={"rest": ""}, methods=["GET", "POST", "PUT", "PATCH", "DELETE", "HEAD", "OPTIONS"])
@bp.route(navidrome.BASE_PATH + "/<path:rest>", methods=["GET", "POST", "PUT", "PATCH", "DELETE", "HEAD", "OPTIONS"])
def navidrome_proxy(rest):
    import requests
    a = addons.get(gs())
    if not a or not a.nd.ready:
        msg = "Navidrome is starting. Try again in a minute." if a and a.nd.state in ("installing", "starting") else \
            "Navidrome is turned off. An admin can turn it on in Songs: Admin, Settings."
        return Response(msg, 503, mimetype="text/plain", headers={"Retry-After": "30"})
    c = cfg()
    headers = {k: v for k, v in request.headers.items() if k.lower() not in STRIP_IN}
    headers["X-Real-IP"] = core.client_ip()
    headers["X-Forwarded-For"] = core.client_ip()
    headers["X-Forwarded-Proto"] = "https" if (c.base_url.startswith("https") or request.is_secure) else request.scheme
    headers["X-Forwarded-Host"] = request.host
    # pass the body through as Navidrome sends it, so only compress when the client asked for it
    headers["Accept-Encoding"] = request.headers.get("Accept-Encoding") or "identity"
    # The web player opens signed in as the Songs user. Never for the Subsonic API (/rest), which apps sign in to
    # with their own password, and never for requests another site started.
    if not rest.startswith("rest/") and _same_site():
        g.user = None
        g.session_id = None
        auth._load_session()
        name = navidrome.user_for_header(db(), g.user["id"]) if g.user else None
        if name:
            headers["Remote-User"] = name
    url = navidrome.internal_url(c) + ("/" + rest if rest else "")
    try:
        up = requests.request(request.method, url, params=request.query_string.decode() or None, headers=headers,
                              data=request.get_data() if request.method in ("POST", "PUT", "PATCH", "DELETE") else None,
                              stream=True, allow_redirects=False, timeout=(5, 300))
    except requests.RequestException:
        return Response("Navidrome is not answering. Songs is starting it again.", 502, mimetype="text/plain")
    out_headers = [(k, v) for k, v in up.raw.headers.items() if k.lower() not in HOP]
    if up.headers.get("Content-Length") and "content-encoding" not in {k.lower() for k, _ in out_headers}:
        out_headers.append(("Content-Length", up.headers["Content-Length"]))

    def gen():
        try:
            for chunk in up.raw.stream(64 * 1024, decode_content=False):
                yield chunk
        finally:
            up.close()
    return Response(gen(), status=up.status_code, headers=out_headers, direct_passthrough=True)


# =========================================================================== a listener's own sign-in for other apps
def _nd_status(a) -> dict:
    c = cfg()
    return {"available": navidrome.env_allows(c) and bool(core.get_setting(db(), "navidrome_enabled")),
            "ready": bool(a and a.nd.ready), "state": a.nd.state if a else "off", "url": navidrome.public_url(c)}


@bp.get("/api/me/navidrome")
@login_required
def me_navidrome():
    a = addons.get(gs())
    row = navidrome.account(db(), _uid())
    return jsonify(**_nd_status(a), username=row["username"] if row else None,
                   password_set_at=row["password_set_at"] if row else None)


@bp.post("/api/me/navidrome/password")
@login_required
def me_navidrome_password():
    a = _addons()
    if not a.nd.ready:
        raise ApiError(NOT_READY, "navidrome_not_ready", "Navidrome is not running yet. Try again in a minute.")
    ok, retry = core.rate_hit(db(), f"ndpw:{_uid()}", 10, 3600)
    if not ok:
        raise ApiError(429, "rate_limited", "Too many new passwords in an hour. Try again later.", retry_after=retry)
    try:
        res = navidrome.set_app_password(gs(), a.nd_client, g.user)
    except navidrome.NavidromeError as e:
        raise ApiError(PART_ERROR, "navidrome_error", str(e))
    core.log_activity(db(), _uid(), "navidrome_password", {"username": res["username"]})
    return jsonify(url=navidrome.public_url(cfg()), **res)


@bp.delete("/api/me/navidrome")
@login_required
def me_navidrome_delete():
    a = _addons()
    try:
        navidrome.remove_account(gs(), a.nd_client, _uid())
    except navidrome.NavidromeError as e:
        raise ApiError(PART_ERROR, "navidrome_error", str(e))
    return jsonify(ok=True)


# =========================================================================== admin: Navidrome
@bp.get("/api/admin/navidrome")
@admin_required
def admin_navidrome():
    d, c = db(), cfg()
    a = addons.get(gs())
    info = {**_nd_status(a), "version": navidrome.bundled_version(), "status": a.nd.view() if a else {"state": "off"},
            "write_tags": bool(core.get_setting(d, "navidrome_write_tags")),
            "songs_published": d.one("SELECT COUNT(*) n FROM tracks WHERE status='published' AND deleted_at IS NULL")["n"],
            "songs_linked": d.one("SELECT COUNT(*) n FROM navidrome_links")["n"],
            "last_sync": a.last_sync if a else None, "last_sync_result": a.last_sync_result if a else None,
            "scan": None, "server": None, "log": children.log_tail(navidrome.home(c) / "navidrome.log", 30)}
    if a and a.nd.ready:
        try:
            info["scan"] = a.nd_client.scan_status()
        except navidrome.NavidromeError:
            pass
        p = a.nd_client.ping()
        info["server"] = p.get("serverVersion") if p else None
    info["accounts"] = [{"user_id": r["user_id"], "username": r["username"], "email": r["email"], "display_name": r["display_name"],
                         "created_at": r["created_at"], "password_set_at": r["password_set_at"]}
                        for r in d.q("""SELECT nu.*, u.email, u.display_name FROM navidrome_users nu
                                        LEFT JOIN users u ON u.id=nu.user_id ORDER BY nu.username""")]
    return jsonify(info)


@bp.post("/api/admin/navidrome/sync")
@admin_required
def admin_navidrome_sync():
    a = _addons()
    a.request("navidrome-sync")
    _audit("navidrome.sync")
    return jsonify(ok=True), 202


@bp.post("/api/admin/navidrome/restart")
@admin_required
def admin_navidrome_restart():
    a = _addons()
    a.request("navidrome-restart")
    _audit("navidrome.restart")
    return jsonify(ok=True), 202


@bp.delete("/api/admin/navidrome/accounts/<int:uid_>")
@admin_required
def admin_navidrome_account_delete(uid_):
    a = _addons()
    try:
        if not navidrome.remove_account(gs(), a.nd_client, uid_):
            raise ApiError(404, "not_found", "That user has no Navidrome account.")
    except navidrome.NavidromeError as e:
        raise ApiError(PART_ERROR, "navidrome_error", str(e))
    _audit("navidrome.account_remove", uid_)
    return jsonify(ok=True)


# =========================================================================== admin: Downtify (Add songs)
def _dt_ready(a):
    if not a.dt.ready:
        msg = {"installing": "Downtify is still being installed. This happens once and takes a few minutes.",
               "starting": "Downtify is starting. Try again in a moment.",
               "off": "Downtify is turned off. Turn it on in Admin, Settings."}.get(a.dt.state, a.dt.error or "Downtify is not running.")
        raise ApiError(NOT_READY, "downtify_not_ready", msg)


def _dt_call(fn, *args):
    try:
        return fn(*args)
    except downtify.DowntifyError as e:
        raise ApiError(PART_ERROR, "downtify_error", str(e))


@bp.get("/api/admin/downtify")
@admin_required
def admin_downtify():
    d, c = db(), cfg()
    a = addons.get(gs())
    root = downtify.downloads_dir(c)
    left = 0
    if root.is_dir():
        left = sum(1 for f in root.rglob("*") if f.is_file() and f.suffix.lower() in workers.ALLOWED_EXT)
    return jsonify(available=downtify.env_allows(c) and bool(core.get_setting(d, "downtify_enabled")),
                   ready=bool(a and a.dt.ready), status=a.dt.view() if a else {"state": "off"},
                   version=downtify.bundled_version(), ytdlp=bundled.ytdlp_version(c), waiting_files=left,
                   imports=downtify.imports_out(d),
                   log=children.log_tail(downtify.home(c) / "downtify.log", 30),
                   youtube_wait=_yt_wait(c))


@bp.get("/api/admin/downtify/find")
@admin_required
def admin_downtify_find():
    a = _addons()
    _dt_ready(a)
    q = core.clean_str(request.args.get("q"), 2000)
    if not q:
        raise ApiError(422, "bad_value", "Type a song name or paste a link.")
    if URL_RE.match(q):
        r = _dt_call(a.dt_client.resolve, q)
        songs = r.get("tracks") or []
        albums = [{"name": str(x.get("name") or ""), "subtitle": str(x.get("artist") or x.get("subtitle") or ""),
                   "cover_url": str(x.get("cover_url") or ""), "url": str(x.get("url") or ""),
                   "year": str(x.get("year") or "")} for x in (r.get("albums") or []) if x.get("url")]
        out = {"kind": r.get("kind") or "track", "name": r.get("name") or "", "subtitle": r.get("subtitle") or "",
               "cover_url": r.get("cover_url") or "", "albums": albums[:100]}
    else:
        songs = _dt_call(a.dt_client.search, q)
        out = {"kind": "search", "name": q, "subtitle": "", "cover_url": "", "albums": []}
    out["songs"] = [{**downtify.song_view(s), "raw": s} for s in songs[:downtify.MAX_BATCH] if isinstance(s, dict)]
    return jsonify(out)


@bp.post("/api/admin/downtify/add")
@admin_required
def admin_downtify_add():
    a = _addons()
    _dt_ready(a)
    b = body()
    songs = b.get("songs")
    if not isinstance(songs, list) or not songs:
        raise ApiError(422, "no_songs", "Pick at least one song.")
    rights = workers.rights_from_body(b)
    if rights and "confirmed" in rights:
        rights["confirmed"] = rights["confirmed"] in (True, 1, "1", "true")
    if rights and not rights.get("basis"):
        rights["basis"] = workers.infer_basis(rights.get("licence"))
    info = {"already_coming": 0}
    ids = _dt_call(downtify.add_songs, gs(), a.dt_client, songs, rights, _uid(), info)
    coming = info["already_coming"]
    _audit("downtify.add", None, count=len(ids), already_coming=coming)
    a.dt_kick.set()
    return jsonify(ids=ids, already_coming=coming, imports=downtify.imports_out(db())), 202


@bp.get("/api/admin/downtify/imports")
@admin_required
def admin_downtify_imports():
    return jsonify(items=downtify.imports_out(db()))


@bp.post("/api/admin/downtify/imports/<int:iid>/retry")
@admin_required
def admin_downtify_retry(iid):
    a = _addons()
    _dt_ready(a)
    _dt_call(downtify.retry, gs(), a.dt_client, iid)
    a.dt_kick.set()
    return jsonify(ok=True)


@bp.delete("/api/admin/downtify/imports")
@admin_required
def admin_downtify_clear():
    n = db().x("DELETE FROM downtify_imports WHERE status IN ('done','failed')").rowcount
    return jsonify(removed=n)


@bp.post("/api/admin/downtify/import-folder")
@admin_required
def admin_downtify_import_folder():
    b = body()
    rights = workers.rights_from_body(b)
    if rights and "confirmed" in rights:
        rights["confirmed"] = rights["confirmed"] in (True, 1, "1", "true")
    if rights and not rights.get("basis"):
        rights["basis"] = workers.infer_basis(rights.get("licence"))
    res = downtify.import_leftovers(gs(), _uid(), rights)
    _audit("downtify.import_folder", None, queued=res["queued"])
    return jsonify(res), 202


@bp.post("/api/admin/downtify/setup")
@admin_required
def admin_downtify_setup():
    """Sign Songs in to Downtify again (and reset Downtify's own account if it has to). Runs in the background."""
    a = _addons()
    a.request("downtify-setup")
    _audit("downtify.setup")
    return jsonify(ok=True), 202


def _yt_wait(c):
    w = downtify.youtube_wait(c)
    return {"until": w["until"]} if w.get("until", 0) > now() else None


@bp.post("/api/admin/downtify/youtube-retry")
@admin_required
def admin_downtify_youtube_retry():
    """Stop waiting out YouTube's bot check and try the held songs now."""
    w = downtify.youtube_wait(cfg())
    if w.get("until", 0) > now():
        w["until"] = now()
        downtify._set_wait(cfg(), w)
    a = _addons()
    a.dt_kick.set()
    _audit("downtify.youtube_retry")
    return jsonify(ok=True)


# YouTube sign-in: a cookies.txt from a browser signed in to YouTube, which Downtify keeps and refreshes itself.
# It goes straight to Downtify and is never stored or logged by Songs.
@bp.get("/api/admin/downtify/cookies")
@admin_required
def admin_downtify_cookies():
    a = _addons()
    _dt_ready(a)
    return jsonify(_cookie_view(_dt_call(a.dt_client.cookies)))


def _cookie_view(st):
    h = st.get("health") or {}
    return {"configured": bool(st.get("configured")), "locked": bool(st.get("locked")),
            "updated_at": st.get("updated_at"), "state": h.get("state") or "unknown",
            "checked_at": h.get("checked_at"), "message": h.get("message"), "bot_check_at": h.get("bot_check_at")}


@bp.post("/api/admin/downtify/cookies")
@admin_required
def admin_downtify_cookies_upload():
    a = _addons()
    _dt_ready(a)
    data = request.get_data(cache=False, as_text=False)
    if not data or len(data) > 2 * 1024 * 1024:
        raise ApiError(422, "bad_file", "Choose the cookies.txt file you exported (at most 2 MB).")
    head = data[:4096].decode("utf-8", "replace")
    if "youtube.com" not in data.decode("utf-8", "replace") or "\t" not in head:
        raise ApiError(422, "bad_file", "That isn't a cookies.txt with YouTube cookies in it. Export it again "
                                        "with a cookies.txt exporter while signed in to YouTube.")
    st = _dt_call(a.dt_client.upload_cookies, data)
    _audit("downtify.cookies_upload")
    out = _cookie_view(st)
    out["warnings"] = [str(w)[:300] for w in (st.get("warnings") or [])][:5]
    return jsonify(out)


@bp.post("/api/admin/downtify/cookies/check")
@admin_required
def admin_downtify_cookies_check():
    a = _addons()
    _dt_ready(a)
    return jsonify(_cookie_view(_dt_call(a.dt_client.check_cookies)))


@bp.delete("/api/admin/downtify/cookies")
@admin_required
def admin_downtify_cookies_delete():
    a = _addons()
    _dt_ready(a)
    _dt_call(a.dt_client.delete_cookies)
    _audit("downtify.cookies_delete")
    return jsonify(ok=True)


# Audio sources: YouTube Music (with plain YouTube) always; SoundCloud as a second source when turned on.
@bp.get("/api/admin/downtify/sources")
@admin_required
def admin_downtify_sources():
    a = _addons()
    _dt_ready(a)
    prov = _dt_call(a.dt_client.settings).get("audio_providers") or ["youtube-music"]
    return jsonify(soundcloud="soundcloud" in prov)


@bp.post("/api/admin/downtify/sources")
@admin_required
def admin_downtify_sources_set():
    a = _addons()
    _dt_ready(a)
    on = body().get("soundcloud") in (True, 1, "1", "true")
    _dt_call(a.dt_client.update_settings, {"audio_providers": ["youtube-music", "soundcloud"] if on else ["youtube-music"]})
    _audit("downtify.sources", None, soundcloud=on)
    return jsonify(soundcloud=on)


@bp.post("/api/admin/downtify/restart")
@admin_required
def admin_downtify_restart():
    a = _addons()
    a.request("downtify-restart")
    _audit("downtify.restart")
    return jsonify(ok=True), 202


# Covers in search results come from the music services' image servers. Songs' pages only load images from Songs, so
# the admin page asks for them here. Only these image hosts, only images, at most 5 MB.
COVER_HOSTS = ("i.scdn.co", "mosaic.scdn.co", "image-cdn-ak.spotifycdn.com", "image-cdn-fa.spotifycdn.com",
               "lh3.googleusercontent.com", "yt3.googleusercontent.com", "yt3.ggpht.com", "i.ytimg.com",
               "e-cdns-images.dzcdn.net", "cdn-images.dzcdn.net", "cdns-images.dzcdn.net", "i1.sndcdn.com")


@bp.get("/api/admin/downtify/cover")
@admin_required
def admin_downtify_cover():
    import requests
    from urllib.parse import urlsplit
    url = request.args.get("url", "")
    u = urlsplit(url)
    if u.scheme != "https" or (u.hostname or "").lower() not in COVER_HOSTS or u.port not in (None, 443):
        raise ApiError(404, "not_found", "Not a cover from a known music service.")
    try:
        r = requests.get(url, timeout=10, stream=True, allow_redirects=False, headers={"User-Agent": "Songs"})
    except requests.RequestException:
        raise ApiError(404, "cover_unavailable", "The cover could not be loaded.")
    ct = r.headers.get("Content-Type", "")
    if r.status_code != 200 or not ct.startswith("image/"):
        r.close()
        raise ApiError(404, "not_found", "No cover there.")
    data = r.raw.read(5 * 1024 * 1024 + 1, decode_content=True)
    r.close()
    if len(data) > 5 * 1024 * 1024:
        raise ApiError(413, "too_large", "Cover too large.")
    resp = Response(data, mimetype=ct.split(";")[0])
    resp.headers["Cache-Control"] = "private, max-age=86400"
    return resp
