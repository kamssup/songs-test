"""The Android app's server side: app updates, version handshake and "Continue with Google" for the app.

Updates: CI builds the signed APK and commits it to android/release/ (songs.apk + latest.json). After a normal
`git pull` and restart, signed-in apps see the new version at GET /api/app/android and download it from
GET /api/app/android/songs.apk. These files live outside dist/, so only signed-in people can fetch them.
People install Songs with the Gaia Store app (STORE_PAGE): the website never hands out the APK, and a browser that
opens the APK address is sent to the store page. Only the app's own updater downloads it from here.

Google sign-in for the app (Google refuses sign-in inside an app's web view, so the app uses the phone's browser):
  1. The app opens  GET /api/auth/app/start?challenge=<base64url sha256 of a secret>  in a browser tab.
  2. The browser signs in (with an existing session, or through Google) and lands on GET /api/auth/app/done, which
     asks the person to confirm, then redirects to  songs://auth?code=<one-time code>.
  3. The app posts {code, verifier: the secret} to POST /api/auth/app/exchange and gets its own session cookie.
The code is single use, expires after two minutes and only works with the secret (PKCE), so a code caught by
another app is useless.
"""
from __future__ import annotations

import base64
import hashlib
import json
import re
import secrets
from pathlib import Path

from flask import Blueprint, Response, g, jsonify, redirect, request, send_file

import auth
import core
from auth import login_required
from core import ApiError, body, cfg, clean_str, db, now, sha256_hex

bp = Blueprint("app_android", __name__)

# Bump when the app needs something new from the server. The app checks it (android Compat.MIN_SERVER_API).
API_VERSION = 1

# Where people get the app: its page in the Gaia Store, which opens the Gaia Store app (or offers to install it).
STORE_PACKAGE = "online.gaiasentinel.store"
STORE_PAGE = "https://store.gaiake.com/app/com.abinaavk.songs"

APP_SCHEMES = ("songs", "songs-debug", "songs-desktop")     # Android app, its test build, the Windows app (desktop/)
CHALLENGE_COOKIE = "gs_app_challenge"
CODE_TTL = 120
CHALLENGE_TTL = 600
_B64URL = re.compile(r"^[A-Za-z0-9_-]{43,128}$")


def release_dir() -> Path:
    return Path(core.ROOT) / "android" / "release"


def latest_release() -> dict | None:
    """The APK on this server, from android/release/latest.json; None when there is none (or it is unreadable)."""
    d = release_dir()
    try:
        meta = json.loads((d / "latest.json").read_text("utf-8"))
    except (OSError, ValueError):
        return None
    apk = d / "songs.apk"
    if not isinstance(meta, dict) or not apk.is_file():
        return None
    try:
        code = int(meta.get("version_code") or 0)
    except (TypeError, ValueError):
        return None
    sha = str(meta.get("sha256") or "")
    if code <= 0 or not re.fullmatch(r"[0-9a-f]{64}", sha):
        return None
    return {"version_code": code, "version_name": str(meta.get("version_name") or ""), "size": apk.stat().st_size,
            "sha256": sha, "notes": str(meta.get("notes") or "")[:4000],
            "min_version_code": int(meta.get("min_version_code") or 0), "url": "/api/app/android/songs.apk"}


def config_extra() -> dict:
    """Fields added to GET /api/auth/config so the app can check versions before signing in."""
    rel = latest_release()
    return {"api_version": API_VERSION,
            "android": ({**{k: rel[k] for k in ("version_code", "version_name", "min_version_code")},
                         "store_url": STORE_PAGE, "store_package": STORE_PACKAGE} if rel else None),
            "windows": windows_public()}


# --------------------------------------------------------------------------- the Windows app (desktop/)
# CI (.github/workflows/desktop.yml) builds the installer; it is committed to desktop/release/ with latest.json, like
# the APK. Anyone may download it: the app is only a window onto this website and needs a Songs account to do anything.
def windows_dir() -> Path:
    return Path(core.ROOT) / "desktop" / "release"


def windows_release() -> dict | None:
    """The Windows installer on this server, from desktop/release/latest.json; None when there is none."""
    d = windows_dir()
    try:
        meta = json.loads((d / "latest.json").read_text("utf-8"))
    except (OSError, ValueError):
        return None
    exe = d / "Songs-Setup.exe"
    if not isinstance(meta, dict) or not exe.is_file():
        return None
    sha = str(meta.get("sha256") or "")
    if not re.fullmatch(r"[0-9a-f]{64}", sha):
        return None
    return {"version": str(meta.get("version") or ""), "size": exe.stat().st_size, "sha256": sha,
            "url": "/download/windows"}


def windows_public() -> dict | None:
    rel = windows_release()
    return {k: rel[k] for k in ("version", "size", "url")} if rel else None


@bp.get("/api/app/windows")
def windows_latest():
    rel = windows_release()
    if not rel:
        raise ApiError(404, "not_found", "This server has no Windows app yet.")
    return jsonify(rel)


@bp.get("/download/windows")
def windows_download():
    rel = windows_release()
    if not rel:
        raise ApiError(404, "not_found", "This server has no Windows app yet.")
    name = "Songs-Setup-" + (rel["version"] or "latest") + ".exe"
    resp = send_file(windows_dir() / "Songs-Setup.exe", mimetype="application/vnd.microsoft.portable-executable",
                     as_attachment=True, download_name=name, conditional=True, max_age=0)
    resp.headers["Cache-Control"] = "public, no-cache"
    return resp


@bp.get("/api/app/android")
@login_required
def android_latest():
    rel = latest_release()
    if not rel:
        raise ApiError(404, "not_found", "This server has no Android app yet.")
    return jsonify(rel)


@bp.post("/api/app/android/link")
def android_link():
    """Gone: the website used to hand out a download link here. People install Songs with the Gaia Store app now."""
    raise ApiError(410, "use_store", "Install Songs with the Gaia Store app.")


@bp.get("/api/app/android/songs.apk")
def android_apk():
    """The APK, for the app's own updater only. A person opening this address in a browser (an old link or bookmark)
    goes to the Songs page in the Gaia Store instead: the app is installed with the Gaia Store app."""
    if "text/html" in request.headers.get("Accept", ""):
        return redirect(STORE_PAGE, 302)
    if not g.get("user"):
        raise ApiError(401, "unauthorized", "Sign in required.")
    rel = latest_release()
    if not rel:
        raise ApiError(404, "not_found", "This server has no Android app yet.")
    resp = send_file(release_dir() / "songs.apk", mimetype="application/vnd.android.package-archive", as_attachment=True,
                     download_name=f"Songs-{rel['version_name'] or rel['version_code']}.apk", conditional=True, max_age=0)
    resp.headers["Cache-Control"] = "private, no-cache"
    return resp


# --------------------------------------------------------------------------- app sign-in through the browser
def _pending() -> tuple[str, str]:
    """(challenge, scheme) from this browser's sign-in-for-the-app cookie."""
    challenge, scheme, _nonce = (request.cookies.get(CHALLENGE_COOKIE, "").split("|") + ["", ""])[:3]
    return challenge, (scheme if scheme in APP_SCHEMES else APP_SCHEMES[0])


def _nonce() -> str:
    """The secret in this browser's sign-in cookie that the confirm button carries. Another app that starts a sign-in
    sets the cookie but never sees it, so it can't press the button for the person."""
    return (request.cookies.get(CHALLENGE_COOKIE, "").split("|") + ["", "", ""])[2]


def _to_app(scheme=None, **params):
    from urllib.parse import urlencode
    return redirect(f"{scheme or _pending()[1]}://auth?{urlencode(params)}", 302)


def app_login_pending() -> bool:
    """True while this browser is signing in on behalf of the app (Google's callback then returns to the app)."""
    return bool(request.cookies.get(CHALLENGE_COOKIE))


def to_app_failed(code: str):
    resp = _to_app(error=code)
    resp.delete_cookie(CHALLENGE_COOKIE, path="/api/auth")
    return resp


@bp.get("/api/auth/app/start")
def app_start():
    challenge = request.args.get("challenge", "")
    scheme = request.args.get("scheme", APP_SCHEMES[0])
    if not _B64URL.match(challenge):
        raise ApiError(422, "bad_value", "challenge must be a base64url SHA-256 value.")
    if scheme not in APP_SCHEMES:
        raise ApiError(422, "bad_value", "Unknown app.")
    d, c = db(), cfg()
    ok, _ = core.rate_hit(d, f"appstart:{core.client_ip()}", 30, 600)
    if not ok:
        raise ApiError(429, "rate_limited", "Slow down.")
    if g.get("user"):
        resp = redirect("/api/auth/app/done", 302)
    elif c.google_enabled:
        resp = redirect("/api/auth/google/start", 302)
    else:
        return _to_app(scheme, error="google_off")
    resp.set_cookie(CHALLENGE_COOKIE, f"{challenge}|{scheme}|{secrets.token_urlsafe(18)}", max_age=CHALLENGE_TTL, httponly=True, samesite="Lax",
                    secure=c.secure_cookie, path="/api/auth")
    return resp


@bp.get("/api/auth/app/done")
def app_done():
    challenge, _ = _pending()
    if not _B64URL.match(challenge):
        return _to_app(error="expired")
    if not g.get("user"):
        return to_app_failed("signin_failed")
    # The person confirms in their browser before the app gets a session, so an app that opens this page on its own
    # (with its own secret) can't sign itself in with the browser's account.
    nonce = _nonce()
    if not nonce or not secrets.compare_digest(request.args.get("confirm", ""), nonce):
        return _confirm_page(nonce)
    d = db()
    code = secrets.token_urlsafe(32)
    d.x("DELETE FROM app_logins WHERE created_at<?", (now() - CODE_TTL,))
    d.x("INSERT INTO app_logins(code_hash,challenge,user_id,created_at) VALUES (?,?,?,?)",
        (sha256_hex(code), challenge, g.user["id"], now()))
    resp = _to_app(code=code)
    resp.delete_cookie(CHALLENGE_COOKIE, path="/api/auth")
    return resp


def _confirm_page(nonce: str):
    import html
    from urllib.parse import quote
    u = g.user
    who = html.escape(u["display_name"] or u["email"])
    email = html.escape(u["email"])
    go = f"/api/auth/app/done?confirm={quote(nonce)}"
    page = f"""<!DOCTYPE html><html lang="en"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
<title>Sign in to the Songs app?</title><meta name="referrer" content="no-referrer">
<style>body{{margin:0;font:16px/1.5 system-ui,sans-serif;background:#121212;color:#f2f2f2;display:grid;place-items:center;min-height:100vh}}
main{{max-width:360px;padding:28px;text-align:center}}h1{{font-size:22px;margin:0 0 8px}}p{{color:#b3b3b3;margin:0 0 24px}}
a.b{{display:block;padding:14px;border-radius:999px;background:#ff5e7e;color:#fff;font-weight:700;text-decoration:none;margin-bottom:12px}}
a.c{{color:#b3b3b3}}</style></head><body><main>
<h1>Sign in to the Songs app?</h1><p>The Songs app will be signed in as <strong>{who}</strong> ({email}).
Only continue if you just chose Continue with Google in the Songs app on this phone or computer.</p>
<a class="b" href="{html.escape(go)}" data-testid="app-confirm">Continue to the app</a><a class="c" href="/">Not now</a></main></body></html>"""
    resp = Response(page, mimetype="text/html")
    resp.headers["Cache-Control"] = "no-store"
    resp.headers["X-Frame-Options"] = "DENY"
    return resp


@bp.post("/api/auth/app/exchange")
def app_exchange():
    d = db()
    ok, retry = core.rate_hit(d, f"appex:{core.client_ip()}", 20, 600)
    if not ok:
        raise ApiError(429, "rate_limited", "Too many tries. Wait a moment.", retry_after=retry)
    b = body()
    code, verifier = str(b.get("code") or ""), str(b.get("verifier") or "")
    row = d.one("SELECT * FROM app_logins WHERE code_hash=?", (sha256_hex(code),)) if code else None
    if row:
        d.x("DELETE FROM app_logins WHERE code_hash=?", (row["code_hash"],))     # single use, even when it fails below
    want = base64.urlsafe_b64encode(hashlib.sha256(verifier.encode()).digest()).rstrip(b"=").decode()
    if not row or row["created_at"] < now() - CODE_TTL or not secrets.compare_digest(want, row["challenge"]):
        raise ApiError(401, "invalid_code", "That sign-in link has expired. Try again.")
    u = d.one("SELECT * FROM users WHERE id=?", (row["user_id"],))
    if not u or u["disabled"]:
        raise ApiError(403, "account_disabled", "This account is disabled.")
    name = clean_str(b.get("device_name"), 60) or "Songs app on Android"
    core.log_activity(d, u["id"], "login", {"via": "windows_app" if "Windows" in name else "android_app"})
    resp = jsonify(user=auth.user_public(u))
    return auth.set_cookie(resp, auth.create_session(u["id"], name))
