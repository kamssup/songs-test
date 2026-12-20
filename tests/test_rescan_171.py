"""Fixes for the findings of the outside rescan of 1.7.0."""
from conftest import add_user, new_client, seed_track


def _zip_playlist(app, audio_file, email):
    add_user(app, email, role="admin")
    c = new_client(app, email)
    t1 = seed_track(app, "Uno", "Band", "Al", audio=audio_file)
    pid = c.post("/api/playlists", json={"name": "mix", "track_ids": [t1]}).get_json()["id"]
    return c, f"/api/playlists/{pid}/download.zip"


def test_zip_head_does_not_block_the_next_save(app, audio_file):
    c, url = _zip_playlist(app, audio_file, "head@example.com")
    r = c.head(url)
    assert r.status_code == 200
    r.close()
    for _ in range(2):
        r = c.get(url)
        assert r.status_code == 200
        r.get_data()
        r.close()


def test_zip_closed_before_sending_frees_the_slot(app, audio_file):
    c, url = _zip_playlist(app, audio_file, "early@example.com")
    r = c.get(url)
    assert r.status_code == 200
    r.close()                      # the listener went away before any byte was read
    r = c.get(url)
    assert r.status_code == 200
    r.get_data()


def test_import_id_from_another_server_is_checked_against_album_and_length(app):
    add_user(app, "idc@example.com")
    c = new_client(app, "idc@example.com")
    studio = seed_track(app, "Echo", "Band", "Studio", duration_ms=200_000)
    live = seed_track(app, "Echo", "Band", "Live", duration_ms=90_000)
    data = {"format": "gaia-songs-export", "version": 1, "likes": [], "playlists": [{"name": "From elsewhere", "tracks": [
        # on the other server this live recording had the id that is the studio one here
        {"id": studio, "title": "Echo", "artist": "Band", "album": "Live", "duration_ms": 90_000},
    ]}]}
    res = c.post("/api/me/import", json=data).get_json()
    assert res["playlist_tracks"] == 1
    pls = c.get("/api/playlists").get_json()
    items = pls.get("items", pls) if isinstance(pls, dict) else pls
    pid = next(p["id"] for p in items if p["name"] == "From elsewhere")
    assert [t["id"] for t in c.get(f"/api/playlists/{pid}").get_json()["tracks"]] == [live]


def test_import_same_server_restore_still_uses_the_id(app):
    add_user(app, "ids@example.com")
    c = new_client(app, "ids@example.com")
    a = seed_track(app, "Echo", "Band", "Studio", duration_ms=200_000)
    seed_track(app, "Echo", "Band", "Studio", duration_ms=200_000)   # a duplicate copy
    data = {"format": "gaia-songs-export", "version": 1, "likes": [], "playlists": [{"name": "Same", "tracks": [
        {"id": a, "title": "Echo", "artist": "Band", "album": "Studio", "duration_ms": 200_400}]}]}
    c.post("/api/me/import", json=data)
    pls = c.get("/api/playlists").get_json()
    items = pls.get("items", pls) if isinstance(pls, dict) else pls
    pid = next(p["id"] for p in items if p["name"] == "Same")
    assert [t["id"] for t in c.get(f"/api/playlists/{pid}").get_json()["tracks"]] == [a]


def test_a_lost_streaming_copy_is_made_again(app, seeded, user_client):
    import pytest
    import core
    import streamcopy
    gs = app.extensions["gs"]
    if not gs.cfg.ffmpeg:
        pytest.skip("no ffmpeg")
    while streamcopy.run_once(gs) is not None:
        pass
    high = gs.db.one("SELECT path FROM track_files WHERE track_id=? AND kind='stream' AND tier='high'", (seeded.b,))
    core.data_path(gs.cfg, high["path"]).unlink()
    # asking for it notices it's gone and queues it, and the next round makes it again
    r = user_client.get(f"/api/tracks/{seeded.b}/stream?quality=high&format=opus")
    assert r.status_code == 200
    assert streamcopy.run_once(gs) == seeded.b
    r = user_client.get(f"/api/tracks/{seeded.b}/stream?quality=high&format=opus")
    assert r.headers["X-Songs-Copy"] == "stream-high"
    # and the daily check finds copies lost while nobody asked for them
    core.data_path(gs.cfg, high["path"]).unlink()
    assert streamcopy.check_files(gs) == 1
    assert streamcopy.run_once(gs) == seeded.b
    assert core.data_path(gs.cfg, high["path"]).is_file()
