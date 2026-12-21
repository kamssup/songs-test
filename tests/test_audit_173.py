"""Fixes for the findings of the outside audit of 1.7.3 (server side)."""
from conftest import new_client, seed_track


def _dev(c):
    return c.post("/api/devices/register", json={"name": "Phone", "type": "phone"}).get_json()["device_id"]


def _cmd(c, dev, name, **a):
    r = c.post("/api/player/command", json={"device_id": dev, "cmd": name, **a})
    assert r.status_code == 200, r.get_json()
    return r.get_json()


def test_a_late_heartbeat_about_the_last_song_never_moves_the_new_one(app):
    c = new_client(app, "beat@example.com")
    a, b = seed_track(app, "A", "X", duration_ms=200_000), seed_track(app, "B", "Y", duration_ms=200_000)
    dev = _dev(c)
    s = _cmd(c, dev, "play", track_ids=[a, b], index=0)
    first = s["queue"][0]["qid"]
    _cmd(c, dev, "next")
    # the heartbeat sent at 90 s into A arrives after the skip
    r = c.post(f"/api/devices/{dev}/heartbeat", json={"position_ms": 90_000, "playing": True, "track_id": a, "qid": first})
    assert r.status_code == 200
    s = c.get("/api/player/state").get_json()
    assert s["track"]["id"] == b and s["position_ms"] < 5000
    # one about the song playing now still counts
    r = c.post(f"/api/devices/{dev}/heartbeat", json={"position_ms": 30_000, "playing": True, "track_id": b, "qid": s["queue"][1]["qid"]})
    s = c.get("/api/player/state").get_json()
    assert 29_000 <= s["position_ms"] < 35_000


def test_coming_back_online_keeps_added_songs_order_repeat_and_shuffle(app):
    c = new_client(app, "back@example.com")
    ids = [seed_track(app, f"T{i}", f"Artist {i}", duration_ms=200_000) for i in range(1, 5)]
    dev = _dev(c)
    # offline the queue became 1, 4 (added), 3, 2 with shuffle on and repeat all
    s = _cmd(c, dev, "play", target_device_id=dev, keep_order=True, track_ids=[ids[0], ids[3], ids[2], ids[1]],
             sources=["context", "queue", "context", "context"], orders=[0, None, 2, 1], index=0, position_ms=1000,
             repeat="all", shuffle_mode="on")
    assert [e["track"]["id"] for e in s["queue"]] == [ids[0], ids[3], ids[2], ids[1]]
    assert s["repeat"] == "all" and s["shuffle_mode"] == "on"
    # Clear queue takes only the added song
    s = _cmd(c, dev, "queue_clear", added_only=True)
    assert [e["track"]["id"] for e in s["queue"]] == [ids[0], ids[2], ids[1]]
    # shuffle off puts the list back in its own order
    s = _cmd(c, dev, "shuffle", mode="off")
    assert [e["track"]["id"] for e in s["queue"]] == [ids[0], ids[1], ids[2]]
