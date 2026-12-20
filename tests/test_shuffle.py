"""Shuffle modes (shuffle.py): no repeats, artists spread out, the playing song kept, the list's order back when off."""
import random

import shuffle
from conftest import add_user, new_client, seed_track


def _items(ids):
    return shuffle.number([{"qid": i, "track_id": t, "source": "context"} for i, t in enumerate(ids)])


def test_spread_keeps_an_artist_apart():
    rnd = random.Random(3)
    items = [("a", i) for i in range(5)] + [("b", i) for i in range(5)] + [("c", i) for i in range(5)]
    for _ in range(20):
        out = shuffle.spread(items, lambda it: it[0], rnd)
        assert sorted(out) == sorted(items)
        runs = sum(1 for x, y in zip(out, out[1:]) if x[0] == y[0])
        assert runs <= 2


def _device(c):
    return c.post("/api/devices/register", json={"name": "Phone", "type": "phone"}).get_json()["device_id"]


def _cmd(c, dev, name, **a):
    r = c.post("/api/player/command", json={"device_id": dev, "cmd": name, **a})
    assert r.status_code == 200, r.get_json()
    return r.get_json()


def test_modes_on_the_player(app):
    add_user(app, "shuf@example.com")
    c = new_client(app, "shuf@example.com")
    ids = [seed_track(app, f"S{i}", f"Artist {i % 4}", f"Album {i % 6}") for i in range(16)]
    dev = _device(c)
    s = _cmd(c, dev, "play", track_ids=ids, index=5)
    assert s["shuffle_mode"] == "off" and s["track"]["id"] == ids[5]
    # on: the playing song stays, nothing repeats, every song is still there
    s = _cmd(c, dev, "shuffle", mode="on")
    q = [x["track"]["id"] for x in s["queue"]]
    assert s["shuffle_mode"] == "on" and s["shuffle"] is True
    assert s["track"]["id"] == ids[5] and sorted(q) == sorted(ids) and len(set(q)) == len(q)
    # off: the list's own order again from the playing song
    s = _cmd(c, dev, "shuffle", mode="off")
    q = [x["track"]["id"] for x in s["queue"]]
    i = q.index(ids[5])
    assert q[i + 1:i + 11] == ids[6:16]
    # smart: suggestions mixed in and marked; turning it off removes them
    for k in range(10):
        seed_track(app, f"Extra {k}", "Artist 1", "Album X")
    s = _cmd(c, dev, "shuffle", mode="smart")
    assert s["shuffle_mode"] == "smart"
    smart = [x for x in s["queue"] if x["source"] == "smart"]
    assert smart and all(x["track"]["id"] not in ids for x in smart)
    s = _cmd(c, dev, "shuffle", mode="off")
    assert not [x for x in s["queue"] if x["source"] == "smart"]
    # older apps send true/false
    assert _cmd(c, dev, "shuffle", value=True)["shuffle_mode"] == "on"
    assert _cmd(c, dev, "shuffle", value=False)["shuffle_mode"] == "off"


def test_clear_queue_keeps_the_list(app):
    add_user(app, "clr@example.com")
    c = new_client(app, "clr@example.com")
    ids = [seed_track(app, f"C{i}", "Band", "Al") for i in range(5)]
    dev = _device(c)
    _cmd(c, dev, "play", track_ids=ids[:3], index=0)
    _cmd(c, dev, "queue_add", track_ids=ids[3:])
    s = _cmd(c, dev, "queue_clear", added_only=True)
    assert [x["track"]["id"] for x in s["queue"]] == ids[:3]
