"""Regression tests for the Dec 18 bug sweep: the song you tap is the song that plays, shuffle buttons,
device types, data import with broken rules."""
import io
import json

from conftest import add_user, new_client, seed_track


def reg(c, name="Web", typ="computer"):
    r = c.post("/api/devices/register", json={"name": name, "type": typ})
    assert r.status_code == 200
    return r.get_json()["device_id"]


def play(c, dev, **a):
    r = c.post("/api/player/command", json={"device_id": dev, "cmd": "play", **a})
    assert r.status_code == 200, r.get_json()
    return r.get_json()


def test_web_app_device_types_are_kept(app):
    add_user(app, "u@example.com")
    c = new_client(app, "u@example.com")
    for typ in ("phone", "tablet", "computer", "mobile"):
        reg(c, typ.title(), typ)
    assert {d["type"] for d in c.get("/api/devices").get_json()} == {"phone", "tablet", "computer", "mobile"}


def test_album_without_track_numbers_plays_the_tapped_song(app):
    add_user(app, "u@example.com")
    c = new_client(app, "u@example.com")
    # inserted in reverse title order, no track numbers: the page sorts by title, the queue must too
    ids = [seed_track(app, t, "Band", album="Loose") for t in ("Zebra", "Mango", "Apple")]
    page = c.get("/api/albums/" + str(c.get(f"/api/tracks/{ids[0]}").get_json()["album"]["id"])).get_json()
    order = [t["id"] for t in page["discs"][0]["tracks"]]
    assert order == ids[::-1]
    dev = reg(c)
    for i, tid in enumerate(order):
        st = play(c, dev, context={"type": "album", "id": page["album"]["id"]}, index=i)
        assert st["track"]["id"] == tid


def test_random_smart_playlist_order_matches_the_queue(app):
    add_user(app, "u@example.com")
    c = new_client(app, "u@example.com")
    for i in range(30):
        seed_track(app, f"Song {i:02d}", "Band", genres=["Jazz"])
    p = c.post("/api/playlists", json={"name": "Jazz", "rules": {"conditions": [{"field": "genre", "op": "is", "value": "Jazz"}],
                                                                "sort": "random", "limit": 20}}).get_json()
    page = [t["id"] for t in c.get(f"/api/playlists/{p['id']}").get_json()["tracks"]]
    assert page == [t["id"] for t in c.get(f"/api/playlists/{p['id']}").get_json()["tracks"]]   # stable between loads
    assert len(page) == 20
    dev = reg(c)
    st = play(c, dev, context={"type": "playlist", "id": p["id"]}, index=7)
    assert st["track"]["id"] == page[7]
    assert [e["track"]["id"] for e in st["queue"]] == page


def test_shuffle_play_turns_shuffle_on_and_keeps_every_song(app):
    add_user(app, "u@example.com")
    c = new_client(app, "u@example.com")
    ids = [seed_track(app, f"S{i:02d}", "Band") for i in range(40)]
    dev = reg(c)
    firsts = set()
    for _ in range(12):
        st = play(c, dev, context={"type": "library", "id": "all"}, shuffle=True)
        assert st["shuffle"] is True and st["queue_index"] == 0
        assert sorted(e["track"]["id"] for e in st["queue"]) == sorted(ids)
        firsts.add(st["track"]["id"])
    assert len(firsts) > 1   # not always the first song A to Z
    # a chosen song still starts first
    st = play(c, dev, track_ids=ids, index=5, shuffle=True)
    assert st["track"]["id"] == ids[5]


def test_keep_order_play_does_not_reshuffle(app):
    add_user(app, "u@example.com")
    c = new_client(app, "u@example.com")
    ids = [seed_track(app, f"S{i:02d}", "Band") for i in range(20)]
    dev = reg(c)
    c.post("/api/player/command", json={"device_id": dev, "cmd": "shuffle", "value": True})
    mine = ids[::-1]
    st = play(c, dev, track_ids=mine, index=3, keep_order=True)
    assert [e["track"]["id"] for e in st["queue"]] == mine and st["track"]["id"] == mine[3]


def test_import_skips_broken_smart_rules_and_playlists_still_load(app):
    add_user(app, "u@example.com")
    c = new_client(app, "u@example.com")
    data = {"format": "gaia-songs-export", "version": 1, "playlists": [
        {"name": "Broken", "rules": {"conditions": [{"field": "nonsense"}]}},
        {"name": "Good", "rules": {"conditions": [], "sort": "title"}},
        {"name": "Manual", "tracks": []},
    ]}
    r = c.post("/api/me/import", data={"file": (io.BytesIO(json.dumps(data).encode()), "x.json")}, content_type="multipart/form-data")
    assert r.status_code == 200, r.get_json()
    assert r.get_json()["playlists"] == 2
    lst = c.get("/api/playlists")
    assert lst.status_code == 200
    assert sorted(p["name"] for p in lst.get_json()) == ["Good", "Manual"]
