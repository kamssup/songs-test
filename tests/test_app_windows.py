"""The Windows app (desktop/): its Google sign-in through the browser and the installer download."""
import hashlib
import json
from urllib.parse import parse_qs, urlparse

import pytest

from conftest import new_client
from routes import app_android
from test_app_android import confirm, pkce


@pytest.fixture()
def winrel(tmp_path, monkeypatch):
    d = tmp_path / "desktop"
    d.mkdir()
    monkeypatch.setattr(app_android, "windows_dir", lambda: d)

    def put(version="1.0.0", exe=b"MZ fake installer bytes"):
        (d / "Songs-Setup.exe").write_bytes(exe)
        (d / "latest.json").write_text(json.dumps({"version": version, "sha256": hashlib.sha256(exe).hexdigest()}))
        return exe
    return put


def test_no_windows_app_until_one_is_published(client, winrel):
    assert client.get("/api/auth/config").get_json()["windows"] is None
    assert client.get("/download/windows").status_code == 404
    assert client.get("/api/app/windows").status_code == 404


def test_anyone_can_download_the_published_installer(app, client, winrel):
    exe = winrel("1.0.0")
    c = client.get("/api/auth/config").get_json()
    assert c["windows"] == {"version": "1.0.0", "size": len(exe), "url": "/download/windows"}
    r = app.test_client().get("/download/windows")                         # signed out too
    assert r.status_code == 200 and r.data == exe
    assert "Songs-Setup-1.0.0.exe" in r.headers["Content-Disposition"]
    assert app.test_client().get("/api/app/windows").get_json()["sha256"] == hashlib.sha256(exe).hexdigest()


def test_a_broken_latest_json_hides_the_download(client, winrel, tmp_path):
    winrel()
    (tmp_path / "desktop" / "latest.json").write_text(json.dumps({"version": "1.0.0", "sha256": "not-a-hash"}))
    assert client.get("/api/auth/config").get_json()["windows"] is None
    assert client.get("/download/windows").status_code == 404


def test_the_windows_app_signs_in_through_the_browser(app):
    # the website inside the app starts the Android app's sign-in with its own scheme, and trades the code itself
    verifier, challenge = pkce()
    browser = new_client(app, "user@example.com")
    browser.get(f"/api/auth/app/start?challenge={challenge}&scheme=songs-desktop")
    r = confirm(browser)
    u = urlparse(r.headers["Location"])
    assert u.scheme == "songs-desktop" and u.netloc == "auth"
    code = parse_qs(u.query)["code"][0]
    window = app.test_client()
    r = window.post("/api/auth/app/exchange", json={"code": code, "verifier": verifier, "device_name": "Songs app on Windows"})
    assert r.status_code == 200, r.get_json()
    assert window.get("/api/me").get_json()["user"]["email"] == "user@example.com"
