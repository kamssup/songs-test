"""Launch check fixes: real visitor address behind Cloudflare, Secure cookies on https, the admin log forgetting IP
addresses, deleting a Google account, the privacy page's operator details, honest password reset, link previews."""
import app as appmod
from conftest import PASSWORD, add_user, build_app, login, new_client

CF = "CF-Connecting-IP"


def _login(c, email, pw, ip, remote="127.0.0.1"):
    return c.post("/api/auth/login", json={"email": email, "password": pw},
                  headers={CF: ip}, environ_base={"REMOTE_ADDR": remote})


def test_failed_logins_are_counted_per_visitor_behind_the_tunnel(app):
    add_user(app, "anna@example.com")
    c = app.test_client()
    for _ in range(5):
        assert _login(c, "anna@example.com", "wrong", "203.0.113.5").status_code == 401
    assert _login(c, "anna@example.com", "wrong", "203.0.113.5").status_code == 429
    # someone else trying from another address isn't locked out by that (before, everyone was 127.0.0.1)
    assert _login(app.test_client(), "anna@example.com", PASSWORD, "198.51.100.7").status_code == 200
    ips = {r["ip"] for r in app.extensions["gs"].db.q("SELECT ip FROM audit_log WHERE ip IS NOT NULL")}
    assert "203.0.113.5" in ips and "127.0.0.1" not in ips   # the admin log shows who really tried


def test_the_cloudflare_header_is_ignored_from_outside(app):
    """Someone talking to Songs directly can't pick their address with the header."""
    add_user(app, "anna@example.com")
    for i in range(5):
        _login(app.test_client(), "anna@example.com", "wrong", "10.9.9.%d" % i, remote="192.0.2.50")
    assert _login(app.test_client(), "anna@example.com", "wrong", "10.9.9.99", remote="192.0.2.50").status_code == 429
    # and nonsense in the header is ignored
    assert _login(app.test_client(), "anna@example.com", PASSWORD, "not-an-ip").status_code == 200


def test_https_sites_get_secure_cookies_and_hsts(make_app):
    a = make_app(base_url="https://songs.example.com")
    assert a.extensions["gs"].cfg.secure_cookie is True
    assert "max-age=" in a.test_client().get("/api/health").headers["Strict-Transport-Security"]
    assert make_app(base_url="http://192.168.1.5:8004").extensions["gs"].cfg.secure_cookie is False
    assert make_app(base_url="https://songs.example.com", secure_cookie="0").extensions["gs"].cfg.secure_cookie is False


def test_admin_log_forgets_addresses_after_a_year(app):
    d, gs = app.extensions["gs"].db, app.extensions["gs"]
    t = appmod.core.now()
    d.x("INSERT INTO audit_log(ts,action,ip) VALUES (?,?,?)", (t - 400 * 86400, "login", "203.0.113.1"))
    d.x("INSERT INTO audit_log(ts,action,ip) VALUES (?,?,?)", (t - 10 * 86400, "login", "203.0.113.2"))
    appmod.maintenance_once(gs)
    rows = {r["action"] + str(r["ip"]) for r in d.q("SELECT action, ip FROM audit_log WHERE action='login'")}
    assert rows == {"loginNone", "login203.0.113.2"}   # the old entry stays, without its address


def test_google_account_deletes_with_its_email(app, admin_id):
    uid = add_user(app, "g@example.com")
    c = new_client(app)
    login(c, "g@example.com")
    d = app.extensions["gs"].db
    d.x("UPDATE users SET password_hash=NULL, google_sub='g-123' WHERE id=?", (uid,))
    r = c.delete("/api/me", json={"confirm_email": "nope@example.com"})
    assert r.status_code == 403 and "Type the email" in r.get_json()["message"]
    assert c.delete("/api/me", json={"confirm_email": "G@example.com"}).status_code == 200
    assert d.one("SELECT 1 FROM users WHERE id=?", (uid,)) is None
    detail = d.one("SELECT detail FROM audit_log WHERE action='account_deleted'")["detail"]
    assert "g***@example.com" in detail and "g@example.com" not in detail


def test_deleting_an_account_removes_the_profile_picture(app, admin_id, monkeypatch):
    import workers
    uid = add_user(app, "p@example.com")
    d = app.extensions["gs"].db
    d.x("INSERT INTO images(id,owner_id,kind,path,created_at) VALUES (77,?,'avatar','covers/a',0)", (uid,))
    d.x("UPDATE users SET avatar_id=77 WHERE id=?", (uid,))
    gone = []
    monkeypatch.setattr(workers, "delete_image_files", lambda gs, iid: gone.append(iid))
    c = new_client(app, "p@example.com")
    assert c.delete("/api/me", json={"password": PASSWORD}).status_code == 200
    assert gone == [77] and d.one("SELECT 1 FROM images WHERE id=77") is None


def test_operator_details_for_the_privacy_page(app, admin_client):
    cfg = app.test_client().get("/api/auth/config").get_json()
    assert cfg["operator"] == {"name": "", "email": ""} and cfg["mail"] is False
    r = admin_client.put("/api/admin/settings", json={"operator_name": "  Abi K ", "contact_email": "Help@Example.com"})
    assert r.status_code == 200, r.get_data(as_text=True)
    assert app.test_client().get("/api/auth/config").get_json()["operator"] == {"name": "Abi K", "email": "help@example.com"}
    assert admin_client.put("/api/admin/settings", json={"contact_email": "not an email"}).status_code == 422
    assert admin_client.put("/api/admin/settings", json={"operator_name": "x" * 101}).status_code == 422
    assert admin_client.put("/api/admin/settings", json={"contact_email": ""}).status_code == 200


def test_config_says_when_mail_works(make_app):
    assert make_app(smtp_host="mail.example.com").test_client().get("/api/auth/config").get_json()["mail"] is True


def test_pages_carry_link_previews(tmp_path, monkeypatch):
    dist = tmp_path / "dist"
    dist.mkdir()
    (dist / "index.html").write_text("<html><head><title>Songs</title></head><body></body></html>")
    monkeypatch.setenv("GSONGS_DIST", str(dist))
    a = build_app(tmp_path / "run", base_url="https://songs.example.com")
    try:
        html = a.test_client().get("/track/5?x=<script>").get_data(as_text=True)
        assert '<meta property="og:image" content="https://songs.example.com/og.png?v=1" />' in html
        assert '<meta property="og:url" content="https://songs.example.com/track/5" />' in html
        assert 'og:title" content="Songs"' in html and "summary_large_image" in html
        assert html.index("og:title") < html.index("</head>") and "<script>" not in html
    finally:
        a.extensions["gs"].db.close_all()
