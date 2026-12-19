"""Registration mode "approval": a new account waits for an admin once, then signs in like any other."""
import core
import oauth_google
from conftest import add_user, login, new_client


def _approval(app):
    with app.app_context():
        core.set_setting(app.extensions["gs"].db, "registration", "approval")


def test_password_signup_waits_for_approval_then_signs_in(app):
    add_user(app, "admin@example.com", role="admin")
    _approval(app)
    c = new_client(app)
    r = c.post("/api/auth/register", json={"email": "new@example.com", "password": "long-password-1", "display_name": "New"})
    assert r.status_code == 202 and r.get_json()["pending"] is True
    assert c.get("/api/me").status_code == 401                                 # no session yet
    r = c.post("/api/auth/login", json={"email": "new@example.com", "password": "long-password-1"})
    assert r.status_code == 403 and r.get_json()["error"] == "approval_pending"
    admin = new_client(app)
    login(admin, "admin@example.com")
    users = {u["email"]: u for u in admin.get("/api/admin/users").get_json()["items"]}
    assert users["new@example.com"]["approved"] is False and users["admin@example.com"]["approved"] is True
    assert admin.get("/api/admin/dashboard").get_json()["pending_signups"] == 1
    assert admin.patch(f"/api/admin/users/{users['new@example.com']['id']}", json={"approved": True}).status_code == 200
    r = c.post("/api/auth/login", json={"email": "new@example.com", "password": "long-password-1"})
    assert r.status_code == 200 and c.get("/api/me").get_json()["user"]["email"] == "new@example.com"


def test_declining_removes_only_waiting_signups(app):
    add_user(app, "admin@example.com", role="admin")
    _approval(app)
    new_client(app).post("/api/auth/register", json={"email": "w@example.com", "password": "long-password-1"})
    admin = new_client(app)
    login(admin, "admin@example.com")
    users = {u["email"]: u for u in admin.get("/api/admin/users").get_json()["items"]}
    assert admin.delete(f"/api/admin/users/{users['admin@example.com']['id']}").status_code == 409
    assert admin.delete(f"/api/admin/users/{users['w@example.com']['id']}").status_code == 200
    assert "w@example.com" not in {u["email"] for u in admin.get("/api/admin/users").get_json()["items"]}


def test_google_signup_waits_then_signs_in_after_approval(app):
    add_user(app, "admin@example.com", role="admin")
    _approval(app)
    claims = {"sub": "g-123", "email": "g@example.com", "name": "G"}
    with app.test_request_context("/api/auth/google/callback"):
        d, c = app.extensions["gs"].db, app.extensions["gs"].cfg
        r = oauth_google.finish_login(c, d, claims, None)
        assert "error=approval_pending" in r.headers["Location"]
        u = d.one("SELECT * FROM users WHERE email='g@example.com'")
        assert u and u["approved"] == 0
        r = oauth_google.finish_login(c, d, claims, None)                        # still waiting on a second try
        assert "error=approval_pending" in r.headers["Location"]
        d.x("UPDATE users SET approved=1 WHERE id=?", (u["id"],))
        r = oauth_google.finish_login(c, d, claims, None)
        assert r.headers["Location"] == "/" and "gs_session" in r.headers.get("Set-Cookie", "")


def test_invite_skips_the_wait(app):
    add_user(app, "admin@example.com", role="admin")
    _approval(app)
    admin = new_client(app)
    login(admin, "admin@example.com")
    code = admin.post("/api/admin/invites", json={"email": "inv@example.com"}).get_json()["code"]
    c = new_client(app)
    r = c.post("/api/auth/register", json={"email": "inv@example.com", "password": "long-password-1", "invite": code})
    assert r.status_code == 201


def test_admin_settings_accept_approval(app):
    add_user(app, "admin@example.com", role="admin")
    admin = new_client(app)
    login(admin, "admin@example.com")
    assert admin.put("/api/admin/settings", json={"registration": "approval"}).status_code == 200
    assert new_client(app).get("/api/auth/config").get_json()["registration"] == "approval"
