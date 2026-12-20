"""Songs 1.6 server parts: Wrapped stays locked until an admin opens a year, one version for everything, song radio,
and covers that browsers and the app keep."""
from __future__ import annotations

import datetime

import core


def _year():
    return datetime.datetime.now(datetime.timezone.utc).year


def test_wrapped_is_locked_until_an_admin_opens_the_year(app, seeded, user_client, admin_client):
    user_client.post("/api/history", json={"track_id": seeded.a, "ms_played": 60000})
    r = user_client.get("/api/wrapped")
    assert r.status_code == 403 and r.get_json()["error"] == "wrapped_locked"
    assert user_client.get("/api/auth/config").get_json()["wrapped_years"] == []
    # an admin can look first, but only by asking for a preview; a listener's preview ask changes nothing
    assert admin_client.get("/api/wrapped").status_code == 403
    assert admin_client.get("/api/wrapped?preview=1").status_code == 200
    assert user_client.get("/api/wrapped?preview=1").status_code == 403

    r = admin_client.put("/api/admin/settings", json={"wrapped_years": [_year()]})
    assert r.status_code == 200 and r.get_json()["wrapped_years"] == [_year()]
    assert user_client.get("/api/auth/config").get_json()["wrapped_years"] == [_year()]
    w = user_client.get("/api/wrapped").get_json()
    assert w["year"] == _year() and w["plays"] == 1 and w["years"] == [_year()]
    assert w["top_song_ids"] == [seeded.a] and w["top_albums"][0]["title"] == "First Light"
    assert user_client.get(f"/api/wrapped?year={_year() - 1}").status_code == 403

    # locked again
    admin_client.put("/api/admin/settings", json={"wrapped_years": []})
    assert user_client.get("/api/wrapped").status_code == 403
    assert admin_client.put("/api/admin/settings", json={"wrapped_years": ["2026"]}).status_code == 422
    assert admin_client.put("/api/admin/settings", json={"wrapped_years": [1900]}).status_code == 422


def test_one_version_everywhere(app, client, admin_client):
    v = client.get("/api/version").get_json()
    assert v["version"] == core.VERSION == core.RELEASE["version"]
    assert v["whats_new"] and v["date"]
    assert client.get("/api/health").get_json()["version"] == core.VERSION
    assert admin_client.get("/api/admin/dashboard").get_json()["version"] == core.VERSION
    import json
    pkg = json.loads((core.ROOT / "package.json").read_text())
    assert pkg["version"] == core.VERSION


def test_song_radio_starts_with_the_song_then_similar_ones(app, seeded, user_client):
    r = user_client.get(f"/api/tracks/{seeded.a}/radio")
    assert r.status_code == 200
    d = r.get_json()
    ids = [t["id"] for t in d["items"]]
    assert ids[0] == seeded.a and d["name"].endswith("radio")
    assert ids[1] == seeded.b                      # same artist, album, genre and decade
    assert seeded.draft not in ids and seeded.trashed not in ids and len(ids) == len(set(ids))
    assert user_client.get(f"/api/tracks/{seeded.draft}/radio").status_code == 404


def test_covers_are_kept_for_good(app, seeded, user_client):
    d = app.extensions["gs"].db
    t = user_client.get(f"/api/tracks/{seeded.a}").get_json()
    if not t.get("cover_id"):
        import pytest
        pytest.skip("the test library has no cover art")
    r = user_client.get(f"/api/covers/{t['cover_id']}?size=300")
    assert r.status_code == 200 and "immutable" in r.headers["Cache-Control"]


def test_collaborative_playlist(app, seeded):
    from conftest import new_client
    owner = new_client(app, "owner@example.com")
    friend = new_client(app, "friend@example.com")
    stranger = new_client(app, "stranger@example.com")
    pid = owner.post("/api/playlists", json={"name": "Road trip", "track_ids": [seeded.a]}).get_json()["id"]
    # private and not collaborative: others can't see or change it
    assert friend.get(f"/api/playlists/{pid}").status_code == 404
    assert friend.post(f"/api/playlists/{pid}/tracks", json={"track_ids": [seeded.b]}).status_code == 404
    assert owner.post(f"/api/playlists/{pid}/invite").status_code == 409

    p = owner.patch(f"/api/playlists/{pid}", json={"collaborative": True}).get_json()
    code = p["invite_code"]
    assert p["collaborative"] and code and p["member_count"] == 0
    assert friend.post("/api/playlists/join", json={"code": "NOPE"}).status_code == 404
    pv = friend.get(f"/api/playlists/invite/{code}").get_json()
    assert pv["name"] == "Road trip" and pv["joined"] is False and pv["track_count"] == 1
    assert friend.get("/api/playlists/invite/NOPE").status_code == 404
    j = friend.post("/api/playlists/join", json={"code": code.lower()}).get_json()
    assert j["member"] and not j["mine"] and j["can_edit_songs"] and j["owner_name"]
    assert pid in [x["id"] for x in friend.get("/api/playlists").get_json()]
    assert friend.get(f"/api/playlists/invite/{code}").get_json()["joined"] is True

    # the friend adds, moves and removes songs; renaming, sharing and deleting stay the owner's
    assert friend.post(f"/api/playlists/{pid}/tracks", json={"track_ids": [seeded.b, seeded.c]}).status_code == 201
    tracks = owner.get(f"/api/playlists/{pid}").get_json()["tracks"]
    assert [t["id"] for t in tracks] == [seeded.a, seeded.b, seeded.c]
    assert friend.patch(f"/api/playlists/{pid}/tracks/{tracks[2]['entry_id']}", json={"to_index": 0}).status_code == 200
    assert friend.delete(f"/api/playlists/{pid}/tracks/{tracks[0]['entry_id']}").status_code == 200
    assert friend.patch(f"/api/playlists/{pid}", json={"name": "Mine now"}).status_code == 404
    assert friend.delete(f"/api/playlists/{pid}").status_code == 404
    assert stranger.post(f"/api/playlists/{pid}/tracks", json={"track_ids": [seeded.a]}).status_code == 404

    # a new link stops the old one; turning collaboration off shuts members out; leaving works
    new = owner.post(f"/api/playlists/{pid}/invite").get_json()["invite_code"]
    assert new != code and stranger.post("/api/playlists/join", json={"code": code}).status_code == 404
    owner.patch(f"/api/playlists/{pid}", json={"collaborative": False})
    assert friend.get(f"/api/playlists/{pid}").status_code == 404
    owner.patch(f"/api/playlists/{pid}", json={"collaborative": True})
    assert friend.get(f"/api/playlists/{pid}").status_code == 200
    assert friend.post(f"/api/playlists/{pid}/leave").status_code == 200
    assert friend.get(f"/api/playlists/{pid}").status_code == 404
