"""The Android app's server side: version handshake, APK updates and Google sign-in handed back to the app."""
import base64
import hashlib
import json
from urllib.parse import parse_qs, urlparse

import pytest

import core
from conftest import PASSWORD, add_user, login, new_client
from routes import app_android
from test_google import CID, Provider, keypair, gapp  # noqa: F401  (fixtures)


def pkce():
    verifier = "v" * 20 + "-secret-verifier-for-tests-0123456789"
    challenge = base64.urlsafe_b64encode(hashlib.sha256(verifier.encode()).digest()).rstrip(b"=").decode()
    return verifier, challenge


def confirm(browser):
    """Opens the confirm page and presses its button, as the person does."""
    import re
    r = browser.get("/api/auth/app/done")
    if r.status_code == 302:
        return r
    assert r.status_code == 200 and b"Sign in to the Songs app?" in r.data, r.status_code
    href = re.search(rb'href="(/api/auth/app/done\?confirm=[^"]+)"', r.data).group(1).decode().replace("&amp;", "&")
    return browser.get(href)


def app_redirect(r):
    assert r.status_code == 302, r.get_data(as_text=True)
    u = urlparse(r.headers["Location"])
    assert u.scheme == "songs" and u.netloc == "auth", r.headers["Location"]
    return {k: v[0] for k, v in parse_qs(u.query).items()}


@pytest.fixture()
def release(tmp_path, monkeypatch):
    d = tmp_path / "release"
    d.mkdir()
    monkeypatch.setattr(app_android, "release_dir", lambda: d)

    def put(code=3, name="1.2.0", min_code=0, apk=b"PK\x03\x04fake apk bytes"):
        (d / "songs.apk").write_bytes(apk)
        meta = {"version_code": code, "version_name": name, "sha256": hashlib.sha256(apk).hexdigest(),
                "notes": "Faster start", "min_version_code": min_code}
        (d / "latest.json").write_text(json.dumps(meta))
        return meta
    return put


def test_config_reports_api_version_and_no_app(client, release):
    c = client.get("/api/auth/config").get_json()
    assert c["api_version"] == app_android.API_VERSION >= 1
    assert c["android"] is None


def test_release_needs_sign_in_and_matches_file(app, client, release):
    meta = release(code=7, name="1.3.0", min_code=2)
    assert client.get("/api/app/android").status_code == 401
    assert client.get("/api/app/android/songs.apk").status_code == 401
    c = new_client(app, "user@example.com")
    r = c.get("/api/app/android").get_json()
    assert r["version_code"] == 7 and r["version_name"] == "1.3.0" and r["sha256"] == meta["sha256"]
    assert r["url"] == "/api/app/android/songs.apk" and r["min_version_code"] == 2 and r["notes"] == "Faster start"
    apk = c.get("/api/app/android/songs.apk")
    assert apk.status_code == 200 and apk.mimetype == "application/vnd.android.package-archive"
    assert hashlib.sha256(apk.data).hexdigest() == meta["sha256"] and r["size"] == len(apk.data)
    assert "Songs-1.3.0.apk" in apk.headers["Content-Disposition"]
    part = c.get("/api/app/android/songs.apk", headers={"Range": "bytes=0-3"})
    assert part.status_code == 206 and part.data == b"PK\x03\x04"
    cfg = c.get("/api/auth/config").get_json()["android"]
    assert cfg == {"version_code": 7, "version_name": "1.3.0", "min_version_code": 2}


def test_download_link_works_without_the_cookie_and_expires(app, client, release, monkeypatch):
    meta = release(code=7, name="1.3.0")
    assert client.post("/api/app/android/link").status_code == 401
    c = new_client(app, "user@example.com")
    url = c.post("/api/app/android/link").get_json()["url"]
    assert url.startswith("/api/app/android/songs.apk?t=")
    phone = app.test_client()                      # Android's download manager: no cookie
    apk = phone.get(url)
    assert apk.status_code == 200 and hashlib.sha256(apk.data).hexdigest() == meta["sha256"]
    assert phone.get(url).status_code == 200         # retries and resumes keep working
    assert phone.get("/api/app/android/songs.apk?t=made-up").status_code == 401
    # a person opening an old link in a browser is sent to sign in, not shown an error
    r = phone.get("/api/app/android/songs.apk?t=made-up", headers={"Accept": "text/html"})
    assert r.status_code == 302 and r.headers["Location"].startswith("/login")
    later = core.now() + app_android.LINK_TTL + 5
    monkeypatch.setattr(app_android, "now", lambda: later)
    assert phone.get(url).status_code == 401


def test_download_link_stops_for_a_disabled_account(app, release):
    release()
    c = new_client(app, "user@example.com")
    url = c.post("/api/app/android/link").get_json()["url"]
    app.extensions["gs"].db.x("UPDATE users SET disabled=1 WHERE email=?", ("user@example.com",))
    assert app.test_client().get(url).status_code == 401


@pytest.mark.parametrize("meta", ["not json", json.dumps({"version_code": 0, "sha256": "a" * 64}),
                                  json.dumps({"version_code": 3, "sha256": "short"}), json.dumps([1, 2])])
def test_broken_release_files_mean_no_release(app, release, meta):
    release()
    app_android.release_dir().joinpath("latest.json").write_text(meta)
    c = new_client(app, "user@example.com")
    assert c.get("/api/app/android").status_code == 404
    assert c.get("/api/auth/config").get_json()["android"] is None


def test_apk_is_not_public_static(app, client):
    # 200/404 with a built site, or 200 with the "getting ready" page before the first build; never the APK itself
    assert client.get("/android/release/songs.apk").status_code in (200, 404, 503)
    assert b"PK" not in client.get("/android/release/songs.apk").data[:2]


def test_app_session_label(app, client):
    add_user(app, "user@example.com")
    client.post("/api/auth/login", json={"email": "user@example.com", "password": PASSWORD},
                headers={"User-Agent": "SongsAndroid/1.0 (Android 14; Pixel 8)"})
    names = [s["device_name"] for s in client.get("/api/me/sessions").get_json()]
    assert names == ["Songs app on Android"]


# --------------------------------------------------------------------------- browser sign-in for the app
def test_signed_in_browser_hands_a_code_to_the_app(app):
    verifier, challenge = pkce()
    browser = new_client(app, "user@example.com")
    r = browser.get(f"/api/auth/app/start?challenge={challenge}")
    assert r.status_code == 302 and r.headers["Location"].endswith("/api/auth/app/done")
    q = app_redirect(confirm(browser))
    phone = app.test_client()
    bad = phone.post("/api/auth/app/exchange", json={"code": q["code"], "verifier": "wrong" * 10})
    assert bad.status_code == 401
    # the failed try used the code up
    assert phone.post("/api/auth/app/exchange", json={"code": q["code"], "verifier": verifier}).status_code == 401

    browser.get(f"/api/auth/app/start?challenge={challenge}")
    q = app_redirect(confirm(browser))
    r = phone.post("/api/auth/app/exchange", json={"code": q["code"], "verifier": verifier, "device_name": "Pixel 8"})
    assert r.status_code == 200 and r.get_json()["user"]["email"] == "user@example.com"
    assert phone.get("/api/me").status_code == 200
    names = sorted(s["device_name"] for s in phone.get("/api/me/sessions").get_json())
    assert "Pixel 8" in names
    assert phone.post("/api/auth/app/exchange", json={"code": q["code"], "verifier": verifier}).status_code == 401


def test_code_expires(app, monkeypatch):
    verifier, challenge = pkce()
    browser = new_client(app, "user@example.com")
    browser.get(f"/api/auth/app/start?challenge={challenge}")
    q = app_redirect(confirm(browser))
    t0 = core.now()
    monkeypatch.setattr(core, "_clock", lambda: t0 + app_android.CODE_TTL + 5)
    r = app.test_client().post("/api/auth/app/exchange", json={"code": q["code"], "verifier": verifier})
    assert r.status_code == 401


def test_test_build_gets_its_own_scheme(app):
    verifier, challenge = pkce()
    browser = new_client(app, "user@example.com")
    browser.get(f"/api/auth/app/start?challenge={challenge}&scheme=songs-debug")
    r = confirm(browser)
    assert r.headers["Location"].startswith("songs-debug://auth?code=")
    assert browser.get(f"/api/auth/app/start?challenge={challenge}&scheme=evil").status_code == 422


def test_start_validates_and_needs_google_or_session(app, client):
    assert client.get("/api/auth/app/start?challenge=short").status_code == 422
    _, challenge = pkce()
    assert app_redirect(client.get(f"/api/auth/app/start?challenge={challenge}")) == {"error": "google_off"}
    assert app_redirect(client.get("/api/auth/app/done")) == {"error": "expired"}


def test_exchange_needs_csrf_header(app):
    r = app.test_client().post("/api/auth/app/exchange", json={"code": "x", "verifier": "y"}, csrf=False)
    assert r.status_code == 403


def test_google_sign_in_returns_to_the_app(gapp, keypair, monkeypatch):  # noqa: F811
    gp = Provider(gapp, keypair, monkeypatch)
    verifier, challenge = pkce()
    browser = gapp.test_client()
    r = browser.get(f"/api/auth/app/start?challenge={challenge}")
    assert r.status_code == 302 and r.headers["Location"].endswith("/api/auth/google/start")
    q = gp.start(browser)
    r = gp.callback(browser, q, gp.token(q))
    assert r.status_code == 302 and r.headers["Location"].endswith("/api/auth/app/done")
    code = app_redirect(confirm(browser))["code"]
    phone = gapp.test_client()
    me = phone.post("/api/auth/app/exchange", json={"code": code, "verifier": verifier}).get_json()["user"]
    assert me["email"] == "gina@example.com" and me["google_linked"]
    # the website's own Google sign-in is unchanged afterwards
    web = gapp.test_client()
    q = gp.start(web)
    assert gp.callback(web, q, gp.token(q, sub="g-sub-1")).headers["Location"] == "/"


def test_google_failure_goes_back_to_the_app(gapp, keypair, monkeypatch):  # noqa: F811
    _, challenge = pkce()
    browser = gapp.test_client()
    browser.get(f"/api/auth/app/start?challenge={challenge}")
    r = browser.get("/api/auth/google/callback", query_string={"error": "access_denied"})
    assert app_redirect(r) == {"error": "google_denied"}


def test_a_signed_in_browser_asks_before_signing_the_app_in(app):
    """Another app that opens the sign-in page with its own secret gets no code without the person's tap."""
    _, challenge = pkce()
    browser = new_client(app, "user@example.com")
    browser.get(f"/api/auth/app/start?challenge={challenge}")
    r = browser.get("/api/auth/app/done")
    assert r.status_code == 200 and b"Sign in to the Songs app?" in r.data and b"user@example.com" in r.data
    assert browser.get("/api/auth/app/done?confirm=guess").status_code == 200     # a wrong code just asks again
    assert app_redirect(confirm(browser))["code"]
