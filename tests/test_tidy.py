"""Tidy song names on upload and for songs already in the library, and fill in missing details from MusicBrainz."""
import pytest

import tidy
import workers
from conftest import find_ffmpeg, make_audio, seed_track


@pytest.mark.parametrize("raw,want", [
    ("SEETI MAAR Full VideoSong", {"title": "Seeti Maar"}),
    ("Tesher - Jalebi Baby (Official Music Video)", {"title": "Jalebi Baby", "artists": ["Tesher"]}),
    ("Selfie Pulla Full Video Song | Kaththi | Vijay | Samantha", {"title": "Selfie Pulla", "album": "Kaththi"}),
    ("#AlaVaikunthapurramuloo - ButtaBomma Full Video Song (4K) | Allu Arjun", {"title": "ButtaBomma", "album": "AlaVaikunthapurramuloo"}),
    ('Butta Bomma (From "Ala Vaikunthapurramuloo")', {"title": "Butta Bomma", "album": "Ala Vaikunthapurramuloo"}),
    ("Taylor Swift - Blank Space (Official Music Video)", {"title": "Blank Space", "artists": ["Taylor Swift"]}),
    ("Don - Jalabulajangu Video Sivakarthikeyan | Anirudh", {"title": "Jalabulajangu", "artists": ["Don"]}),
    ("Shape of You [Official Video]", {"title": "Shape of You"}),
    ("Bohemian Rhapsody - Remastered 2011", {"title": "Bohemian Rhapsody"}),
    ("Video Killed the Radio Star", {"title": "Video Killed the Radio Star"}),
    ("Yesterday", {"title": "Yesterday"}),
])
def test_tidy_title(raw, want):
    got = tidy.tidy_title(raw, False, False)
    got.pop("artists_guess", None)
    assert got == want


def test_tags_and_uploader_choices_win():
    # the file's own artist is kept; a title that repeats it loses the prefix
    assert tidy.tidy_meta({"title": "Tesher - Jalebi Baby (Official Video)", "artists": ["Tesher"]}) == {"title": "Jalebi Baby", "artists": ["Tesher"]}
    # a different artist in the tags: only the extras go, the dash stays
    assert tidy.tidy_meta({"title": "Live - Lightning Crashes (HD)", "artists": ["Someone"]})["title"] == "Live - Lightning Crashes"
    # what the uploader typed is never changed
    assert tidy.tidy_meta({"title": "X (Official Video)"}, keep={"title"}) == {"title": "X (Official Video)"}
    assert tidy.tidy_meta({"title": "a", "artists": ["Anirudh Ravichander - Topic"]})["artists"] == ["Anirudh Ravichander"]


def _mb(recordings):
    return {"recordings": recordings}


def _rec(title, artist, album, rid="11111111-2222-3333-4444-555555555555", score=100, date="2019-12-24"):
    return {"score": score, "title": title, "artist-credit": [{"name": artist}],
            "releases": [{"id": rid, "title": album, "status": "Official", "date": date, "release-group": {"primary-type": "Album"}}]}


def test_lookup_only_takes_a_close_match():
    good = _mb([_rec("Jalebi Baby", "Tesher", "Jalebi Baby")])
    assert tidy.lookup("Jalebi Baby", ["Tesher"], http=lambda *a, **k: good) == {
        "artists": ["Tesher"], "album": "Jalebi Baby", "year": 2019, "release_id": "11111111-2222-3333-4444-555555555555"}
    assert tidy.lookup("Jalebi Baby", ["Tesher"], http=lambda *a, **k: _mb([_rec("Jalebi Baby", "Tesher", "X", score=60)])) is None
    assert tidy.lookup("Jalebi Baby", ["Tesher"], http=lambda *a, **k: _mb([_rec("Other Song", "Tesher", "X")])) is None
    assert tidy.lookup("Jalebi Baby", ["Tesher"], http=lambda *a, **k: _mb([_rec("Jalebi Baby", "Someone Else", "X")])) is None
    assert tidy.lookup("Jalebi Baby", ["Tesher"]) is None                      # offline: no error, nothing found


def _jpeg():
    import io
    from PIL import Image
    buf = io.BytesIO()
    Image.new("RGB", (500, 500), (30, 120, 90)).save(buf, "JPEG")
    return buf.getvalue()


def test_lookup_fills_only_empty_fields_and_moves_a_film_name_to_the_album(app, db):
    gs = app.extensions["gs"]
    tid = seed_track(app, "Jalabulajangu", "Don")
    db.x("UPDATE tracks SET album_id=NULL, cover_id=NULL, year=NULL WHERE id=?", (tid,))
    jpg = _jpeg()

    def http(url, timeout=10, binary=False):
        if "coverartarchive" in url:
            return jpg
        if "artist%3A" in url:                    # "Don" as the artist: no such song
            return _mb([])
        return _mb([_rec("Jalabulajangu", "Anirudh Ravichander", "Don")])
    res = workers.lookup_track(gs, tid, artists_guess=True, http=http)
    assert res["found"] and set(res["filled"]) == {"artists", "album", "year", "cover"}
    names = [r["name"] for r in db.q("SELECT a.name FROM track_artists ta JOIN artists a ON a.id=ta.artist_id WHERE ta.track_id=?", (tid,))]
    t = db.one("SELECT t.year, t.cover_id, al.title album, al.cover_id acov FROM tracks t JOIN albums al ON al.id=t.album_id WHERE t.id=?", (tid,))
    assert names == ["Anirudh Ravichander"] and t["album"] == "Don" and t["year"] == 2019
    assert t["cover_id"] and t["acov"] == t["cover_id"]
    # now complete: left alone, and nothing is asked
    calls = []
    assert workers.lookup_track(gs, tid, http=lambda *a, **k: calls.append(a)) == {"track_id": tid, "found": False, "skipped": "complete"}
    assert not calls


def test_admin_tidies_songs_already_in_the_library(admin_client, app, db):
    a = seed_track(app, "Tesher - Jalebi Baby (Official Music Video)", "Tesher")
    b = seed_track(app, "SEETI MAAR Full VideoSong", "Band")
    c = seed_track(app, "Yesterday", "Band")
    prev = admin_client.get("/api/admin/tidy-names").get_json()
    by = {r["id"]: r for r in prev["items"]}
    assert set(by) == {a, b} and c not in by
    assert by[a]["new"]["title"] == "Jalebi Baby" and by[b]["new"]["title"] == "Seeti Maar"
    # nothing changes until the admin applies it, and only for the songs picked
    assert db.one("SELECT title FROM tracks WHERE id=?", (b,))["title"] == "SEETI MAAR Full VideoSong"
    r = admin_client.post("/api/admin/tidy-names", json={"ids": [b], "lookup": False}).get_json()
    assert r == {"changed": 1, "lookups_queued": 0}
    assert db.one("SELECT title FROM tracks WHERE id=?", (b,))["title"] == "Seeti Maar"
    assert db.one("SELECT title FROM tracks WHERE id=?", (a,))["title"].startswith("Tesher - ")
    assert admin_client.post("/api/admin/tidy-names", json={"ids": []}).status_code == 422


def test_listeners_cannot_tidy(user_client):
    assert user_client.get("/api/admin/tidy-names").status_code in (401, 403)
    assert user_client.post("/api/admin/tidy-names", json={"ids": [1]}).status_code in (401, 403)


@pytest.mark.skipif(not find_ffmpeg(), reason="ffmpeg is needed to make the test file")
def test_upload_named_like_a_video_comes_out_tidy(admin_client, app, db, tmp_path):
    gs = app.extensions["gs"]
    gs.cfg.ffmpeg = gs.cfg.ffprobe = ""                # store as is, like the user's server
    src = make_audio(tmp_path / "x.mp3", seconds=2, fmt="mp3", freq=611)
    data = src.read_bytes()
    up = admin_client.post("/api/admin/uploads", json={"filename": "Tesher - Jalebi Baby (Official Music Video).mp3", "size": len(data)}).get_json()
    admin_client.put(f"/api/admin/uploads/{up['upload_id']}?offset=0", data=data, headers={"Content-Type": "application/octet-stream"})
    out = admin_client.post(f"/api/admin/uploads/{up['upload_id']}/complete",
                            json={"rights": {"basis": "own", "confirmed": True}, "rights_confirmed": True, "publish": True}).get_json()
    gs.jobs.run_all()
    t = db.one("SELECT title FROM tracks WHERE id=?", (out["track_id"],))
    names = [r["name"] for r in db.q("SELECT a.name FROM track_artists ta JOIN artists a ON a.id=ta.artist_id WHERE ta.track_id=?", (out["track_id"],))]
    assert t["title"] == "Jalebi Baby" and names == ["Tesher"]
    job = db.one("SELECT state FROM upload_jobs WHERE kind='lookup' AND track_id=?", (out["track_id"],))
    assert job and job["state"] == "done"                 # looked up after the upload; offline in tests, so nothing found


def test_lookups_wait_behind_uploads(app):
    gs = app.extensions["gs"]
    tid = seed_track(app, "Song", "Band")
    first = gs.jobs.enqueue("lookup", {}, track_id=tid)
    second = gs.jobs.enqueue("reconvert", {}, track_id=tid)
    gs.jobs.run_one()
    d = gs.db
    assert d.one("SELECT state FROM upload_jobs WHERE id=?", (second,))["state"] != "queued"
    assert d.one("SELECT state FROM upload_jobs WHERE id=?", (first,))["state"] == "queued"
