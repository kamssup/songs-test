"""Searching again when Downtify finds no match, skipping songs already in the library, keeping yt-dlp current."""
from __future__ import annotations

import json
import subprocess
import time
from types import SimpleNamespace

import pytest

import bundled
import downtify
import dtmatch
from test_navidrome_downtify import FakeDT, _fake_addons, _mp3, _upload


def spotify_song(name, artists, album="", duration=240, sid="sp1", **kw):
    return {"song_id": sid, "name": name, "artists": artists, "album_name": album, "duration": duration,
            "url": f"https://open.spotify.com/track/{sid}", "source": "spotify", **kw}


# --------------------------------------------------------------------------- matching
@pytest.mark.parametrize("name,title,film", [
    ('Yaarai Nambi - From "Bama Vijayam"', "Yaarai Nambi", "Bama Vijayam"),
    ('Thottu Thottu (Form "Ethirum Puthirum")', "Thottu Thottu", "Ethirum Puthirum"),
    ("Thendral Vandhu (Original Motion Picture Soundtrack)", "Thendral Vandhu", ""),
    ("Kalyaana Maalai", "Kalyaana Maalai", ""),
    ("Song - Remastered 2011", "Song", ""),
])
def test_clean_title(name, title, film):
    assert dtmatch.clean_title(name) == (title, film)


def test_romanised_spellings_match():
    assert dtmatch.title_score('Ponaal Pogattum - From "Padithal Mattum Podhuma"', "Ponal Pogatum") >= 0.78
    assert dtmatch.title_score("Thendral Vandhu", "Thendral Vanthu") >= 0.78
    assert dtmatch.title_score("Kalyaana Maalai", "Kalyana Malai") >= 0.78
    assert dtmatch.title_score("Thendral Vandhu", "Kanmani Anbodu") < 0.78


def test_simpler_searches():
    qs = dtmatch.queries(spotify_song('Yaarai Nambi - From "Bama Vijayam"', ["T. M. Soundararajan", "P. Susheela"]))
    assert qs[0] == "Yaarai Nambi T. M. Soundararajan" and "Yaarai Nambi Bama Vijayam" in qs and "Yaarai Nambi" in qs
    assert len(qs) == len(set(qs))


def test_picks_the_right_upload_and_skips_karaoke_and_wrong_length():
    song = spotify_song('Yaarai Nambi - From "Bama Vijayam"', ["T. M. Soundararajan"], duration=200)
    cands = [
        {"id": "k", "title": "Yaarai Nambi Karaoke", "duration": 200},
        {"id": "long", "title": "Yaarai Nambi", "duration": 600},
        {"id": "other", "title": "Ullathil Nalla Ullam", "duration": 200},
        {"id": "good", "title": "Yaarai Nambi | Bama Vijayam | TMS", "channel": "Saregama Tamil", "duration": 205},
    ]
    assert dtmatch.best(song, cands, plain_youtube=True)["id"] == "good"
    assert dtmatch.best(song, cands[:3]) is None


# --------------------------------------------------------------------------- already in the library
@pytest.mark.skipif(not __import__("conftest").find_ffmpeg(), reason="ffmpeg is needed")
def test_songs_already_in_the_library_are_not_downloaded(app, admin_client, db, tmp_path):
    gs = app.extensions["gs"]
    _upload(admin_client, _mp3(tmp_path / "x.mp3", "Kalyaana Maalai", "S. P. Balasubrahmanyam", 500), "x.mp3")
    gs.jobs.run_all()
    have = db.one("SELECT id, duration_ms FROM tracks WHERE title='Kalyaana Maalai'")
    assert have
    dt = FakeDT()
    _fake_addons(gs, dt=dt)
    here = spotify_song("Kalyaana Maalai", ["S. P. Balasubrahmanyam", "Ilaiyaraaja"], duration=have["duration_ms"] / 1000, sid="a")
    new = spotify_song("Thendral Vandhu", ["Ilaiyaraaja", "S. Janaki"], sid="b")
    ids = admin_client.post("/api/admin/downtify/add", json={"songs": [here, new]}).get_json()["ids"]
    assert dt.batches == [[new]]                       # only the new one goes to Downtify
    rows = {r["id"]: r for r in db.q("SELECT * FROM downtify_imports")}
    assert rows[ids[0]]["status"] == "done" and rows[ids[0]]["track_id"] == have["id"]
    assert rows[ids[0]]["message"] == downtify.ALREADY_HERE and rows[ids[1]]["status"] == "queued"
    # adding only songs that are here sends nothing to Downtify
    admin_client.post("/api/admin/downtify/add", json={"songs": [here]})
    assert len(dt.batches) == 1


def test_same_isrc_counts_as_the_same_song(app, db):
    t = time.time()
    tid = db.x("INSERT INTO tracks(title,isrc,status,created_at,updated_at) VALUES ('X','INA0123',?,?,?)",
               ("published", t, t)).lastrowid
    assert dtmatch.in_library(db, spotify_song("Other Name", ["Someone"], isrc="ina0123")) == tid
    db.x("UPDATE tracks SET deleted_at=? WHERE id=?", (t, tid))
    assert dtmatch.in_library(db, spotify_song("Other Name", ["Someone"], isrc="ina0123")) is None


# --------------------------------------------------------------------------- searching again
class MatchDT(FakeDT):
    def __init__(self, ytm):
        super().__init__()
        self.ytm = ytm
        self.queries = []

    def search(self, q):
        self.queries.append(q)
        return self.ytm(q)


def _wait_search(iid):
    t0 = time.time()
    while iid in downtify._searching and time.time() - t0 < 10:
        time.sleep(0.05)


def test_no_match_is_searched_again_on_youtube_music(app, admin_client, db):
    gs = app.extensions["gs"]
    song = spotify_song('Yaarai Nambi - From "Bama Vijayam"', ["T. M. Soundararajan"], duration=200)
    dt = MatchDT(lambda q: [{"song_id": "vidYTM", "name": "Yaarai Nambi", "artists": ["T.M. Soundararajan"],
                             "duration": 203, "source": "youtube"}] if "Yaarai" in q else [])
    _fake_addons(gs, dt=dt)
    iid = admin_client.post("/api/admin/downtify/add", json={"songs": [song]}).get_json()["ids"][0]
    dt.jobs = [{"song": song, "status": "error", "message": "Could not find a YouTube match for 'Yaarai Nambi'"}]
    downtify.watch_once(gs, dt)
    _wait_search(iid)
    row = db.one("SELECT * FROM downtify_imports WHERE id=?", (iid,))
    assert row["status"] == "queued" and row["youtube_id"] == "vidYTM" and row["search_step"] == 2
    assert dt.batches[-1][0]["youtube_id"] == "vidYTM" and dt.batches[-1][0]["name"] == song["name"]
    assert dt.queries[0] == "Yaarai Nambi T. M. Soundararajan"


def test_then_plain_youtube_and_a_clear_message_when_nothing_fits(app, admin_client, db, monkeypatch):
    gs = app.extensions["gs"]
    song = spotify_song("Paramasivan Kazhuthil", ["T. M. Soundararajan"], album="Suryagandhi", duration=250, sid="p")
    dt = MatchDT(lambda q: [])
    _fake_addons(gs, dt=dt)
    yt = {"hits": [{"id": "ytv", "title": "Paramasivan Kazhuthil | Suryagandhi | TMS", "channel": "Old Songs",
                    "duration": 262}]}
    monkeypatch.setattr(downtify, "youtube_search", lambda c, q, limit=8: [dict(h, artists=[], album="") for h in yt["hits"]])
    iid = admin_client.post("/api/admin/downtify/add", json={"songs": [song]}).get_json()["ids"][0]
    dt.jobs = [{"song": song, "status": "error", "message": "Could not find a YouTube match for 'Paramasivan'"}]
    downtify.watch_once(gs, dt)
    _wait_search(iid)
    row = db.one("SELECT * FROM downtify_imports WHERE id=?", (iid,))
    assert row["youtube_id"] == "ytv" and "YouTube" in row["message"]
    # Try again starts over; this time nothing fits anywhere
    db.x("UPDATE downtify_imports SET status='failed' WHERE id=?", (iid,))
    admin_client.post(f"/api/admin/downtify/imports/{iid}/retry")
    assert "youtube_id" not in dt.batches[-1][0]
    yt["hits"] = [{"id": "x", "title": "Something Else", "duration": 250}]
    downtify.watch_once(gs, dt)
    _wait_search(iid)
    row = db.one("SELECT * FROM downtify_imports WHERE id=?", (iid,))
    assert row["status"] == "failed" and row["message"] == downtify.NOT_FOUND_MSG
    # a failure of the video Songs picked is not searched a third time
    db.x("UPDATE downtify_imports SET status='queued', search_step=2, youtube_id='ytv' WHERE id=?", (iid,))
    n = len(dt.batches)
    downtify.watch_once(gs, dt)
    assert len(dt.batches) == n and db.one("SELECT status FROM downtify_imports WHERE id=?", (iid,))["status"] == "failed"


def test_youtube_search_reads_yt_dlp_output(app, monkeypatch, tmp_path):
    c = app.extensions["gs"].cfg
    py = tmp_path / "python"
    py.write_text("")
    monkeypatch.setattr(bundled, "downtify_python", lambda c: py)
    out = {"entries": [{"id": "abc", "title": "T", "channel": "Ch", "duration": 61.0}, {"title": "no id"}]}
    seen = {}

    def run(argv, **kw):
        seen["argv"] = argv
        return SimpleNamespace(returncode=0, stdout=json.dumps(out))
    monkeypatch.setattr(subprocess, "run", run)
    assert downtify.youtube_search(c, "q words") == [{"id": "abc", "title": "T", "artists": [], "channel": "Ch",
                                                      "album": "", "duration": 61.0}]
    assert seen["argv"][-1] == "ytsearch8:q words" and "--flat-playlist" in seen["argv"]


def test_a_long_message_and_progress_reach_the_page(app, admin_client, db):
    gs = app.extensions["gs"]
    dt = FakeDT()
    _fake_addons(gs, dt=dt)
    raw = dt.search("")[0]
    iid = admin_client.post("/api/admin/downtify/add", json={"songs": [raw]}).get_json()["ids"][0]
    dt.jobs = [{"song": raw, "status": "downloading", "progress": 0, "message": "Finding a match"}]
    downtify.watch_once(gs, dt)
    dt.jobs[0].update(progress=57, message="Downloading")
    downtify.watch_once(gs, dt)
    item = [i for i in admin_client.get("/api/admin/downtify").get_json()["imports"] if i["id"] == iid][0]
    assert item["progress"] == 0.57 and item["message"] == "Downloading"


# --------------------------------------------------------------------------- yt-dlp
def test_yt_dlp_is_updated_once_a_day_when_newer(app, monkeypatch):
    c = app.extensions["gs"].cfg
    monkeypatch.setattr(bundled, "downtify_installed", lambda c: True)
    monkeypatch.setattr(bundled, "ytdlp_version", lambda c: "2026.12.12")
    monkeypatch.setattr(bundled, "install_binary", lambda c, n: "uv")
    ran = []
    monkeypatch.setattr(bundled, "_run", lambda argv, env, **kw: ran.append(argv))
    monkeypatch.setattr(bundled, "latest_ytdlp", lambda timeout=15: "2026.12.12")
    assert bundled.update_ytdlp(c) is None and not ran            # already the newest
    monkeypatch.setattr(bundled, "latest_ytdlp", lambda timeout=15: "2027.1.3")
    assert bundled.update_ytdlp(c) is None                          # checked today already
    assert bundled.update_ytdlp(c, force=True) == "2027.1.3"
    assert ran[-1][-1] == "yt-dlp==2027.1.3" and ran[-1][:3] == ["uv", "pip", "install"]


def test_songs_unfinished_when_downtify_restarts_start_again(app, admin_client, db):
    gs = app.extensions["gs"]
    dt = FakeDT()
    _fake_addons(gs, dt=dt)
    raw = dt.search("")[0]
    iid = admin_client.post("/api/admin/downtify/add", json={"songs": [raw]}).get_json()["ids"][0]
    dt.jobs = [{"song": raw, "status": "downloading", "progress": 30}]
    downtify.watch_once(gs, dt)
    dt.jobs = []                                              # Downtify restarted and forgot it
    downtify.watch_once(gs, dt)
    assert len(dt.batches) == 1                               # not at once: it may just be slow to list it
    for n in range(1, downtify.MAX_RESENDS + 1):
        db.x("UPDATE downtify_imports SET updated_at=updated_at-60 WHERE id=?", (iid,))
        downtify.watch_once(gs, dt)
        row = db.one("SELECT * FROM downtify_imports WHERE id=?", (iid,))
        assert row["status"] == "queued" and row["resent"] == n and len(dt.batches) == 1 + n
    db.x("UPDATE downtify_imports SET updated_at=updated_at-60 WHERE id=?", (iid,))
    downtify.watch_once(gs, dt)
    assert db.one("SELECT status FROM downtify_imports WHERE id=?", (iid,))["status"] == "failed"


def test_waiting_songs_show_their_place_in_line(app, admin_client, db):
    gs = app.extensions["gs"]
    dt = FakeDT()
    _fake_addons(gs, dt=dt)
    raw = dt.search("")[0]
    iid = admin_client.post("/api/admin/downtify/add", json={"songs": [raw]}).get_json()["ids"][0]
    dt.jobs = [{"song": raw, "status": "queued", "progress": 0, "message": "", "position": 7}]
    downtify.watch_once(gs, dt)
    assert db.one("SELECT message FROM downtify_imports WHERE id=?", (iid,))["message"] == "Number 7 in line"
    dt.jobs[0].update(position=2)
    downtify.watch_once(gs, dt)
    assert db.one("SELECT message FROM downtify_imports WHERE id=?", (iid,))["message"] == "Number 2 in line"


def test_a_song_in_several_playlists_is_added_once(app, admin_client, db):
    gs = app.extensions["gs"]
    dt = FakeDT()
    _fake_addons(gs, dt=dt)
    a = spotify_song("Shivashtakam", ["S. P. Balasubrahmanyam", "Ramu"], sid="s1")
    a_again = dict(a)                                                       # the same song from a second playlist
    single = spotify_song("Shivashtakam", ["S. P. Balasubrahmanyam"], album="Siva Stuthi", sid="s2", duration=243)
    other = spotify_song("Bilvashtakam", ["S. P. Balasubrahmanyam"], sid="s3")
    r = admin_client.post("/api/admin/downtify/add", json={"songs": [a, a_again, other]}).get_json()
    assert len(r["ids"]) == 2 and r["already_coming"] == 1 and len(dt.batches[-1]) == 2
    # while those are on their way, another playlist with the same songs adds nothing new
    r = admin_client.post("/api/admin/downtify/add", json={"songs": [single, other]}).get_json()
    assert r["ids"] == [] and r["already_coming"] == 2 and len(dt.batches) == 1
    assert db.one("SELECT COUNT(*) n FROM downtify_imports")["n"] == 2


@pytest.mark.skipif(not __import__("conftest").find_ffmpeg(), reason="ffmpeg is needed")
def test_a_download_that_arrived_another_way_meanwhile_is_not_imported_twice(app, admin_client, db, tmp_path):
    gs = app.extensions["gs"]
    _upload(admin_client, _mp3(tmp_path / "x.mp3", "Bilvashtakam", "S. P. Balasubrahmanyam", 500), "x.mp3")
    gs.jobs.run_all()
    have = db.one("SELECT id, duration_ms FROM tracks WHERE title='Bilvashtakam'")
    dt = FakeDT()
    _fake_addons(gs, dt=dt)
    s = spotify_song("Bilvashtakam", ["S. P. Balasubrahmanyam"], sid="s9", duration=have["duration_ms"] / 1000)
    t = time.time()
    iid = db.x("INSERT INTO downtify_imports(job_key,song,title,status,created_at,updated_at) VALUES (?,?,?,?,?,?)",
               ("s9", json.dumps(s), "Bilvashtakam", "downloading", t, t)).lastrowid
    f = downtify.downloads_dir(gs.cfg) / "b.mp3"
    f.parent.mkdir(parents=True, exist_ok=True)
    f.write_bytes(b"x")
    dt.jobs = [{"song": s, "status": "done", "filename": "b.mp3"}]
    downtify.watch_once(gs, dt)
    row = db.one("SELECT * FROM downtify_imports WHERE id=?", (iid,))
    assert row["status"] == "done" and row["track_id"] == have["id"] and row["message"] == downtify.ALREADY_HERE
    assert not f.exists()
