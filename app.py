"""Songs application factory, Waitress launcher and maintenance CLI.

Usage:
  python app.py [serve]            run the server (Waitress, GSONGS_THREADS threads, default 64)
  python app.py migrate            apply database migrations
  python app.py backup <dir>       consistent DB snapshot + copy of library/covers
  python app.py create-admin ...   (see auth.py)  /  set-password ...
"""
from __future__ import annotations

import gzip
import importlib
import logging
import mimetypes
import os
import shutil
import signal
import socket
import sqlite3
import sys
import threading
from pathlib import Path

from markupsafe import escape
from flask import Flask, g, jsonify, make_response, request, send_from_directory
from werkzeug.exceptions import HTTPException

import auth
import core
import library_sync
from core import ApiError, Config, GS

BLUEPRINTS = ["auth", "library", "stream", "player", "me", "playlists", "admin", "uploads", "contribute", "api_v1", "downloads", "app_android", "integrations", "jam", "cast"]
# Every open tab or phone keeps one live-update stream (one thread) open, and songs stream on more threads, so 16 ran out
# with a few devices and the site froze. Threads are cheap; raise GSONGS_THREADS for a bigger household.
THREADS = max(8, int(os.environ.get("GSONGS_THREADS") or 64))
SWEEP_INTERVAL = 5.0
REALTIME_POLL = 0.25
JAM_TICK = 2.0
MAINTENANCE_INTERVAL = 3600.0

# Google's Cast script, loaded only when someone asks to cast (frontend/src/player/cast-sdk.js).
# Only its own folders: the rest of gstatic.com hosts libraries that would weaken this policy. Without a scheme it is the
# page's own (https on a real server); the script loads its parts that way, so https here broke it on http://localhost.
CAST_SRC = "www.gstatic.com/cv/js/sender/ www.gstatic.com/cast/sdk/ www.gstatic.com/eureka/clank/"
CSP = (f"default-src 'self'; script-src 'self' {CAST_SRC}; style-src 'self' 'unsafe-inline'; img-src 'self' data: blob:; "
       "media-src 'self' blob:; font-src 'self'; connect-src 'self'; worker-src 'self'; manifest-src 'self'; "
       "object-src 'none'; base-uri 'self'; frame-ancestors 'none'; form-action 'self' https://accounts.google.com")

log = logging.getLogger("songs")
# Browsers expect this type for the install manifest; Python's own table may not know the extension.
mimetypes.add_type("application/manifest+json", ".webmanifest")


def _register_blueprints(app: Flask):
    for name in BLUEPRINTS:
        try:
            mod = importlib.import_module(f"routes.{name}")
        except ModuleNotFoundError as e:
            if e.name == f"routes.{name}":
                log.info("blueprint routes.%s not present; skipped", name)
                continue
            raise
        app.register_blueprint(mod.bp)
    import oauth_google
    app.register_blueprint(oauth_google.bp)


def _error_json(status, code, message, **extra):
    resp = jsonify(error=code, message=message, **extra)
    resp.status_code = status
    return resp


def _install_handlers(app: Flask):
    @app.errorhandler(ApiError)
    def api_error(e: ApiError):
        resp = _error_json(e.status, e.code, e.message, **e.extra)
        if e.status == 429 and "retry_after" in e.extra:
            resp.headers["Retry-After"] = str(e.extra["retry_after"])
        return resp

    codes = {400: "bad_request", 401: "unauthorized", 403: "forbidden", 404: "not_found", 405: "method_not_allowed",
             408: "timeout", 413: "too_large", 415: "unsupported_media_type", 416: "range_not_satisfiable", 429: "rate_limited"}

    @app.errorhandler(HTTPException)
    def http_error(e: HTTPException):
        if e.code == 404 and not request.path.startswith("/api/"):
            return spa(request.path.lstrip("/"))
        if e.code and e.code < 400:
            return e
        resp = _error_json(e.code or 500, codes.get(e.code, "error"), e.description or e.name)
        if e.code == 405 and getattr(e, "valid_methods", None):
            resp.headers["Allow"] = ", ".join(e.valid_methods)
        if e.code == 416:
            return e
        return resp

    @app.errorhandler(Exception)
    def crash(e):
        log.exception("unhandled error on %s %s", request.method, request.path)
        return _error_json(500, "server_error", "Something went wrong on the server.")

    def spa(path):
        return app.view_functions["spa"](path)


def _install_hooks(app: Flask):
    @app.before_request
    def _identity():
        if not request.path.startswith("/api/"):
            g.user = None
            return
        auth.load_identity()
        auth.csrf_check()

    app.after_request(library_sync.after_request)

    @app.after_request
    def _headers(resp):
        if request.path == "/navidrome" or request.path.startswith("/navidrome/"):
            return resp   # Navidrome's own pages carry their own headers
        h = resp.headers
        h.setdefault("Content-Security-Policy", CSP)
        h.setdefault("X-Content-Type-Options", "nosniff")
        h.setdefault("X-Frame-Options", "DENY")
        h.setdefault("Referrer-Policy", "same-origin")
        h.setdefault("Permissions-Policy", "camera=(), microphone=(), geolocation=()")
        h.setdefault("Cross-Origin-Opener-Policy", "same-origin")
        if core.cfg().secure_cookie:
            h.setdefault("Strict-Transport-Security", "max-age=31536000; includeSubDomains")
        if request.path.startswith("/api/") and "Cache-Control" not in h:
            h["Cache-Control"] = "no-store"
        return _gzip_json(resp)


GZIP_MIN = 1024


def _gzip_json(resp):
    """Compresses API answers. The player state carries the whole queue (about 220 KB with 500 songs, 6 % of that
    compressed), and a phone on a weak connection waits for it at every skip. The event stream compresses itself
    (routes/player.py); audio and images are already compressed."""
    if (resp.mimetype != "application/json" or resp.is_streamed or resp.direct_passthrough or resp.status_code == 206
            or "Content-Encoding" in resp.headers):
        return resp
    resp.vary.add("Accept-Encoding")
    if "gzip" not in request.accept_encodings:
        return resp
    data = resp.get_data()
    if len(data) >= GZIP_MIN:
        resp.set_data(gzip.compress(data, 5, mtime=0))
        resp.headers["Content-Encoding"] = "gzip"
    return resp


GETTING_READY = """<!doctype html><html lang="en"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
<meta http-equiv="refresh" content="5"><title>Songs</title><style>body{margin:0;min-height:100vh;display:grid;place-items:center;
background:#100E1F;color:#F3F0FF;font:16px system-ui,sans-serif;text-align:center;padding:0 1.2em}p{color:#A9A3C7;margin:.4em 0 0}</style></head>
<body><main><h1>Songs is getting its website ready</h1><p>%s</p></main></body></html>"""


def _getting_ready_page(c) -> str:
    """The page shown until the first website build is done (only on the first start after installing or moving to
    server-side builds; later updates keep showing the last build while the next one is made)."""
    import html
    import sitebuild
    try:
        st = sitebuild.status(c)
    except Exception:   # noqa: BLE001 - this page must always show
        st = {}
    if st.get("state") in ("failed", "stopped") and st.get("error"):
        msg = ("The website could not be built: " + html.escape(str(st["error"])) +
               " Songs tries again by itself; the app and its API keep working meanwhile.")
    else:
        step = html.escape(str(st.get("step") or "")) if st.get("state") == "building" else ""
        msg = "This takes a few minutes the first time. The page refreshes by itself." + (f" Now: {step}." if step else "")
    return GETTING_READY % msg


def _install_frontend(app: Flask, dist_for):
    @app.get("/api/health")
    def health():
        d = core.db()
        d.one("SELECT 1")
        site = "ready" if dist_for() is not None else "building"
        return jsonify(ok=True, version=core.VERSION, schema=core.current_version(d), site=site)

    @app.route("/api/<path:rest>", methods=["GET", "POST", "PUT", "PATCH", "DELETE"])
    def api_404(rest):
        raise ApiError(404, "not_found", "No such endpoint.")

    @app.get("/sw.js")
    def sw():
        dist = dist_for()
        if dist is None:
            raise ApiError(404, "not_found", "No service worker.")
        f = dist / "sw.js"
        if not f.is_file():
            raise ApiError(404, "not_found", "No service worker.")
        resp = send_from_directory(dist, "sw.js", mimetype="text/javascript", max_age=0)
        resp.headers["Cache-Control"] = "no-cache, no-store, must-revalidate"
        resp.headers["Service-Worker-Allowed"] = "/"
        return resp

    @app.get("/", defaults={"path": ""})
    @app.get("/<path:path>")
    def spa(path):
        if path.startswith("api/") or path == "api":
            raise ApiError(404, "not_found", "No such endpoint.")
        dist = dist_for()
        if dist is None and not os.environ.get("GSONGS_DIST"):
            # 200, not 503: Songs itself is up (the API and the Android app work), only the website is still being
            # built. Deploy tools check this page, and a 503 here made them undo an update that was fine.
            resp = make_response(_getting_ready_page(core.cfg()), 200)
            resp.headers["Cache-Control"] = "no-store"
            resp.headers["Retry-After"] = "5"
            resp.headers["X-Songs-Site"] = "building"
            return resp
        index = dist / "index.html" if dist else None
        if index is None or not index.is_file():
            resp = make_response("Songs frontend is not built. Run: npm install && npm run build", 503)
            resp.mimetype = "text/plain"
            return resp
        if path:
            f = (dist / path).resolve()
            if dist.resolve() in f.parents and f.is_file():
                resp = send_from_directory(dist, path, max_age=0)
                if path.startswith("assets/"):
                    resp.headers["Cache-Control"] = "public, max-age=31536000, immutable"
                elif path.endswith(".html") or path.startswith(("icons/", "favicon")) or path.endswith(".webmanifest"):
                    # icons and the manifest keep their names, so the browser must check for a new version each time
                    resp.headers["Cache-Control"] = "no-cache"
                else:
                    resp.headers["Cache-Control"] = "public, max-age=3600"
                return resp
            if "." in path.rsplit("/", 1)[-1]:   # missing asset: real 404, not the app shell
                raise ApiError(404, "not_found", "File not found.")
        resp = make_response(_index_html(index, core.cfg()))
        resp.mimetype = "text/html"
        resp.headers["Cache-Control"] = "no-cache"
        return resp


def _index_html(index: Path, c) -> str:
    """The app page with link-preview tags (WhatsApp, Telegram, Slack...). They need full addresses, which only the
    server knows (GSONGS_BASE_URL, else the address the visitor used), so they are added here, not at build time.
    Every page shows the same generic preview: songs and playlists need a login, so their names stay private."""
    html = index.read_text(encoding="utf-8")
    base = c.base_url or request.host_url.rstrip("/")
    title = "Songs"
    desc = "Your own music library, streamed anywhere."
    tags = "".join([
        '<meta property="og:type" content="website" />',
        '<meta property="og:site_name" content="Songs" />',
        '<meta property="og:title" content="%s" />' % title,
        '<meta property="og:description" content="%s" />' % desc,
        '<meta property="og:url" content="%s" />' % escape(base + request.path),
        '<meta property="og:image" content="%s/og.png?v=1" />' % escape(base),
        '<meta property="og:image:width" content="1200" /><meta property="og:image:height" content="630" />',
        '<meta property="og:image:alt" content="Songs: your own music library, streamed anywhere." />',
        '<meta name="twitter:card" content="summary_large_image" />',
    ])
    return html.replace("</head>", tags + "</head>", 1)


# --------------------------------------------------------------------------- background threads
AUDIT_IP_DAYS = 365


def maintenance_once(gs: GS):
    d, t = gs.db, core.now()
    d.x("DELETE FROM sessions WHERE expires_at<?", (t,))
    d.x("DELETE FROM rate_limits WHERE ts<?", (t - 86400,))
    d.x("DELETE FROM idempotency_keys WHERE created_at<?", (t - 86400,))
    d.x("DELETE FROM oauth_states WHERE created_at<?", (t - 3600,))
    d.x("DELETE FROM pending_links WHERE expires_at<?", (t,))
    d.x("DELETE FROM password_resets WHERE expires_at<?", (t - 86400,))
    # The admin log keeps what happened, but the address it came from only for a year (the privacy page says so).
    d.x("UPDATE audit_log SET ip=NULL WHERE ip IS NOT NULL AND ts<?", (t - AUDIT_IP_DAYS * 86400,))
    try:
        import workers
        workers.purge_deleted(gs)
    except Exception:
        log.exception("purge_deleted failed")


def _loop(stop: threading.Event, interval, fn, name):
    while not stop.wait(interval):
        try:
            fn()
        except Exception:
            log.exception("%s failed", name)


def start_background(app: Flask, gs: GS):
    import player_state
    stop = threading.Event()
    gs.stop = stop
    import jam
    for name, interval, fn in (("sweeper", SWEEP_INTERVAL, lambda: player_state.reap_all(gs)),
                               ("maintenance", MAINTENANCE_INTERVAL, lambda: maintenance_once(gs)),
                               # events other Songs processes wrote (several gunicorn workers), see player_state.Hub
                               ("realtime", REALTIME_POLL, lambda: gs.hub.poll_once()),
                               ("jam", JAM_TICK, lambda: jam.tick(gs))):
        threading.Thread(target=_loop, args=(stop, interval, fn, name), name="gs-" + name, daemon=True).start()
    import streamcopy
    streamcopy.start(gs, stop)


def _rebuild_event(gs: GS, uid, event):
    """An event another process sent without its data (a listener's "state"), rebuilt here from the database."""
    import player_state
    if event == "state":
        st = player_state.load(gs, uid)
        return player_state.state_out(gs, uid, st, None, player_state._user_admin(gs, uid))
    return None


# --------------------------------------------------------------------------- factory
def create_app(config=None) -> Flask:
    c = config if isinstance(config, Config) else Config(config)
    c.ensure_dirs()
    logging.basicConfig(level=logging.INFO if not c.testing else logging.WARNING,
                        format="%(asctime)s %(levelname)s %(name)s: %(message)s")
    app = Flask(__name__, static_folder=None)
    app.config.update(TESTING=c.testing, MAX_CONTENT_LENGTH=(c.max_upload_mb + 8) * 1024 * 1024, JSON_SORT_KEYS=False)
    app.json.sort_keys = False
    app.json.ensure_ascii = False

    gs = GS(c)
    app.extensions["gs"] = gs
    core.migrate(gs.db)

    import player_state
    import workers
    gs.hub = player_state.Hub()
    gs.hub.attach_db(gs.db)
    gs.hub.rebuild = lambda uid, event: _rebuild_event(gs, uid, event)
    gs.jobs = workers.JobQueue(gs, c.workers)
    gs.stop = threading.Event()

    if c.trust_proxy:
        from werkzeug.middleware.proxy_fix import ProxyFix
        app.wsgi_app = ProxyFix(app.wsgi_app, x_for=1, x_proto=1, x_host=1)

    import sitebuild
    _install_hooks(app)
    _register_blueprints(app)
    _install_frontend(app, lambda: sitebuild.live_dist(c))
    _install_handlers(app)

    if c.workers > 0:
        gs.jobs.start()
    if c.background and not c.testing:
        start_background(app, gs)
    if c.addons:
        import addons
        gs.addons = addons.Addons(gs)
        gs.addons.start()
    return app


# Lazy WSGI entry point so `gunicorn app:app` works. Built on first access only, so
# importing this module (tests, CLI) has no side effects. Several gunicorn workers work: realtime events and Jams
# are shared through SQLite (player_state.Hub, jam.py).
_wsgi_app = None


def __getattr__(name):
    global _wsgi_app
    if name in ("app", "application"):
        if _wsgi_app is None:
            _wsgi_app = create_app()
        return _wsgi_app
    raise AttributeError(name)


# --------------------------------------------------------------------------- CLI
def port_free(host, port) -> bool:
    s = socket.socket(socket.AF_INET6 if ":" in host else socket.AF_INET, socket.SOCK_STREAM)
    try:
        s.bind((host, port))
        return True
    except OSError:
        return False
    finally:
        s.close()


def serve():
    c = Config()
    if not port_free(c.host, c.port):
        print(f"ERROR: {c.host}:{c.port} is already in use. Stop the other process or set GSONGS_PORT to a free port.",
              file=sys.stderr)
        return 1
    app = create_app(c)
    # systemd stops Songs with SIGTERM: exit normally so Navidrome and Downtify are stopped with it
    signal.signal(signal.SIGTERM, lambda *_: sys.exit(0))
    from waitress import serve as wserve
    print(f"Songs {core.VERSION} listening on http://{c.host}:{c.port}  (data: {c.data})")
    if not c.ffmpeg:
        print("WARNING: ffmpeg not found; uploads cannot be processed. Install ffmpeg or set GSONGS_FFMPEG.", file=sys.stderr)
    wserve(app, host=c.host, port=c.port, threads=THREADS, ident="Songs", channel_timeout=120,
           max_request_body_size=(c.max_upload_mb + 8) * 1024 * 1024)
    return 0


def backup(dest) -> int:
    c = Config()
    dest = Path(dest).expanduser().resolve()
    if c.data == dest or c.data in dest.parents:
        print("ERROR: backup destination must be outside the data directory.", file=sys.stderr)
        return 1
    dest.mkdir(parents=True, exist_ok=True)
    if not c.db_path.exists():
        print("ERROR: no database at " + str(c.db_path), file=sys.stderr)
        return 1
    src = sqlite3.connect(str(c.db_path))
    out = sqlite3.connect(str(dest / "gaia.db"))
    try:
        src.backup(out)
    finally:
        out.close()
        src.close()
    for sub in ("library", "covers", "uploads"):
        if (c.data / sub).is_dir():
            shutil.copytree(c.data / sub, dest / sub, dirs_exist_ok=True)
    print(f"Backup written to {dest}")
    return 0


def main(argv=None) -> int:
    argv = list(sys.argv[1:] if argv is None else argv)
    cmd = argv[0] if argv else "serve"
    if cmd == "serve":
        return serve()
    if cmd == "migrate":
        c = Config()
        c.ensure_dirs()
        v = core.migrate(core.Database(c.db_path))
        print(f"Database at schema version {v}.")
        return 0
    if cmd == "backup":
        if len(argv) < 2:
            print("usage: python app.py backup <dir>", file=sys.stderr)
            return 2
        return backup(argv[1])
    if cmd in ("create-admin", "set-password"):
        auth.cli(argv)
        return 0
    print(__doc__)
    return 2


if __name__ == "__main__":
    sys.exit(main())
