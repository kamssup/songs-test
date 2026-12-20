"""Songs 1.7 server parts: small Opus streaming copies made in the background, and a seek counter so a playing
device can tell a real seek from the server's estimate of where it is."""
from __future__ import annotations

import pytest

import streamcopy


def _gs(app):
    return app.extensions["gs"]


def test_streaming_copies_are_made_and_served(app, seeded, user_client):
    gs = _gs(app)
    if not gs.cfg.ffmpeg:
        pytest.skip("no ffmpeg")
    # before a copy exists the uploaded file is sent, and the song is queued to be made first
    r = user_client.get(f"/api/tracks/{seeded.b}/stream?quality=high&format=opus")
    assert r.status_code == 200 and r.headers["X-Songs-Copy"] == "main"
    assert gs.db.one("SELECT 1 FROM stream_queue WHERE track_id=?", (seeded.b,))
    assert streamcopy.next_track(gs.db) == seeded.b
    assert streamcopy.run_once(gs) == seeded.b
    r = user_client.get(f"/api/tracks/{seeded.b}/stream?quality=high&format=opus")
    assert r.headers["X-Songs-Copy"] == "stream-high" and r.mimetype == "audio/ogg" and r.data[:4] == b"OggS"
    assert user_client.get(f"/api/tracks/{seeded.b}/stream?quality=low&format=opus").headers["X-Songs-Copy"] == "stream-low"
    assert user_client.get(f"/api/tracks/{seeded.b}/stream?quality=normal&format=opus").headers["X-Songs-Copy"] == "stream-high"
    # browsers that don't ask for Opus, and "original", still get the uploaded file
    assert user_client.get(f"/api/tracks/{seeded.b}/stream?quality=high").headers["X-Songs-Copy"] == "main"
    assert user_client.get(f"/api/tracks/{seeded.b}/stream?quality=original&format=opus").headers["X-Songs-Copy"] in ("main", "original")
    assert gs.db.one("SELECT 1 FROM stream_queue WHERE track_id=?", (seeded.b,)) is None
    # the rest follow, and then there is nothing left to do
    while streamcopy.run_once(gs) is not None:
        pass
    st = streamcopy.status(gs)
    assert st["done"] == st["total"] and st["bytes"] > 0 and st["failed"] == 0
    assert user_client.get("/api/auth/config").get_json()["stream_formats"] == ["opus"]


def test_a_failed_copy_waits_a_week(app, seeded, monkeypatch):
    gs = _gs(app)
    monkeypatch.setattr(gs.cfg, "ffmpeg", gs.cfg.ffmpeg or "/bin/false")

    def boom(*a, **k):
        raise RuntimeError("broken file")
    monkeypatch.setattr(streamcopy, "encode", boom)
    first = streamcopy.run_once(gs)
    assert first is not None
    assert gs.db.one("SELECT error FROM stream_queue WHERE track_id=?", (first,))["error"] == "broken file"
    assert streamcopy.next_track(gs.db) != first


def test_streaming_copies_can_be_turned_off(app, seeded, admin_client, user_client):
    assert admin_client.put("/api/admin/settings", json={"stream_copies": False}).status_code == 200
    assert user_client.get("/api/auth/config").get_json()["stream_formats"] == []
    assert streamcopy.enabled(_gs(app)) is False
    s = admin_client.get("/api/admin/streams").get_json()
    assert s["enabled"] is False and s["total"] >= 3
    assert user_client.get("/api/admin/streams").status_code == 403


def test_seek_id_rises_on_seeks_but_not_on_progress_reports(app, seeded, user_client):
    dev = user_client.post("/api/devices/register", json={"name": "Phone", "type": "phone"}).get_json()["device_id"]

    def cmd(name, **a):
        r = user_client.post("/api/player/command", json={"device_id": dev, "cmd": name, **a})
        assert r.status_code == 200, r.get_json()
        return r.get_json()
    s0 = cmd("play", track_ids=[seeded.a, seeded.b], index=0)["seek_id"]
    s1 = cmd("report", track_id=seeded.a, position_ms=9000, is_playing=True)["seek_id"]
    assert s1 == s0
    s2 = cmd("seek", position_ms=20000)["seek_id"]
    assert s2 == s1 + 1
    s3 = cmd("next")["seek_id"]
    assert s3 > s2


def _png(w=400, h=200):
    import io
    from PIL import Image
    im = Image.new("RGB", (w, h), (255, 0, 0))
    for x in range(w // 2, w):
        for y in range(h):
            im.putpixel((x, y), (0, 0, 255))
    b = io.BytesIO()
    im.save(b, "PNG")
    return b.getvalue()


def test_profile_picture_upload_crop_remove_and_who_sees_it(app, seeded):
    import io
    from PIL import Image
    from conftest import new_client
    me = new_client(app, "pic@example.com")
    friend = new_client(app, "pal@example.com")
    stranger = new_client(app, "nobody@example.com")
    # the right half of the picture (blue), chosen with the crop box
    r = me.post("/api/me/avatar", data={"file": (io.BytesIO(_png()), "me.png"), "crop_x": "0.5", "crop_y": "0", "crop_size": "0.5"},
                content_type="multipart/form-data")
    assert r.status_code == 200
    aid = r.get_json()["user"]["avatar_id"]
    img = me.get(f"/api/covers/{aid}?size=96")
    assert img.status_code == 200
    px = Image.open(io.BytesIO(img.data)).convert("RGB").getpixel((48, 48))
    assert px[2] > 200 and px[0] < 60
    # others see it only when they share a Jam or a collaborative playlist with you
    assert friend.get(f"/api/covers/{aid}?size=96").status_code == 404
    pid = me.post("/api/playlists", json={"name": "Shared"}).get_json()["id"]
    code = me.patch(f"/api/playlists/{pid}", json={"collaborative": True}).get_json()["invite_code"]
    friend.post("/api/playlists/join", json={"code": code})
    assert friend.get(f"/api/covers/{aid}?size=96").status_code == 200
    assert stranger.get(f"/api/covers/{aid}?size=96").status_code == 404
    pl = friend.get(f"/api/playlists/{pid}").get_json()["playlist"]
    assert pl["owner_avatar_id"] == aid and pl["members"][0]["name"]
    # back to initials
    r = me.delete("/api/me/avatar")
    assert r.status_code == 200 and r.get_json()["user"]["avatar_id"] is None
    assert me.get(f"/api/covers/{aid}?size=96").status_code == 404
