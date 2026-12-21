"""Fixes for the findings of the outside audit of 1.7.2 (server side)."""
import pytest

import core
import streamcopy


def test_a_cut_short_streaming_copy_is_never_served(app, seeded, user_client):
    gs = app.extensions["gs"]
    if not gs.cfg.ffmpeg:
        pytest.skip("no ffmpeg")
    while streamcopy.run_once(gs) is not None:
        pass
    high = gs.db.one("SELECT path FROM track_files WHERE track_id=? AND kind='stream' AND tier='high'", (seeded.b,))
    p = core.data_path(gs.cfg, high["path"])
    p.write_bytes(p.read_bytes()[:8])   # a full disk or a bad copy left eight bytes
    r = user_client.get(f"/api/tracks/{seeded.b}/stream?quality=high&format=opus")
    assert r.status_code == 200
    assert r.headers.get("X-Songs-Copy") != "stream-high"
    assert len(r.data) > 8
    # it is made again on the next round
    assert streamcopy.run_once(gs) == seeded.b
    r = user_client.get(f"/api/tracks/{seeded.b}/stream?quality=high&format=opus")
    assert r.headers["X-Songs-Copy"] == "stream-high" and len(r.data) > 8


from conftest import new_client, seed_track


def _dev(c):
    return c.post("/api/devices/register", json={"name": "Phone", "type": "phone"}).get_json()["device_id"]


def _cmd(c, dev, name, **a):
    r = c.post("/api/player/command", json={"device_id": dev, "cmd": name, **a})
    assert r.status_code == 200, r.get_json()
    return r.get_json()


def test_a_late_report_about_the_first_play_of_a_song_queued_twice_is_ignored(app):
    c = new_client(app, "twice@example.com")
    a, b = seed_track(app, "A", "X", duration_ms=200_000), seed_track(app, "B", "Y", duration_ms=200_000)
    dev = _dev(c)
    s = _cmd(c, dev, "play", track_ids=[a, a, b], index=0)
    first = s["queue"][0]["qid"]
    s = _cmd(c, dev, "next")
    assert s["queue_index"] == 1 and s["track"]["id"] == a
    # the first play's 90 s report arrives late: it names the first entry, so it changes nothing
    s = _cmd(c, dev, "report", track_id=a, qid=first, position_ms=90_000, is_playing=True)
    assert s["position_ms"] < 5000


def test_repeat_all_with_shuffle_starts_a_new_shuffled_round_when_the_device_wraps(app):
    import shuffle
    c = new_client(app, "round@example.com")
    ids = [seed_track(app, f"R{i}", f"Artist {i}", duration_ms=200_000) for i in range(8)]
    dev = _dev(c)
    _cmd(c, dev, "play", track_ids=ids, index=0)
    _cmd(c, dev, "shuffle", mode="on")
    s = _cmd(c, dev, "repeat", value="all")
    order = [e["qid"] for e in s["queue"]]
    for _ in range(len(ids) - 1):
        s = _cmd(c, dev, "next")
    last = s["queue"][-1]
    # the device ends the last song and moves on to the entry it preloaded: the first one of the old round
    seen = set()
    for _ in range(6):
        s2 = _cmd(c, dev, "report", track_id=last["track"]["id"], qid=last["qid"], ended=True, next_qid=order[0])
        seen.add(tuple(e["qid"] for e in s2["queue"]))
        assert s2["queue_index"] == 0 and s2["queue"][0]["qid"] == order[0]   # the device and the server agree
        # back to the end of the round for the next try
        for _ in range(len(ids) - 1):
            s2 = _cmd(c, dev, "next")
        last = s2["queue"][-1]
        order = [e["qid"] for e in s2["queue"]]
    assert len(seen) > 1   # each round is shuffled again
