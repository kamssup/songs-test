"""Account endpoints: config, login/register, sessions, password reset, profile."""
from __future__ import annotations

import secrets

from flask import Blueprint, g, jsonify, request

import auth
import core
import workers
from auth import login_required
from core import ApiError, body, cfg, clean_str, db, now, sha256_hex

bp = Blueprint("auth", __name__)


def _gs():
    return core.gs()


@bp.get("/api/auth/config")
def config():
    d, c = db(), cfg()
    n = d.one("SELECT COUNT(*) c FROM users")["c"]
    from routes.app_android import config_extra
    return jsonify(registration=core.registration_mode(d, c), google=c.google_enabled, setup_needed=(n == 0),
                   transcoding=core.transcoding(core.gs()), downloads=bool(core.get_setting(d, "allow_downloads")),
                   wrapped_years=core.wrapped_years(d), stream_formats=_stream_formats(),
                   mail=bool(c.smtp_host), operator=operator(d),
                   **config_extra())


def operator(d) -> dict:
    """Who runs this server, for the privacy and terms pages (Admin > Settings). Empty strings when not filled in."""
    return {"name": core.get_setting(d, "operator_name") or "", "email": core.get_setting(d, "contact_email") or ""}


def _stream_formats() -> list[str]:
    """Formats the stream route can send besides the uploaded file (streamcopy.py makes them in the background)."""
    import streamcopy
    return ["opus"] if streamcopy.enabled(core.gs()) else []


@bp.get("/api/version")
def version():
    """What Settings, About and the Admin dashboard show: one Songs version for the server, the website and the app."""
    import sitebuild
    from routes.app_android import latest_release
    rel = core.RELEASE
    cur = sitebuild.current(cfg())
    app = latest_release()
    return jsonify(version=core.VERSION, date=rel.get("date"), whats_new=list(rel.get("whats_new") or [])[:20],
                   site_built_at=cur.get("at"),
                   android=({"version_name": app["version_name"], "version_code": app["version_code"]} if app else None))


@bp.get("/api/me")
@login_required
def me():
    return jsonify(user=auth.user_public(g.user))


APPROVAL_PENDING = ("Thanks for signing up. An admin needs to approve your account before your first sign-in. "
                    "Once it is approved you can sign in any time.")


def _login_response(user, status=200):
    raw = auth.create_session(user["id"])
    resp = jsonify(user=auth.user_public(user))
    resp.status_code = status
    return auth.set_cookie(resp, raw)


@bp.post("/api/auth/login")
def login():
    d = db()
    b = body()
    email = clean_str(b.get("email"), 254).lower()
    pw = b.get("password") or ""
    ip = core.client_ip()
    key = f"login:{ip}:{email}"
    if core.rate_count(d, key, auth.LOGIN_WINDOW) >= auth.LOGIN_LIMIT:
        raise ApiError(429, "rate_limited", "Too many failed attempts. Try again in 15 minutes.", retry_after=auth.LOGIN_WINDOW)
    u = d.one("SELECT * FROM users WHERE email=?", (email,)) if email else None
    ok = False
    if u and u["password_hash"] and not u["disabled"]:
        ok = auth.verify_password(u["password_hash"], pw if isinstance(pw, str) else "")
    else:
        auth.dummy_verify(pw if isinstance(pw, str) else "")
    if not ok:
        core.rate_add(d, key)
        core.audit(d, "login_failed", email, {"ip": ip})
        raise ApiError(401, "invalid_credentials", "Incorrect email or password.")
    core.rate_clear(d, key)
    if not u["approved"]:
        raise ApiError(403, "approval_pending", APPROVAL_PENDING)
    core.log_activity(d, u["id"], "login", {"via": "password"})
    return _login_response(u)


@bp.post("/api/auth/register")
def register():
    d, c = db(), cfg()
    b = body()
    ok, retry = core.rate_hit(d, f"register:{core.client_ip()}", 20, 3600)
    if not ok:
        raise ApiError(429, "rate_limited", "Too many registrations from this address.", retry_after=retry)
    if d.one("SELECT COUNT(*) c FROM users")["c"] == 0:
        raise ApiError(403, "setup_needed", "Create the first admin with: python app.py create-admin --email you@example.com")
    mode = core.registration_mode(d, c)
    if mode == "closed":
        raise ApiError(403, "registration_closed", "Registration is closed.")
    email = clean_str(b.get("email"), 254).lower()
    if not core.valid_email(email):
        raise ApiError(422, "bad_email", "Enter a valid email address.")
    auth.check_password_policy(b.get("password"))
    code = clean_str(b.get("invite"), 100)
    inv = None
    if mode == "invite" or code:
        inv = d.one("SELECT * FROM invites WHERE code_hash=?", (sha256_hex(code),)) if code else None
        if not inv or inv["uses"] >= inv["max_uses"] or (inv["expires_at"] and inv["expires_at"] < now()) \
                or (inv["email"] and inv["email"].lower() != email):
            raise ApiError(403, "invalid_invite", "A valid invite code is required.")
    if d.one("SELECT 1 FROM users WHERE email=?", (email,)):
        raise ApiError(409, "email_taken", "That email is already registered.")
    waits = mode == "approval" and not inv
    with d.tx():
        if inv:
            cur = d.x("UPDATE invites SET uses=uses+1 WHERE id=? AND uses<max_uses", (inv["id"],))
            if cur.rowcount != 1:
                raise ApiError(403, "invalid_invite", "Invite already used.")
        role = inv["role"] if inv else "user"
        uid = auth.create_user(d, email, b.get("password"), clean_str(b.get("display_name"), 60), role)
        if waits:
            d.x("UPDATE users SET approved=0 WHERE id=?", (uid,))
    core.log_activity(d, uid, "register", {"invite": bool(inv), "waiting": waits})
    core.audit(d, "register", uid, {"email": email, "waiting": waits}, user_id=uid)
    if waits:
        return jsonify(pending=True, message=APPROVAL_PENDING), 202
    return _login_response(d.one("SELECT * FROM users WHERE id=?", (uid,)), 201)


@bp.post("/api/auth/logout")
def logout():
    resp = jsonify(ok=True)
    if g.get("session_id"):
        db().x("DELETE FROM sessions WHERE id=?", (g.session_id,))
        core.log_activity(db(), g.user["id"], "logout", {})
    return auth.clear_cookie(resp)


@bp.post("/api/auth/logout-all")
@login_required
def logout_all():
    db().x("DELETE FROM sessions WHERE user_id=?", (g.user["id"],))
    core.log_activity(db(), g.user["id"], "logout", {"all": True})
    return auth.clear_cookie(jsonify(ok=True))


# ---- password reset
@bp.post("/api/auth/reset/request")
def reset_request():
    d, c = db(), cfg()
    email = clean_str(body().get("email"), 254).lower()
    ok, _ = core.rate_hit(d, f"reset:{core.client_ip()}:{email}", 5, 3600)
    u = d.one("SELECT * FROM users WHERE email=? AND disabled=0", (email,)) if ok and email else None
    # The emailed link is built from the server's own address (GSONGS_BASE_URL). Without it, only a request made to a
    # home-network address may name the site: a request's Host header is whatever the sender typed, and a forged one
    # would mail the person a link to someone else's site.
    if u and (c.base_url or _local_host(request.host)):
        link = make_reset_link(d, c, u["id"])
        core.send_mail(c, u["email"], "Reset your Songs password", f"Use this link within 1 hour:\n{link}\n")
    return jsonify(ok=True)   # same answer whether or not the account exists


def _local_host(host: str) -> bool:
    import ipaddress
    name = host.rsplit(":", 1)[0].strip("[]").lower()
    if name in ("localhost",) or name.endswith(".local"):
        return True
    try:
        ip = ipaddress.ip_address(name)
    except ValueError:
        return False
    return ip.is_private or ip.is_loopback


def make_reset_link(d, c, uid) -> str:
    raw = secrets.token_urlsafe(32)
    d.x("INSERT INTO password_resets(user_id,token_hash,expires_at) VALUES (?,?,?)", (uid, sha256_hex(raw), now() + 3600))
    base = c.base_url or request.host_url.rstrip("/")
    return f"{base}/reset-password?token={raw}"


@bp.post("/api/auth/reset/confirm")
def reset_confirm():
    d = db()
    b = body()
    auth.check_password_policy(b.get("password"))
    r = d.one("SELECT * FROM password_resets WHERE token_hash=?", (sha256_hex(clean_str(b.get("token"), 200)),))
    if not r or r["used"] or r["expires_at"] < now():
        raise ApiError(400, "invalid_token", "This reset link is invalid or expired.")
    with d.tx():
        d.x("UPDATE password_resets SET used=1 WHERE id=?", (r["id"],))
        d.x("UPDATE users SET password_hash=? WHERE id=?", (auth.hash_password(b["password"]), r["user_id"]))
        d.x("DELETE FROM sessions WHERE user_id=?", (r["user_id"],))
    core.log_activity(d, r["user_id"], "password_change", {"via": "reset"})
    return jsonify(ok=True)


# ---- profile
@bp.patch("/api/me")
@login_required
def patch_me():
    name = clean_str(body().get("display_name"), 60)
    if not name:
        raise ApiError(422, "bad_value", "display_name required.")
    db().x("UPDATE users SET display_name=? WHERE id=?", (name, g.user["id"]))
    return jsonify(user=auth.user_public(db().one("SELECT * FROM users WHERE id=?", (g.user["id"],))))


@bp.post("/api/me/password")
@login_required
def change_password():
    d, b = db(), body()
    u = g.user
    if u["password_hash"] and not auth.verify_password(u["password_hash"], b.get("current") or ""):
        raise ApiError(403, "wrong_password", "Current password is incorrect.")
    auth.check_password_policy(b.get("new"))
    d.x("UPDATE users SET password_hash=? WHERE id=?", (auth.hash_password(b["new"]), u["id"]))
    d.x("DELETE FROM sessions WHERE user_id=? AND id!=?", (u["id"], g.session_id))
    core.log_activity(d, u["id"], "password_change", {})
    return jsonify(ok=True)


@bp.post("/api/me/avatar")
@login_required
def avatar():
    f = request.files.get("file") or request.files.get("image") or request.files.get("avatar")
    if not f:
        raise ApiError(400, "no_file", "Attach an image as multipart field 'file'.")
    gs = _gs()
    data = f.read(workers.MAX_IMAGE_BYTES + 1)
    crop = None
    try:
        vals = [float(request.form[k]) for k in ("crop_x", "crop_y", "crop_size")]
        if all(0 <= v <= 1 for v in vals) and vals[2] > 0:
            crop = tuple(vals)
    except (KeyError, ValueError):
        crop = None
    iid = workers.process_image(gs, data, "avatar", g.user["id"], crop=crop)
    old = g.user["avatar_id"]
    db().x("UPDATE users SET avatar_id=? WHERE id=?", (iid, g.user["id"]))
    if old:
        workers.delete_image_files(gs, old)
        db().x("DELETE FROM images WHERE id=?", (old,))
    return jsonify(user=auth.user_public(db().one("SELECT * FROM users WHERE id=?", (g.user["id"],))))


@bp.delete("/api/me/avatar")
@login_required
def avatar_remove():
    """Back to initials."""
    gs, old = _gs(), g.user["avatar_id"]
    db().x("UPDATE users SET avatar_id=NULL WHERE id=?", (g.user["id"],))
    if old:
        workers.delete_image_files(gs, old)
        db().x("DELETE FROM images WHERE id=?", (old,))
    return jsonify(user=auth.user_public(db().one("SELECT * FROM users WHERE id=?", (g.user["id"],))))


@bp.delete("/api/me")
@login_required
def delete_me():
    d, b, u = db(), body(), g.user
    if u["password_hash"]:
        if not auth.verify_password(u["password_hash"], b.get("password") or ""):
            raise ApiError(403, "wrong_password", "Password is incorrect.")
    elif (b.get("confirm_email") or "").lower() != u["email"].lower():
        raise ApiError(403, "confirm_required", "Type the email of this account to confirm.")
    if u["role"] == "admin" and d.one("SELECT COUNT(*) c FROM users WHERE role='admin' AND disabled=0")["c"] <= 1:
        raise ApiError(409, "last_admin", "You are the only admin; promote someone else first.")
    # The admin log keeps that an account was deleted, with a masked email only: the account is meant to be gone.
    core.audit(d, "account_deleted", u["id"], {"email": mask_email(u["email"])}, user_id=u["id"])
    old = u["avatar_id"]
    d.x("DELETE FROM users WHERE id=?", (u["id"],))
    if old:
        workers.delete_image_files(_gs(), old)
        d.x("DELETE FROM images WHERE id=?", (old,))
    return auth.clear_cookie(jsonify(ok=True))


def mask_email(e: str) -> str:
    """"anna@example.com" -> "a***@example.com"."""
    name, _, dom = (e or "").partition("@")
    return (name[:1] + "***@" + dom) if dom else "***"


@bp.get("/api/me/sessions")
@login_required
def sessions():
    rows = db().q("SELECT id,device_name,last_seen,created_at,ip FROM sessions WHERE user_id=? ORDER BY last_seen DESC", (g.user["id"],))
    return jsonify([{"id": r["id"], "device_name": r["device_name"], "last_seen": r["last_seen"], "created_at": r["created_at"],
                     "current": r["id"] == g.session_id} for r in rows])


@bp.delete("/api/me/sessions/<int:sid>")
@login_required
def del_session(sid):
    cur = db().x("DELETE FROM sessions WHERE id=? AND user_id=?", (sid, g.user["id"]))
    if cur.rowcount != 1:
        raise ApiError(404, "not_found", "Session not found.")
    resp = jsonify(ok=True)
    return auth.clear_cookie(resp) if sid == g.session_id else resp
