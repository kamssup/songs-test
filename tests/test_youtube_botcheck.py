"""YouTube's bot check: Songs pauses Downtify, waits, tries the held songs again, and lets an admin add cookies or
SoundCloud from Add songs."""
from __future__ import annotations

import downtify
from test_navidrome_downtify import FakeDT, _fake_addons

BOT_ERR = ("ERROR: [youtube] abc: Sign in to confirm you\u2019re not a bot. Use --cookies-from-browser or --cookies "
           "for the authentication.")


class BotDT(FakeDT):
    def __init__(self):
        super().__init__()
        self.paused = []
        self.settings_ = {"audio_providers": ["youtube-music"], "max_parallel_downloads": 3}
        self.cookie_file = None
        self.checked = 0

    def pause(self, on):
        self.paused.append(on)

    def settings(self):
        return dict(self.settings_)

    def update_settings(self, values):
        self.settings_.update(values)
        return self.settings()

    def _status(self):
        return {"configured": self.cookie_file is not None, "locked": False, "updated_at": 1.0 if self.cookie_file else None,
                "health": {"state": "valid" if self.cookie_file else "unknown", "checked_at": None, "message": None,
                           "bot_check_at": None}}

    def cookies(self):
        return self._status()

    def upload_cookies(self, data):
        self.cookie_file = data
        return {**self._status(), "warnings": []}

    def check_cookies(self):
        self.checked += 1
        return self._status()

    def delete_cookies(self):
        self.cookie_file = None
        return self._status()


def _add(admin_client, dt, n=2):
    songs = []
    for i in range(n):
        s = dict(dt.search("")[0], song_id=f"yt{i}", name=f"Song {i}")
        songs.append(s)
    ids = admin_client.post("/api/admin/downtify/add", json={"songs": songs}).get_json()["ids"]
    return songs, ids


def test_bot_check_pauses_downtify_holds_the_songs_and_tries_again_later(app, admin_client, db):
    gs = app.extensions["gs"]
    dt = BotDT()
    _fake_addons(gs, dt=dt)
    songs, ids = _add(admin_client, dt)
    dt.jobs = [{"song": s, "status": "error", "message": BOT_ERR} for s in songs]
    downtify.watch_once(gs, dt)
    rows = db.q("SELECT * FROM downtify_imports ORDER BY id")
    assert all(r["status"] == "queued" and r["message"].startswith(downtify.BOT_HOLD) for r in rows)
    assert dt.paused == [True]                                   # paused once, not once per song
    w = downtify.youtube_wait(gs.cfg)
    assert w["level"] == 1 and w["until"] - w["since"] == downtify.BOT_WAITS[0]
    info = admin_client.get("/api/admin/downtify").get_json()
    assert info["youtube_wait"]["until"] == w["until"]
    # while waiting, Downtify's old error rows don't fail the songs
    downtify.watch_once(gs, dt)
    assert db.one("SELECT COUNT(*) n FROM downtify_imports WHERE status='failed'")["n"] == 0
    batches = len(dt.batches)
    # the wait is over: Downtify carries on and gets the songs again
    w["until"] = downtify.now() - 1
    downtify._set_wait(gs.cfg, w)
    dt.jobs = []
    downtify.watch_once(gs, dt)
    assert dt.paused == [True, False]
    assert len(dt.batches) == batches + 2
    assert all(r["message"] == "Trying again after YouTube's bot check." for r in db.q("SELECT * FROM downtify_imports"))
    assert admin_client.get("/api/admin/downtify").get_json()["youtube_wait"] is None


def test_a_check_that_comes_back_waits_longer(app, admin_client, db):
    gs = app.extensions["gs"]
    dt = BotDT()
    _fake_addons(gs, dt=dt)
    downtify._set_wait(gs.cfg, {"until": 0, "level": 1})
    songs, ids = _add(admin_client, dt, 1)
    dt.jobs = [{"song": songs[0], "status": "error", "message": BOT_ERR}]
    downtify.watch_once(gs, dt)
    w = downtify.youtube_wait(gs.cfg)
    assert w["level"] == 2 and w["until"] - w["since"] == downtify.BOT_WAITS[1]
    # the longest wait is capped
    downtify._set_wait(gs.cfg, {"until": 0, "level": 99})
    assert downtify._bot_wait_starts(gs.cfg, dt)["until"] - downtify.now() <= downtify.BOT_WAITS[-1] + 1


def test_try_now_ends_the_wait(app, admin_client, db):
    gs = app.extensions["gs"]
    dt = BotDT()
    _fake_addons(gs, dt=dt)
    downtify._set_wait(gs.cfg, {"until": downtify.now() + 900, "level": 1})
    assert admin_client.post("/api/admin/downtify/youtube-retry").status_code == 200
    assert downtify.youtube_wait(gs.cfg)["until"] <= downtify.now()


def test_other_errors_still_fail_normally(app, admin_client, db):
    gs = app.extensions["gs"]
    dt = BotDT()
    _fake_addons(gs, dt=dt)
    songs, ids = _add(admin_client, dt, 1)
    dt.jobs = [{"song": songs[0], "status": "error", "message": "HTTP Error 403: Forbidden"}]
    downtify.watch_once(gs, dt)
    assert db.one("SELECT status FROM downtify_imports WHERE id=?", (ids[0],))["status"] == "failed"
    assert dt.paused == [] and not downtify.youtube_wait(gs.cfg)


COOKIES = (b"# Netscape HTTP Cookie File\n.youtube.com\tTRUE\t/\tTRUE\t1999999999\tSID\tabc\n")


def test_admin_uploads_checks_and_removes_youtube_cookies(app, admin_client, db):
    gs = app.extensions["gs"]
    dt = BotDT()
    _fake_addons(gs, dt=dt)
    assert admin_client.get("/api/admin/downtify/cookies").get_json()["configured"] is False
    r = admin_client.post("/api/admin/downtify/cookies", data=COOKIES, headers={"Content-Type": "text/plain"})
    assert r.status_code == 200 and r.get_json()["configured"] is True and r.get_json()["state"] == "valid"
    assert dt.cookie_file == COOKIES
    assert admin_client.post("/api/admin/downtify/cookies/check").get_json()["configured"] is True and dt.checked == 1
    assert admin_client.delete("/api/admin/downtify/cookies").status_code == 200 and dt.cookie_file is None
    # the file itself is never written to Songs' audit log
    assert "abc" not in str([dict(r) for r in db.q("SELECT * FROM audit_log")])   # rows, not their repr: a memory address can hold "abc"


def test_a_file_that_is_not_youtube_cookies_is_refused(app, admin_client, db):
    gs = app.extensions["gs"]
    dt = BotDT()
    _fake_addons(gs, dt=dt)
    r = admin_client.post("/api/admin/downtify/cookies", data=b"hello", headers={"Content-Type": "text/plain"})
    assert r.status_code == 422 and dt.cookie_file is None


def test_youtube_cookies_are_for_admins_only(app, client, user_client):
    for c in (client, user_client):
        assert c.get("/api/admin/downtify/cookies").status_code in (401, 403)
        assert c.post("/api/admin/downtify/cookies", data=COOKIES).status_code in (401, 403)


def test_soundcloud_can_be_turned_on_as_a_second_source(app, admin_client):
    gs = app.extensions["gs"]
    dt = BotDT()
    _fake_addons(gs, dt=dt)
    assert admin_client.get("/api/admin/downtify/sources").get_json() == {"soundcloud": False}
    assert admin_client.post("/api/admin/downtify/sources", json={"soundcloud": True}).get_json() == {"soundcloud": True}
    assert dt.settings_["audio_providers"] == ["youtube-music", "soundcloud"]
    admin_client.post("/api/admin/downtify/sources", json={"soundcloud": False})
    assert dt.settings_["audio_providers"] == ["youtube-music"]


def test_songs_asks_downtify_for_two_downloads_at_a_time():
    assert downtify.SETTINGS["max_parallel_downloads"] == 2
