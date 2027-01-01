"""Navidrome and Downtify as parts of Songs: installs, helper processes, the Navidrome library and accounts, the
/navidrome address, and adding songs through Downtify. Helpers are faked here; scripts/check_addons.py runs the real ones."""
from __future__ import annotations

import hashlib
import io
import json
import os
import sys
import tarfile
import threading
import time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
from types import SimpleNamespace

import pytest

import bundled
import children
import downtify
import navidrome
from conftest import add_user, find_ffmpeg, login, make_audio, new_client

needs_ffmpeg = pytest.mark.skipif(not find_ffmpeg(), reason="ffmpeg is needed to make the test file")


# --------------------------------------------------------------------------- helpers
class Server:
    """A tiny HTTP server on 127.0.0.1 that records requests and answers with a handler function."""

    def __init__(self, handler):
        outer = self
        self.requests = []

        class H(BaseHTTPRequestHandler):
            def _do(self):
                n = int(self.headers.get("Content-Length") or 0)
                body = self.rfile.read(n) if n else b""
                outer.requests.append({"method": self.command, "path": self.path, "headers": dict(self.headers), "body": body})
                status, headers, data = handler(self.command, self.path, dict(self.headers), body)
                self.send_response(status)
                for k, v in headers.items():
                    self.send_header(k, v)
                self.send_header("Content-Length", str(len(data)))
                self.end_headers()
                self.wfile.write(data)
            do_GET = do_POST = do_PUT = do_DELETE = _do

            def log_message(self, *a):
                pass

        self.httpd = ThreadingHTTPServer(("127.0.0.1", 0), H)
        self.port = self.httpd.server_address[1]
        threading.Thread(target=self.httpd.serve_forever, daemon=True).start()

    def close(self):
        self.httpd.shutdown()


def _upload(c, path, name, confirmed=True):
    data = path.read_bytes()
    up = c.post("/api/admin/uploads", json={"filename": name, "size": len(data)}).get_json()
    assert c.put(f"/api/admin/uploads/{up['upload_id']}?offset=0", data=data,
                 headers={"Content-Type": "application/octet-stream"}).status_code == 200
    return c.post(f"/api/admin/uploads/{up['upload_id']}/complete",
                  json={"rights": {"basis": "own", "confirmed": confirmed}, "rights_confirmed": confirmed, "publish": confirmed}).get_json()


def _mp3(path, title, artist=None, freq=440):
    from mutagen.id3 import ID3, TIT2, TPE1
    make_audio(path, seconds=2, fmt="mp3", freq=freq)
    t = ID3()
    t.add(TIT2(encoding=3, text=title))
    if artist:
        t.add(TPE1(encoding=3, text=artist))
    t.save(str(path))
    return path


# --------------------------------------------------------------------------- bundled programs
def _targz(member, data: bytes) -> bytes:
    buf = io.BytesIO()
    with tarfile.open(fileobj=buf, mode="w:gz") as tf:
        info = tarfile.TarInfo("README.md")
        readme = b"hello"
        info.size = len(readme)
        tf.addfile(info, io.BytesIO(readme))
        info = tarfile.TarInfo(member)
        info.size = len(data)
        info.mode = 0o755
        tf.addfile(info, io.BytesIO(data))
    return buf.getvalue()


def test_install_binary_checks_the_pinned_checksum(tmp_path, monkeypatch):
    blob = _targz("tool", b"#!/bin/sh\necho hi\n")
    srv = Server(lambda m, p, h, b: (200, {"Content-Type": "application/gzip"}, blob))
    try:
        arch = bundled.machine_arch() or "amd64"
        monkeypatch.setattr(bundled, "machine_arch", lambda: arch)
        spec = {"version": "1.0", "url": f"http://127.0.0.1:{srv.port}/tool-{{version}}-{{arch}}.tar.gz",
                "arch": {arch: arch}, "sha256": {arch: "0" * 64}, "member": "tool", "format": "tar"}
        monkeypatch.setitem(bundled.SPECS, "tool", spec)
        c = SimpleNamespace(data=tmp_path)
        with pytest.raises(bundled.InstallError, match="checksum"):
            bundled.install_binary(c, "tool")
        assert not bundled.is_installed(c, "tool")
        spec["sha256"][arch] = hashlib.sha256(blob).hexdigest()
        p = bundled.install_binary(c, "tool")
        assert p == tmp_path / "bundled" / "tool-1.0" / "tool" and os.access(p, os.X_OK)
        assert p.read_bytes().startswith(b"#!/bin/sh")
        n = len(srv.requests)
        bundled.install_binary(c, "tool")          # only fetched once
        assert len(srv.requests) == n
        assert srv.requests[-1]["path"] == f"/tool-1.0-{arch}.tar.gz"
    finally:
        srv.close()


def test_pinned_versions_have_checksums_for_every_processor():
    for name, spec in bundled.SPECS.items():
        assert set(spec["arch"]) <= set(spec["sha256"]), name
        assert all(len(v) == 64 for v in spec["sha256"].values()), name
    assert len(bundled.DOWNTIFY["commit"]) == 40


def test_helper_env_keeps_secrets_out(tmp_path, monkeypatch):
    monkeypatch.setenv("GSONGS_GOOGLE_CLIENT_SECRET", "s3cret")
    env = bundled.helper_env(SimpleNamespace(data=tmp_path), {"X": "1"})
    assert "GSONGS_GOOGLE_CLIENT_SECRET" not in env and env["X"] == "1"
    assert env["HOME"].startswith(str(tmp_path))


# --------------------------------------------------------------------------- helper processes
def test_child_restarts_after_a_crash_and_stops_with_songs(tmp_path):
    script = tmp_path / "kid.py"
    script.write_text("import sys, time\nprint('up', flush=True)\ntime.sleep(0.3)\nsys.exit(3)\n")
    k = children.Child("kid", [sys.executable, script], log_path=tmp_path / "kid.log")
    try:
        k.start()
        for _ in range(100):
            if k.restarts >= 1:
                break
            time.sleep(0.1)
        assert k.restarts >= 1 and "code 3" in k.last_exit
        assert "up" in "\n".join(k.log_tail())
    finally:
        k.stop()
    assert not k.running

    script.write_text("import time\nwhile True: time.sleep(1)\n")
    k2 = children.Child("sleeper", [sys.executable, script])
    k2.start()
    for _ in range(50):
        if k2.running:
            break
        time.sleep(0.1)
    pid = k2.proc.pid
    children.stop_all()
    assert not k2.running
    with pytest.raises(ProcessLookupError):
        os.kill(pid, 0)


def _listener(tmp_path, port, name="srv.py"):
    script = tmp_path / name
    script.write_text("import socket, sys, time\ns = socket.socket()\ns.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)\n"
                      "s.bind(('127.0.0.1', int(sys.argv[1])))\ns.listen()\nwhile True: time.sleep(1)\n")
    return script


def _free_port():
    import socket
    s = socket.socket()
    s.bind(("127.0.0.1", 0))
    p = s.getsockname()[1]
    s.close()
    return p


def _wait(cond, t=10):
    end = time.time() + t
    while time.time() < end:
        if cond():
            return True
        time.sleep(0.1)
    return False


@pytest.mark.skipif(not sys.platform.startswith("linux"), reason="reads /proc")
def test_a_leftover_copy_holding_the_port_is_stopped_first(tmp_path):
    import subprocess
    port = _free_port()
    script = _listener(tmp_path, port)
    # a copy an earlier Songs left behind, in its own session like Songs' helpers
    old = subprocess.Popen([sys.executable, str(script), str(port)], start_new_session=True)
    try:
        assert _wait(lambda: children.port_in_use(port))
        assert children.port_owners(port) == [old.pid]
        k = children.Child("tester", [sys.executable, script, port], port=port, marker=str(script),
                           pid_file=tmp_path / "tester.pid")
        k.start()
        assert _wait(lambda: k.running and children.port_in_use(port) and old.poll() is not None)
        assert k.proc.pid != old.pid and (tmp_path / "tester.pid").read_text().strip() == str(k.proc.pid)
        assert os.getpgid(k.proc.pid) == k.proc.pid          # its own process group
        k.stop()
        assert not children.port_in_use(port) and not (tmp_path / "tester.pid").exists()
    finally:
        old.kill()


@pytest.mark.skipif(not sys.platform.startswith("linux"), reason="reads /proc")
def test_someone_elses_program_on_the_port_is_left_alone(tmp_path):
    import subprocess
    port = _free_port()
    other = subprocess.Popen([sys.executable, str(_listener(tmp_path, port, "other.py")), str(port)])
    try:
        assert _wait(lambda: children.port_in_use(port))
        k = children.Child("tester", [sys.executable, _listener(tmp_path, port), port], port=port,
                           marker=str(tmp_path / "srv.py"))
        k.start()
        assert _wait(lambda: k.error is not None)
        assert f"Port {port} is already used by process {other.pid}" in k.error and "GSONGS_TESTER_PORT" in k.error
        assert other.poll() is None and not k.running
        k.stop()
    finally:
        other.kill()


def test_songs_stops_trying_after_crashes_at_start(tmp_path, monkeypatch):
    monkeypatch.setattr(children, "MAX_QUICK_EXITS", 2)
    script = tmp_path / "crash.py"
    script.write_text("import sys\nsys.exit(1)\n")
    k = children.Child("crasher", [sys.executable, script])
    monkeypatch.setattr(k._stop, "wait", lambda t=None: False)   # no waiting between tries in the test
    k.start()
    assert _wait(lambda: k.gave_up)
    assert "stopped 2 times in a row" in k.error and k.restarts == 2
    k.stop()


# --------------------------------------------------------------------------- Navidrome library
@needs_ffmpeg
def test_library_mirror_follows_published_songs(admin_client, app, db, tmp_path, monkeypatch):
    gs = app.extensions["gs"]
    monkeypatch.setattr(navidrome, "KEEP_FREE", 0)
    a = _upload(admin_client, _mp3(tmp_path / "a.mp3", "Tesher - Jalebi Baby (Official Video)"), "a.mp3")
    b = _upload(admin_client, _mp3(tmp_path / "b.mp3", "Draft Song", "Someone", 500), "b.mp3", confirmed=False)
    gs.jobs.run_all()
    top = navidrome.music_dir(gs.cfg)
    res = navidrome.sync_library(gs)
    assert res["linked"] == 1 and res["tagged"] == 1 and res["total"] == 1     # drafts stay out
    link = top / "Tesher" / "Jalebi Baby" / f"Jalebi Baby [{a['track_id']}].mp3"
    assert link.is_file()
    stored = gs.cfg.data / db.one("SELECT path FROM track_files WHERE track_id=?", (a["track_id"],))["path"]
    import mutagen
    # the file's own tags differ from Songs' names, so Navidrome gets its own tagged copy; the stored file that Songs
    # streams (and phones cache) is not touched
    assert os.stat(link).st_ino != os.stat(stored).st_ino
    tags = mutagen.File(str(link), easy=True)
    assert tags["title"] == ["Jalebi Baby"] and tags["artist"] == ["Tesher"] and tags["album"] == ["Jalebi Baby"]
    assert mutagen.File(str(stored), easy=True)["title"] == ["Tesher - Jalebi Baby (Official Video)"]
    # nothing changed: nothing to do
    assert navidrome.sync_library(gs)["changed"] == 0
    # a new name in Songs reaches the file and the folder
    assert admin_client.patch(f"/api/admin/tracks/{a['track_id']}", json={"title": "Jalebi Baby (Remix)"}).status_code == 200
    res = navidrome.sync_library(gs)
    assert res["linked"] == 1 and not link.exists()
    new = top / "Tesher" / "Jalebi Baby (Remix)" / f"Jalebi Baby (Remix) [{a['track_id']}].mp3"   # a single is its own album
    assert new.is_file() and mutagen.File(str(new), easy=True)["title"] == ["Jalebi Baby (Remix)"]
    assert not (top / "Tesher" / "Jalebi Baby").exists()
    # a file Songs did not put there is removed
    (top / "stray.mp3").write_bytes(b"x")
    navidrome.sync_library(gs)
    assert not (top / "stray.mp3").exists()
    # unpublished: gone from Navidrome, the stored file stays
    assert admin_client.post(f"/api/admin/tracks/{a['track_id']}/unpublish").status_code == 200
    res = navidrome.sync_library(gs)
    assert res["removed"] == 1 and not new.exists() and stored.exists()
    assert not (top / "Tesher").exists()
    assert db.one("SELECT COUNT(*) n FROM navidrome_links")["n"] == 0
    assert b["track_id"]


@needs_ffmpeg
def test_tags_are_left_alone_when_turned_off(admin_client, app, db, tmp_path):
    gs = app.extensions["gs"]
    admin_client.put("/api/admin/settings", json={"navidrome_write_tags": False})
    a = _upload(admin_client, _mp3(tmp_path / "a.mp3", "Tesher - Jalebi Baby (Official Video)"), "a.mp3")
    gs.jobs.run_all()
    res = navidrome.sync_library(gs)
    assert res["linked"] == 1 and res["tagged"] == 0
    stored = gs.cfg.data / db.one("SELECT path FROM track_files WHERE track_id=?", (a["track_id"],))["path"]
    import mutagen
    assert mutagen.File(str(stored), easy=True)["title"] == ["Tesher - Jalebi Baby (Official Video)"]


def test_safe_names():
    assert navidrome.safe_name("AC/DC: Live?") == "AC_DC_ Live_"
    assert navidrome.safe_name("..") == "Unknown"
    assert navidrome.safe_name("") == "Unknown"
    assert len(navidrome.safe_name("x" * 500)) == 80


# --------------------------------------------------------------------------- Navidrome accounts
class FakeND:
    def __init__(self):
        self.users_ = {}
        self.calls = []

    def users(self):
        return [{"id": k, "userName": v["userName"]} for k, v in self.users_.items()]

    def create_user(self, username, name, password):
        nd_id = f"nd{len(self.users_) + 1}"
        self.users_[nd_id] = {"userName": username, "password": password}
        self.calls.append(("create", username))
        return nd_id

    def set_password(self, nd_id, username, name, password):
        if nd_id not in self.users_:
            raise navidrome.NavidromeError("404")
        self.users_[nd_id]["password"] = password
        self.calls.append(("password", username))

    def delete_user(self, nd_id):
        self.users_.pop(nd_id, None)
        self.calls.append(("delete", nd_id))

    def ping(self):
        return {"status": "ok", "serverVersion": "fake"}

    def alive(self):
        return True

    def scan_status(self):
        return {"scanning": False, "count": 0}


def _fake_addons(gs, nd=None, dt=None):
    from addons import Part
    a = SimpleNamespace(nd=Part("navidrome"), dt=Part("downtify"), nd_client=nd or FakeND(), dt_client=dt,
                        sync_now=threading.Event(), nd_kick=threading.Event(), dt_kick=threading.Event(),
                        last_sync=None, last_sync_result=None)
    a.requests = []
    a.request = lambda what: (a.requests.append(what), what == "navidrome-sync" and a.sync_now.set())
    a.nd.ready, a.nd.state = True, "running"
    if dt is not None:
        a.dt.ready, a.dt.state = True, "running"
    gs.addons = a
    return a


def test_listener_gets_a_password_for_other_apps(app, user_client, user_id, db):
    gs = app.extensions["gs"]
    a = _fake_addons(gs)
    r = user_client.get("/api/me/navidrome").get_json()
    assert r["ready"] and r["username"] is None and r["url"].endswith("/navidrome")
    r = user_client.post("/api/me/navidrome/password").get_json()
    assert r["username"] == "user" and len(r["password"]) == 19 and r["url"].endswith("/navidrome")
    assert a.nd_client.users_["nd1"]["password"] == r["password"]
    r2 = user_client.post("/api/me/navidrome/password").get_json()
    assert r2["username"] == "user" and r2["password"] != r["password"]
    assert a.nd_client.users_["nd1"]["password"] == r2["password"] and len(a.nd_client.users_) == 1
    assert user_client.get("/api/me/navidrome").get_json()["username"] == "user"
    # removed in Navidrome by hand: made again under the same name
    a.nd_client.users_.clear()
    user_client.post("/api/me/navidrome/password")
    assert [u["userName"] for u in a.nd_client.users()] == ["user"]
    assert user_client.delete("/api/me/navidrome").get_json() == {"ok": True}
    assert not a.nd_client.users_ and user_client.get("/api/me/navidrome").get_json()["username"] is None


def test_usernames_are_unique_and_never_the_admin(app, db):
    gs = app.extensions["gs"]
    nd = FakeND()
    u1 = add_user(app, "sam@one.com")
    u2 = add_user(app, "sam@two.com")
    u3 = add_user(app, "songs-admin@x.com")
    names = [navidrome.set_app_password(gs, nd, db.one("SELECT * FROM users WHERE id=?", (u,)))["username"] for u in (u1, u2, u3)]
    assert names == ["sam", "sam2", "user-songs-admin"]


def test_disabled_users_lose_their_navidrome_account(app, admin_client, db):
    gs = app.extensions["gs"]
    nd = FakeND()
    uid = add_user(app, "gone@example.com")
    navidrome.set_app_password(gs, nd, db.one("SELECT * FROM users WHERE id=?", (uid,)))
    keep = add_user(app, "stays@example.com")
    navidrome.set_app_password(gs, nd, db.one("SELECT * FROM users WHERE id=?", (keep,)))
    assert admin_client.patch(f"/api/admin/users/{uid}", json={"disabled": True}).status_code == 200
    assert navidrome.reconcile_accounts(gs, nd) == 1
    assert [u["userName"] for u in nd.users()] == ["stays"]
    db.x("DELETE FROM users WHERE id=?", (keep,))
    assert navidrome.reconcile_accounts(gs, nd) == 1 and not nd.users()


def test_password_endpoint_waits_for_navidrome(app, user_client):
    gs = app.extensions["gs"]
    a = _fake_addons(gs)
    a.nd.ready, a.nd.state = False, "installing"
    r = user_client.post("/api/me/navidrome/password")
    assert r.status_code == 409 and r.get_json()["error"] == "navidrome_not_ready"
    gs.addons = None
    assert user_client.get("/api/me/navidrome").get_json()["ready"] is False


def test_admin_navidrome_page_data(app, admin_client):
    gs = app.extensions["gs"]
    _fake_addons(gs)
    r = admin_client.get("/api/admin/navidrome").get_json()
    assert r["state"] == "running" and r["version"] == bundled.NAVIDROME["version"] and r["server"] == "fake"
    assert r["accounts"] == [] and r["songs_linked"] == 0
    assert admin_client.post("/api/admin/navidrome/sync").status_code == 202 and gs.addons.sync_now.is_set()


def test_admin_only(app, user_client):
    _fake_addons(app.extensions["gs"])
    for path in ("/api/admin/navidrome", "/api/admin/downtify", "/api/admin/downtify/find?q=x"):
        assert user_client.get(path).status_code == 403


# --------------------------------------------------------------------------- /navidrome address
@pytest.fixture()
def upstream(monkeypatch):
    def handler(method, path, headers, body):
        return 200, {"Content-Type": "application/json", "X-From": "nd"}, json.dumps({"path": path, "method": method}).encode()
    srv = Server(handler)
    monkeypatch.setattr(navidrome, "internal_url", lambda c: f"http://127.0.0.1:{srv.port}/navidrome")
    yield srv
    srv.close()


def test_navidrome_is_served_on_the_songs_address(app, upstream, user_id):
    gs = app.extensions["gs"]
    _fake_addons(gs)
    c = app.test_client()
    login(c, "user@example.com")
    gs.db.x("INSERT INTO navidrome_users(user_id,nd_id,username,created_at) VALUES (?,?,?,?)", (user_id, "x", "user", time.time()))
    r = c.get("/navidrome/app/?a=1", headers={"Remote-User": "songs-admin", "Sec-Fetch-Site": "none"})
    assert r.status_code == 200 and r.headers["X-From"] == "nd" and "Content-Security-Policy" not in r.headers
    seen = upstream.requests[-1]
    assert seen["path"] == "/navidrome/app/?a=1"
    assert seen["headers"]["Remote-User"] == "user"          # the Songs user, not what the client claimed
    assert "Cookie" not in seen["headers"] and seen["headers"]["Accept-Encoding"] == "identity"
    # never for the Subsonic API, never when another site started the request, never without a Songs sign-in
    c.get("/navidrome/rest/ping?u=x", headers={"Remote-User": "songs-admin"})
    assert "Remote-User" not in upstream.requests[-1]["headers"]
    c.get("/navidrome/app/", headers={"Sec-Fetch-Site": "cross-site"})
    assert "Remote-User" not in upstream.requests[-1]["headers"]
    app.test_client().get("/navidrome/app/", headers={"Remote-User": "songs-admin"})
    assert "Remote-User" not in upstream.requests[-1]["headers"]
    r = c.post("/navidrome/api/playlist", data=b'{"a":1}', headers={"Content-Type": "application/json"})
    assert r.status_code == 200 and upstream.requests[-1]["body"] == b'{"a":1}' and upstream.requests[-1]["method"] == "POST"


def test_only_one_songs_process_runs_the_helpers(app, tmp_path):
    import addons
    gs = app.extensions["gs"]
    first, second = addons.Addons(gs), addons.Addons(gs)
    assert first._take_lock() is True
    # flock is per open file, so a second open in the same process stands in for another worker
    assert second._take_lock() is False
    # a follower's asks reach the leader through files
    second.leader = False
    second.request("downtify-restart")
    assert (gs.cfg.data / "bundled" / "requests" / "downtify-restart").exists()
    first.leader = True
    seen = []
    first._do = seen.append
    first._take_requests("downtify")
    assert seen == ["downtify-restart"] and not list((gs.cfg.data / "bundled" / "requests").iterdir())
    os.close(first._lock_fd)
    assert second._take_lock() is True                       # the lock is free once the leader is gone
    os.close(second._lock_fd)


def test_navidrome_root_with_slash_is_navidrome_not_the_site(app, upstream):
    _fake_addons(app.extensions["gs"])
    c = app.test_client()
    r = c.get("/navidrome/")
    assert r.headers.get("X-From") == "nd" and upstream.requests[-1]["path"] == "/navidrome"
    r = c.get("/navidrome")
    assert r.status_code == 308 and r.headers["Location"].endswith("/navidrome/")


def test_part_errors_are_not_taken_for_a_server_outage(app, admin_client):
    class Broken(FakeDT):
        def search(self, q):
            raise downtify.DowntifyError("Downtify answered 500.")
    _fake_addons(app.extensions["gs"], dt=Broken())
    r = admin_client.get("/api/admin/downtify/find?q=x")
    assert r.status_code == 424 and r.get_json()["message"] == "Downtify answered 500."


def test_navidrome_address_when_not_running(app):
    gs = app.extensions["gs"]
    gs.addons = None
    r = app.test_client().get("/navidrome/app/")
    assert r.status_code == 503 and b"turned off" in r.data


# --------------------------------------------------------------------------- Downtify
class FakeDT:
    def __init__(self):
        self.jobs = []
        self.batches = []

    def search(self, q):
        return [{"song_id": "yt1", "name": "Song One", "artists": ["A"], "album_name": "Al", "cover_url": "https://x/c.jpg",
                 "duration": 200, "url": "https://music.youtube.com/watch?v=yt1"}]

    def resolve(self, url):
        return {"kind": "album", "name": "Al", "subtitle": "A", "cover_url": "", "tracks": self.search("") * 2, "albums": []}

    def download_batch(self, songs):
        self.batches.append(songs)
        return {"job_ids": [s["song_id"] for s in songs], "count": len(songs)}

    def queue(self):
        return self.jobs


@needs_ffmpeg
def test_songs_from_downtify_reach_the_library(app, admin_client, db, tmp_path):
    gs = app.extensions["gs"]
    dt = FakeDT()
    _fake_addons(gs, dt=dt)
    r = admin_client.get("/api/admin/downtify/find?q=song one").get_json()
    assert r["kind"] == "search" and r["songs"][0]["title"] == "Song One" and r["songs"][0]["duration_ms"] == 200000
    raw = r["songs"][0]["raw"]
    r = admin_client.post("/api/admin/downtify/add", json={"songs": [raw], "rights": {"basis": "own", "confirmed": True}})
    assert r.status_code == 202
    assert dt.batches == [[raw]]
    iid = r.get_json()["ids"][0]
    # Downtify is working on it
    dt.jobs = [{"song": raw, "status": "downloading", "progress": 40, "message": "Downloading"}]
    downtify.watch_once(gs, dt)
    row = db.one("SELECT * FROM downtify_imports WHERE id=?", (iid,))
    assert row["status"] == "downloading" and row["progress"] == 0.4
    # done: the file goes through Songs' upload pipeline and is published
    folder = downtify.downloads_dir(gs.cfg) / "A" / "Al"
    folder.mkdir(parents=True)
    f = _mp3(folder / "A - Song One.mp3", "Song One", "A", 610)
    (folder / "A - Song One.lrc").write_text("[00:01.00]la la")
    dt.jobs = [{"song": raw, "status": "done", "progress": 100, "filename": "A/Al/A - Song One.mp3"}]
    downtify.watch_once(gs, dt)
    gs.jobs.run_all()
    row = db.one("SELECT * FROM downtify_imports WHERE id=?", (iid,))
    assert row["status"] == "done" and row["track_id"]
    t = db.one("SELECT * FROM tracks WHERE id=?", (row["track_id"],))
    assert t["title"] == "Song One" and t["status"] == "published" and "la la" in (t["lyrics_lrc"] or "")
    assert not f.exists() and not f.with_suffix(".lrc").exists()     # moved into the library
    # the same song again is recognised
    dt.jobs = [{"song": {"song_id": "yt2"}, "status": "done", "filename": "again.mp3"}]
    _mp3(downtify.downloads_dir(gs.cfg) / "x.mp3", "Song One", "A", 610)
    os.replace(downtify.downloads_dir(gs.cfg) / "x.mp3", downtify.downloads_dir(gs.cfg) / "again.mp3")
    db.x("INSERT INTO downtify_imports(job_key,song,status,created_at,updated_at) VALUES ('yt2','{}','queued',?,?)", (time.time(), time.time()))
    downtify.watch_once(gs, dt)
    dup = db.one("SELECT * FROM downtify_imports WHERE job_key='yt2'")
    assert dup["status"] == "done" and dup["message"] == "Already in your library." and dup["track_id"] == t["id"]


def test_downtify_failures_and_retry(app, admin_client, db):
    gs = app.extensions["gs"]
    dt = FakeDT()
    _fake_addons(gs, dt=dt)
    raw = dt.search("")[0]
    iid = admin_client.post("/api/admin/downtify/add", json={"songs": [raw]}).get_json()["ids"][0]
    dt.jobs = [{"song": raw, "status": "error", "message": "No match found"}]
    downtify.watch_once(gs, dt)
    row = db.one("SELECT * FROM downtify_imports WHERE id=?", (iid,))
    assert row["status"] == "failed" and row["message"] == "No match found"
    assert admin_client.post(f"/api/admin/downtify/imports/{iid}/retry").status_code == 200
    assert db.one("SELECT status FROM downtify_imports WHERE id=?", (iid,))["status"] == "queued" and len(dt.batches) == 2
    # a file outside Downtify's folder is never taken
    dt.jobs = [{"song": raw, "status": "done", "filename": "../../gaia.db"}]
    downtify.watch_once(gs, dt)
    assert db.one("SELECT status FROM downtify_imports WHERE id=?", (iid,))["status"] == "failed"
    assert admin_client.delete("/api/admin/downtify/imports").get_json()["removed"] == 1


def test_downtify_link_and_not_ready(app, admin_client):
    gs = app.extensions["gs"]
    dt = FakeDT()
    a = _fake_addons(gs, dt=dt)
    r = admin_client.get("/api/admin/downtify/find?q=https://open.spotify.com/album/x").get_json()
    assert r["kind"] == "album" and len(r["songs"]) == 2
    a.dt.ready, a.dt.state = False, "installing"
    r = admin_client.get("/api/admin/downtify/find?q=hi")
    assert r.status_code == 409 and "installed" in r.get_json()["message"]
    assert admin_client.post("/api/admin/downtify/add", json={"songs": []}).status_code in (409, 422)


def test_clean_song_rejects_junk():
    with pytest.raises(Exception):
        downtify.clean_song({"name": "no id"})
    s = downtify.clean_song({"song_id": "a", "name": "x" * 5000, "big": ["y" * 10000], 5: "bad"})
    assert len(s["name"]) == 2000 and "big" not in s


def test_settings_switches(admin_client):
    s = admin_client.get("/api/admin/settings").get_json()
    assert s["navidrome_enabled"] is True and s["downtify_enabled"] is True and s["navidrome_write_tags"] is True
    s = admin_client.put("/api/admin/settings", json={"downtify_enabled": False}).get_json()
    assert s["downtify_enabled"] is False
    assert admin_client.put("/api/admin/settings", json={"downtify_enabled": "no"}).status_code == 422


# --------------------------------------------------------------------------- Downtify sign-in recovery
class DowntifyAuth:
    """Just enough of Downtify's sign-in to test how Songs keeps its token working."""

    def __init__(self):
        self.reset()
        self.login_status = None        # e.g. 429 to act busy
        self.srv = Server(self.handle)

    def reset(self):
        self.password, self.tokens, self.cookies, self.n = "downtify", set(), set(), 0

    def handle(self, method, path, headers, body):
        js = json.loads(body or b"{}")
        ok = (200, {"Content-Type": "application/json"})
        if path == "/api/health":
            return *ok, b'{"ok": true}'
        if path == "/api/auth/login":
            if self.login_status:
                return self.login_status, {}, b"{}"
            if js.get("password") != self.password:
                return 401, {}, b'{"detail": "Wrong username or password"}'
            self.n += 1
            self.cookies.add(f"c{self.n}")
            return 200, {"Content-Type": "application/json", "Set-Cookie": f"s=c{self.n}; Path=/"}, b"{}"
        if path == "/api/me/password":
            if js.get("current_password") != self.password:
                return 403, {}, b"{}"
            self.password = js["new_password"]
            return *ok, b"{}"
        if path == "/api/auth/token":
            if js.get("password") != self.password:
                return 401, {}, b"{}"
            self.n += 1
            t = f"dtfy_t{self.n}"
            self.tokens.add(t)
            return *ok, json.dumps({"token": t}).encode()
        if path == "/api/settings/update":
            return *ok, b"{}"
        if path == "/api/queue":
            if headers.get("Authorization", "")[7:] not in self.tokens:
                return 401, {}, b'{"detail": "Not signed in"}'
            return *ok, b"[]"
        return 404, {}, b"{}"


@pytest.fixture()
def dtauth(monkeypatch):
    f = DowntifyAuth()
    monkeypatch.setattr(downtify, "base_url", lambda c: f"http://127.0.0.1:{f.srv.port}")
    yield f
    f.srv.close()


def _leader(app):
    import addons
    a = addons.Addons(app.extensions["gs"])
    a.leader = True
    return a


def test_a_refused_token_is_replaced_without_any_step(app, dtauth):
    a = _leader(app)
    first = a.dt_client.bootstrap()["token"]
    dtauth.tokens.clear()                       # Downtify forgot Songs' token
    assert a.dt_client.queue() == []            # Songs signed in again and asked once more
    cr = a.dt_client.creds()
    assert cr["token"] != first and cr["token"] in dtauth.tokens and cr["password"] == dtauth.password


def test_saved_details_without_a_token_are_finished_off(app, dtauth):
    a = _leader(app)
    a.dt_client.bootstrap()
    cr = a.dt_client.creds()
    a.dt_client._save_creds({**cr, "token": ""})   # left like this when a set-up was cut short
    assert a.dt_client.bootstrap()["token"] in dtauth.tokens


def test_a_lost_password_resets_only_downtifys_own_account(app, dtauth):
    a = _leader(app)
    c = app.extensions["gs"].cfg
    a.dt_client.bootstrap()
    home = downtify.home(c)
    (home / "data").mkdir(parents=True, exist_ok=True)
    (home / "data" / "downtify.db").write_text("old")
    (home / "downloads").mkdir(parents=True, exist_ok=True)
    (home / "downloads" / "keep.mp3").write_text("x")
    a.dt_client._save_creds({"username": "admin", "password": "nobody-knows", "token": "dtfy_gone"})
    dtauth.password = "changed-elsewhere"

    class Child:                                # stands in for Downtify; a fresh start is a fresh database
        wanted, error, running, restarts = True, None, True, 0

        def stop(self, **kw):
            self.wanted = False

        def start(self):
            self.wanted = True
            dtauth.reset()
    a.dt.child = Child()
    a.dt_setup()
    assert a.dt_client.token_works() and a.dt.ready and a.dt.state == "running"
    backups = list(home.glob("data-before-reset-*"))
    assert len(backups) == 1 and (backups[0] / "downtify.db").read_text() == "old"
    assert (home / "downloads" / "keep.mp3").exists() and not (home / "data" / "downtify.db").exists()


def test_a_busy_downtify_is_never_reset(app, dtauth):
    a = _leader(app)
    c = app.extensions["gs"].cfg
    a.dt_client.bootstrap()
    (downtify.home(c) / "data").mkdir(parents=True, exist_ok=True)
    dtauth.tokens.clear()
    dtauth.login_status = 429
    with pytest.raises(downtify.DowntifyError) as e:
        a.dt_client.queue()
    assert "429" in str(e.value)
    assert not list(downtify.home(c).glob("data-before-reset-*")) and a.dt_client.creds()["password"] == dtauth.password


def test_set_up_again_from_admin(app, admin_client, tmp_path):
    a = _fake_addons(app.extensions["gs"], dt=FakeDT())
    r = admin_client.post("/api/admin/downtify/setup", headers={"X-Request": "GaiaSongs"})
    assert r.status_code == 202 and a.requests == ["downtify-setup"]
    log = downtify.home(app.extensions["gs"].cfg) / "downtify.log"
    log.parent.mkdir(parents=True, exist_ok=True)
    log.write_text("line one\nline two\n")
    # the log shows in any Songs process, also one that does not run Downtify itself
    assert admin_client.get("/api/admin/downtify").get_json()["log"] == ["line one", "line two"]


def test_a_songs_process_that_does_not_run_downtify_fixes_the_token_too(app, dtauth):
    import addons
    lead = _leader(app)
    lead.dt_client.bootstrap()
    other = addons.Addons(app.extensions["gs"])         # another gunicorn worker
    dtauth.tokens.clear()
    assert other.dt_client.queue() == []
    assert not (app.extensions["gs"].cfg.data / "bundled" / "requests").exists()   # no need to ask the runner


def test_the_helper_log_says_when_and_why_songs_stopped_it(tmp_path):
    script = tmp_path / "kid.py"
    script.write_text("import time\nprint('hello', flush=True)\nwhile True: time.sleep(1)\n")
    pid_file = tmp_path / "kid.pid"
    pid_file.write_text("999999\n")                       # left by a Songs process that ended
    k = children.Child("kid", [sys.executable, script], log_path=tmp_path / "kid.log", pid_file=pid_file)
    k.start()
    for _ in range(50):
        if k.running and "hello" in "\n".join(k.log_tail()):
            break
        time.sleep(0.1)
    k.restart("Restart was pressed in Admin")
    for _ in range(50):
        if k.running:
            break
        time.sleep(0.1)
    k.stop()
    text = "\n".join(k.log_tail(50))
    assert "kid's last run ended with the Songs process that ran it" in text
    assert "Songs started kid" in text and "Songs stopped kid: Restart was pressed in Admin" in text
    assert text.rstrip().endswith("Songs stopped kid: Songs is stopping")


def test_health_checks_use_navidromes_quiet_ping(app, monkeypatch):
    """/rest/ping without a user makes Navidrome log two warnings each time: the health check asks /ping instead."""
    import requests
    seen = []

    class R:
        def __init__(self, code):
            self.status_code = code

        def json(self):
            return {"subsonic-response": {"status": "failed", "serverVersion": "0.58"}}
    from urllib.parse import urlsplit
    answers = {"/ping": 200}
    monkeypatch.setattr(requests, "get", lambda url, **kw: seen.append(url) or R(answers.get(urlsplit(url).path, 404)))
    monkeypatch.setattr(requests, "request", lambda method, url, **kw: seen.append(url) or R(200))
    client = navidrome.Client(app.extensions["gs"].cfg)
    assert client.alive() is True
    assert len(seen) == 1 and seen[0].endswith("/ping") and "/rest/" not in seen[0]
    answers.clear()                                         # an old Navidrome without /ping: fall back to the Subsonic ping
    seen.clear()
    assert client.alive() is True and "/rest/ping" in seen[-1]
    monkeypatch.setattr(requests, "get", lambda url, **kw: (_ for _ in ()).throw(requests.ConnectionError()))
    assert client.alive() is False
