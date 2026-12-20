"""Live sync of likes, playlists and settings to every device of a listener (the "library" realtime event)."""
from __future__ import annotations

import pytest

import library_sync
from conftest import add_user, new_client, seed_track


def drain(sub):
    out = []
    while not sub.q.empty():
        out.append(sub.q.get_nowait())
    return [d for e, d in out if e == "library"]


@pytest.fixture()
def two(app):
    uid = add_user(app, "user@example.com")
    c = new_client(app, "user@example.com")
    hub = app.extensions["gs"].hub
    phone, site = hub.subscribe(uid, "phone"), hub.subscribe(uid, "site")
    yield app, c, uid, hub, phone, site
    hub.unsubscribe(phone)
    hub.unsubscribe(site)


def test_a_like_reaches_every_device_with_the_song_and_state(two):
    app, c, uid, hub, phone, site = two
    tid = seed_track(app, "Aurora Drift", "Nova")
    assert c.post(f"/api/tracks/{tid}/like", headers={"X-Device-Id": "site"}).status_code == 200
    for sub in (phone, site):
        evs = drain(sub)
        assert len(evs) == 1
        assert evs[0]["kind"] == "likes" and evs[0]["track_id"] == tid and evs[0]["liked"] is True
        assert evs[0]["device_id"] == "site"
    c.delete(f"/api/tracks/{tid}/like")
    ev = drain(phone)[0]
    assert ev["liked"] is False and "device_id" not in ev


def test_playlist_and_settings_changes_send_events(two):
    app, c, uid, hub, phone, site = two
    pid = c.post("/api/playlists", json={"name": "Road"}).get_json()["id"]
    assert [e["kind"] for e in drain(phone)] == ["playlists"]
    c.patch(f"/api/playlists/{pid}", json={"name": "Road trip"})
    c.put("/api/settings", json={"crossfade": 4})
    c.patch("/api/me", json={"display_name": "Uma"})
    assert [e["kind"] for e in drain(phone)] == ["playlists", "settings", "profile"]


def test_reads_and_failures_send_nothing(two):
    app, c, uid, hub, phone, site = two
    c.get("/api/playlists")
    c.get("/api/settings")
    c.post("/api/tracks/999999/like")          # 404
    c.put("/api/settings", json=[1])            # 422
    assert drain(phone) == []


def test_other_listeners_do_not_get_my_library_events(two):
    app, c, uid, hub, phone, site = two
    other = hub.subscribe(add_user(app, "other@example.com"), "x")
    c.post("/api/playlists", json={"name": "Mine"})
    assert drain(other) == []
    hub.unsubscribe(other)


def test_catalog_changes_go_to_everyone():
    assert library_sync.event_for("POST", "/api/admin/tracks/5/publish") == ("catalog", {})
    assert library_sync.event_for("PATCH", "/api/v1/tracks/5") == ("catalog", {})
    assert library_sync.event_for("GET", "/api/admin/tracks") is None
    assert library_sync.event_for("POST", "/api/me/password") is None


def test_settings_merge_so_site_and_app_keep_each_others_keys(app):
    add_user(app, "user@example.com")
    c = new_client(app, "user@example.com")
    c.put("/api/settings", json={"theme": "dark", "crossfade": 3})       # website
    c.put("/api/settings", json={"app.wifiQuality": "high"})             # app
    assert c.get("/api/settings").get_json() == {"theme": "dark", "crossfade": 3, "app.wifiQuality": "high"}
    c.put("/api/settings", json={"crossfade": None})
    assert "crossfade" not in c.get("/api/settings").get_json()
