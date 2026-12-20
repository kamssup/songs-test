"""Fixes from the outside reviews of Songs 1.6.1: Navidrome tags never change the stored file, a failed Downtify install
is tried again, Songs never takes over a Navidrome account it didn't make, Downtify rows follow their own job, and
the helpers' last status says they stopped."""
from __future__ import annotations

import hashlib
import json
import os

import pytest

import addons
import bundled
import downtify
import navidrome
from test_navidrome_downtify import FakeDT, FakeND, _fake_addons, _mp3, _upload, needs_ffmpeg


def _sha(p):
    return hashlib.sha256(p.read_bytes()).hexdigest()


# --------------------------------------------------------------------------- Navidrome tags (#1, #15)
@needs_ffmpeg
def test_navidrome_tags_never_change_the_file_songs_streams(admin_client, app, db, tmp_path, monkeypatch):
    gs = app.extensions["gs"]
    monkeypatch.setattr(navidrome, "KEEP_FREE", 0)
    a = _upload(admin_client, _mp3(tmp_path / "a.mp3", "Tesher - Jalebi Baby (Official Video)"), "a.mp3")
    gs.jobs.run_all()
    stored = gs.cfg.data / db.one("SELECT path FROM track_files WHERE track_id=?", (a["track_id"],))["path"]
    before, size, mtime = _sha(stored), stored.stat().st_size, stored.stat().st_mtime
    navidrome.sync_library(gs)
    admin_client.patch(f"/api/admin/tracks/{a['track_id']}", json={"title": "Jalebi Baby (Remix)"})
    navidrome.sync_library(gs)
    assert _sha(stored) == before and stored.stat().st_size == size and stored.stat().st_mtime == mtime
    assert not list(stored.parent.glob("*.tagging"))


@needs_ffmpeg
def test_a_file_that_already_has_the_right_names_is_shared_not_copied(admin_client, app, db, tmp_path, monkeypatch):
    gs = app.extensions["gs"]
    monkeypatch.setattr(navidrome, "KEEP_FREE", 0)
    a = _upload(admin_client, _mp3(tmp_path / "a.mp3", "Kalyaana Maalai", "S. P. Balasubrahmanyam"), "a.mp3")
    gs.jobs.run_all()
    t = db.one("SELECT title FROM tracks WHERE id=?", (a["track_id"],))
    w = navidrome._desired(db, gs.cfg)[a["track_id"]]
    # make the stored file carry exactly Songs' names, as most uploads and Downtify downloads do
    import mutagen
    f = mutagen.File(str(w["src"]), easy=True)
    for k, v in navidrome._easy(w["tags"]).items():
        try:
            f[k] = v
        except (KeyError, ValueError):
            pass
    f.save()
    assert navidrome.tags_match(w["src"], w["tags"]) and t["title"] == "Kalyaana Maalai"
    res = navidrome.sync_library(gs)
    link = navidrome.music_dir(gs.cfg) / w["link"]
    assert res["tagged"] == 0 and os.stat(link).st_ino == os.stat(w["src"]).st_ino   # a hard link: no extra space


@needs_ffmpeg
def test_without_room_for_a_copy_navidrome_shares_the_file_as_it_is(admin_client, app, db, tmp_path, monkeypatch):
    gs = app.extensions["gs"]
    monkeypatch.setattr(navidrome, "KEEP_FREE", 10 ** 18)
    a = _upload(admin_client, _mp3(tmp_path / "a.mp3", "Tesher - Jalebi Baby (Official Video)"), "a.mp3")
    gs.jobs.run_all()
    res = navidrome.sync_library(gs)
    w = navidrome._desired(db, gs.cfg)[a["track_id"]]
    assert res["untagged"] == 1 and res["tagged"] == 0
    assert os.stat(navidrome.music_dir(gs.cfg) / w["link"]).st_ino == os.stat(w["src"]).st_ino


# --------------------------------------------------------------------------- Downtify install (#3)
def test_a_downtify_install_whose_repair_fails_is_not_marked_installed(app, monkeypatch):
    c = app.extensions["gs"].cfg
    monkeypatch.setattr(bundled, "install_binary", lambda c, name: "/usr/bin/true")
    monkeypatch.setattr(bundled.shutil, "which", lambda name: "/usr/bin/git")

    def run(argv, env, cwd=None, timeout=0, what=""):
        if argv[:2] == ["git", "clone"]:
            os.makedirs(os.path.join(argv[-1], ".git"))
            open(os.path.join(argv[-1], "requirements.txt"), "w").close()
        if "rev-parse" in argv:
            return bundled.DOWNTIFY["commit"]
        return ""
    monkeypatch.setattr(bundled, "_run", run)
    monkeypatch.setattr(bundled, "_venv_ok", lambda base: False)       # the moved venv never works
    with pytest.raises(bundled.InstallError):
        bundled.install_downtify(c)
    assert not (bundled.downtify_dir(c) / ".installed").exists()
    assert not bundled.downtify_installed(c)
    # when it works, the marker is written
    monkeypatch.setattr(bundled, "_venv_ok", lambda base: True)
    py = bundled.downtify_dir(c) / "venv" / "bin" / "python"
    monkeypatch.setattr(bundled, "downtify_python", lambda c: py)
    bundled.install_downtify(c)
    assert (bundled.downtify_dir(c) / ".installed").read_text() == bundled.DOWNTIFY["commit"]


# --------------------------------------------------------------------------- Navidrome accounts (#6)
def test_songs_never_takes_over_a_navidrome_account_it_did_not_make(app, db, user_id):
    gs = app.extensions["gs"]
    nd = FakeND()
    user = db.one("SELECT * FROM users WHERE id=?", (user_id,))
    name = user["email"].split("@")[0].lower()
    nd.users_["nd-own"] = {"userName": name, "password": "theirs"}          # made in Navidrome itself
    r = navidrome.set_app_password(gs, nd, user)
    assert r["username"] == name + "2"
    assert nd.users_["nd-own"]["password"] == "theirs" and ("password", name) not in nd.calls
    # asking again changes the user's own account, still not the other one
    navidrome.set_app_password(gs, nd, user)
    assert nd.users_["nd-own"]["password"] == "theirs"


# --------------------------------------------------------------------------- Downtify job keys (#7)
def test_each_row_follows_its_own_song_even_if_downtify_lists_jobs_differently(app, admin_client, db):
    gs = app.extensions["gs"]

    class Odd(FakeDT):
        def download_batch(self, songs):
            self.batches.append(songs)
            return {"job_ids": [songs[-1]["song_id"]], "count": 1}           # short and out of order
    dt = Odd()
    _fake_addons(gs, dt=dt)
    songs = [dict(dt.search("")[0], song_id=f"yt{i}", name=f"Song {i}") for i in range(3)]
    admin_client.post("/api/admin/downtify/add", json={"songs": songs})
    keys = [r["job_key"] for r in db.q("SELECT job_key FROM downtify_imports ORDER BY id")]
    assert keys == ["yt0", "yt1", "yt2"]


# --------------------------------------------------------------------------- helpers status (audit #11)
def test_no_status_write_after_the_last_one_says_running(app):
    gs = app.extensions["gs"]
    h = addons.Addons(gs)
    h.write_status(final=True)
    h.write_status()                       # the status loop, a moment late
    st = json.loads((bundled.root(gs.cfg) / "status.json").read_text())
    assert st["running"] is False
    assert not list(bundled.root(gs.cfg).glob("status*.tmp"))
