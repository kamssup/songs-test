"""Saving song files: single song, album / playlist / liked ZIPs, the admin switch and visibility rules."""
import io
import zipfile

H = {"X-Request": "GaiaSongs"}


def album_id(app, tid):
    return app.extensions["gs"].db.one("SELECT album_id FROM tracks WHERE id=?", (tid,))["album_id"]


def test_single_song_is_an_attachment_named_after_artist_and_title(app, seeded, user_client):
    r = user_client.get(f"/api/tracks/{seeded.a}/download")
    assert r.status_code == 200
    cd = r.headers["Content-Disposition"]
    assert cd.startswith("attachment") and "Aurora Band - Alpha Dawn" in cd
    assert r.data[:3] in (b"ID3", b"\xff\xfb", b"\xff\xf3", b"\xff\xf2") or r.mimetype.startswith("audio/")
    assert "no-store" in r.headers["Cache-Control"]


def test_unicode_titles_survive_in_the_file_name(app, seeded, user_client):
    r = user_client.get(f"/api/tracks/{seeded.c}/download")
    assert r.status_code == 200
    assert "filename*=UTF-8''Zed%20Quartet%20-%20Caf%C3%A9%20Noir" in r.headers["Content-Disposition"]


def test_hidden_songs_cannot_be_saved(app, seeded, user_client, admin_client):
    assert user_client.get(f"/api/tracks/{seeded.draft}/download").status_code == 404
    assert user_client.get(f"/api/tracks/{seeded.trashed}/download").status_code == 404
    assert user_client.get("/api/tracks/999999/download").status_code == 404
    assert admin_client.get(f"/api/tracks/{seeded.draft}/download").status_code == 200


def test_needs_sign_in(app, seeded):
    assert app.test_client().get(f"/api/tracks/{seeded.a}/download").status_code == 401


def test_album_zip_is_numbered_in_album_order(app, seeded, user_client):
    r = user_client.get(f"/api/albums/{album_id(app, seeded.a)}/download.zip")
    assert r.status_code == 200 and r.mimetype == "application/zip"
    assert "First Light.zip" in r.headers["Content-Disposition"]
    names = zipfile.ZipFile(io.BytesIO(r.data)).namelist()
    assert names == ["01 - Aurora Band - Alpha Dawn.mp3", "02 - Aurora Band - Beta River.mp3"]
    assert all(i.compress_type == zipfile.ZIP_STORED for i in zipfile.ZipFile(io.BytesIO(r.data)).infolist())


def test_playlist_and_liked_zips(app, seeded, user_client):
    p = user_client.post("/api/playlists", json={"name": "Road / Trip"}, headers=H).get_json()
    pid = p.get("id") or p["playlist"]["id"]
    user_client.post(f"/api/playlists/{pid}/tracks", json={"track_ids": [seeded.c, seeded.a]}, headers=H)
    r = user_client.get(f"/api/playlists/{pid}/download.zip")
    assert r.status_code == 200
    assert zipfile.ZipFile(io.BytesIO(r.data)).namelist() == ["01 - Zed Quartet - Café Noir.mp3", "02 - Aurora Band - Alpha Dawn.mp3"]
    assert "Road _ Trip.zip" in r.headers["Content-Disposition"]
    assert user_client.get("/api/likes/download.zip").status_code == 404     # nothing liked yet
    user_client.post(f"/api/tracks/{seeded.b}/like", headers=H)
    r = user_client.get("/api/likes/download.zip")
    assert zipfile.ZipFile(io.BytesIO(r.data)).namelist() == ["Aurora Band - Beta River.mp3"]


def test_someone_elses_private_playlist_is_not_found(app, seeded, user_client, other_client):
    p = user_client.post("/api/playlists", json={"name": "Mine"}, headers=H).get_json()
    pid = p.get("id") or p["playlist"]["id"]
    user_client.post(f"/api/playlists/{pid}/tracks", json={"track_ids": [seeded.a]}, headers=H)
    assert other_client.get(f"/api/playlists/{pid}/download.zip").status_code == 404


def test_duplicate_names_in_a_zip_get_a_suffix(app, seeded, user_client, audio_file):
    from conftest import seed_track
    dup = seed_track(app, "Alpha Dawn", "Aurora Band", audio=audio_file)
    p = user_client.post("/api/playlists", json={"name": "Twice"}, headers=H).get_json()
    pid = p.get("id") or p["playlist"]["id"]
    user_client.post(f"/api/playlists/{pid}/tracks", json={"track_ids": [seeded.a, dup]}, headers=H)
    names = zipfile.ZipFile(io.BytesIO(user_client.get(f"/api/playlists/{pid}/download.zip").data)).namelist()
    assert len(set(names)) == 2


def test_admin_can_turn_saving_off_for_listeners(app, seeded, user_client, admin_client):
    assert user_client.get("/api/auth/config").get_json()["downloads"] is True
    r = admin_client.put("/api/admin/settings", json={"allow_downloads": False}, headers=H)
    assert r.status_code == 200
    assert user_client.get("/api/auth/config").get_json()["downloads"] is False
    r = user_client.get(f"/api/tracks/{seeded.a}/download")
    assert r.status_code == 403 and r.get_json()["error"] == "downloads_disabled"
    assert user_client.get(f"/api/albums/{album_id(app, seeded.a)}/download.zip").status_code == 403
    assert admin_client.get(f"/api/tracks/{seeded.a}/download").status_code == 200    # admins always can
    assert user_client.get(f"/api/tracks/{seeded.a}/stream").status_code == 200       # listening is unaffected
    assert admin_client.put("/api/admin/settings", json={"allow_downloads": "yes"}, headers=H).status_code == 422


def test_zip_temp_files_are_not_left_behind(app, seeded, user_client):
    user_client.get(f"/api/albums/{album_id(app, seeded.a)}/download.zip")
    cache = app.extensions["gs"].cfg.data / "cache"
    assert not list(cache.glob("zip-*"))
