"""Fixes for findings 3-5 of the outside audit of 1.7.4 (server side)."""
import pytest

import core
import player_state as ps
from conftest import new_client, seed_track


class Clock:
    def __init__(self, t=1_800_000_000.0):
        self.t = t

    def __call__(self):
        return self.t

    def advance(self, s):
        self.t += s


@pytest.fixture()
def clock(monkeypatch):
    c = Clock()
    monkeypatch.setattr(core, "_clock", c)
    return c


def _dev(c):
    return c.post("/api/devices/register", json={"name": "Phone", "type": "phone"}).get_json()["device_id"]


def _cmd(c, dev, name, **a):
    r = c.post("/api/player/command", json={"device_id": dev, "cmd": name, **a})
    assert r.status_code == 200, r.get_json()
    return r.get_json()


def _beat(c, dev, **b):
    r = c.post(f"/api/devices/{dev}/heartbeat", json=b)
    assert r.status_code == 200, r.get_json()


def _state(c):
    return c.get("/api/player/state").get_json()


@pytest.fixture()
def playing(app, clock):
    c = new_client(app, "seek@example.com")
    assert c.put("/api/settings", json={"autoplay": False}).status_code == 200
    a, b = seed_track(app, "A", "X", duration_ms=200_000), seed_track(app, "B", "Y", duration_ms=200_000)
    dev = _dev(c)
    s = _cmd(c, dev, "play", track_ids=[a, b], index=0)
    return c, dev, a, s["queue"][0]["qid"], s


# ---------------------------------------------------------------- finding 3: a late heartbeat and a newer seek
def test_a_heartbeat_from_before_a_seek_never_rolls_the_position_back(playing, clock):
    c, dev, a, qid, s = playing
    before = s["control_id"]
    clock.advance(5)
    s = _cmd(c, dev, "seek", position_ms=60_000)
    assert s["control_id"] > before
    # the heartbeat recorded at 5 s, before the seek, arrives after it (same device, song and queue entry)
    _beat(c, dev, position_ms=5_000, playing=True, track_id=a, qid=qid, control_id=before)
    assert 60_000 <= _state(c)["position_ms"] < 61_000
    _cmd(c, dev, "report", position_ms=5_000, is_playing=True, track_id=a, qid=qid, control_id=before)
    assert 60_000 <= _state(c)["position_ms"] < 61_000
    # one made after the seek counts
    clock.advance(2)
    _beat(c, dev, position_ms=70_000, playing=True, track_id=a, qid=qid, control_id=s["control_id"])
    assert 70_000 <= _state(c)["position_ms"] < 71_000


def test_a_heartbeat_from_before_a_pause_or_resume_never_flips_it_back(playing, clock):
    c, dev, a, qid, s = playing
    old = s["control_id"]
    s = _cmd(c, dev, "pause")
    _beat(c, dev, position_ms=3_000, playing=True, track_id=a, qid=qid, control_id=old)
    assert _state(c)["is_playing"] is False
    paused = s["control_id"]
    s = _cmd(c, dev, "resume")
    _beat(c, dev, position_ms=3_000, playing=False, track_id=a, qid=qid, control_id=paused)
    assert _state(c)["is_playing"] is True
    # the device that sent the old heartbeats is still seen as online
    dev_row = next(d for d in c.get("/api/devices").get_json() if d["id"] == dev)
    assert dev_row["online"] is True
    # an up-to-date report still pauses
    _beat(c, dev, position_ms=4_000, playing=False, track_id=a, qid=qid, control_id=s["control_id"])
    assert _state(c)["is_playing"] is False


def test_older_apps_without_control_id_are_ignored_just_after_a_seek_then_count(playing, clock):
    c, dev, a, qid, s = playing
    clock.advance(5)
    _cmd(c, dev, "seek", position_ms=60_000)
    clock.advance(1)
    _beat(c, dev, position_ms=6_000, playing=True, track_id=a, qid=qid)          # sent before the seek
    assert _state(c)["position_ms"] >= 60_000
    clock.advance(ps.LEGACY_CONTROL_GRACE + 1)
    _beat(c, dev, position_ms=65_500, playing=True, track_id=a, qid=qid)
    assert 65_500 <= _state(c)["position_ms"] < 66_500


def test_older_apps_report_the_new_song_straight_after_a_skip(playing, clock):
    c, dev, a, qid, s = playing
    s = _cmd(c, dev, "next")
    nxt = s["queue"][1]
    _beat(c, dev, position_ms=2_000, playing=True, track_id=nxt["track"]["id"], qid=nxt["qid"])
    assert 2_000 <= _state(c)["position_ms"] < 3_000


# ---------------------------------------------------------------- finding 4: two reconnects, then Shuffle off
def _handoff(c, dev, s, **extra):
    return _cmd(c, dev, "play", target_device_id=dev, keep_order=True,
                track_ids=[e["track"]["id"] for e in s["queue"]],
                sources=[e["source"] for e in s["queue"]],
                orders=[e.get("o") for e in s["queue"]],
                index=s["queue_index"], position_ms=1000, repeat=s["repeat"], shuffle_mode=s["shuffle_mode"], **extra)


def test_two_reconnects_keep_the_original_order_for_shuffle_off(app):
    c = new_client(app, "twice@example.com")
    assert c.put("/api/settings", json={"autoplay": False}).status_code == 200
    t = [seed_track(app, f"T{i}", f"Artist {i}", duration_ms=200_000) for i in range(1, 5)]
    dev = _dev(c)
    # shuffled offline: 1, 4 (added), 3, 2, with the list positions of 1, 3, 2
    s = _cmd(c, dev, "play", target_device_id=dev, keep_order=True, track_ids=[t[0], t[3], t[2], t[1]],
             sources=["context", "queue", "context", "context"], orders=[0, None, 2, 1], index=0, position_ms=1000,
             repeat="off", shuffle_mode="on")
    assert [e.get("o") for e in s["queue"] if e["source"] == "context"] == [0, 2, 1]
    s = _handoff(c, dev, s)                        # second reconnect, with the metadata the server returned
    s = _cmd(c, dev, "queue_clear", added_only=True)
    s = _cmd(c, dev, "shuffle", mode="off")
    assert [e["track"]["id"] for e in s["queue"]] == [t[0], t[1], t[2]]


def test_two_reconnects_keep_duplicates_and_added_songs_in_place(app):
    c = new_client(app, "dupes@example.com")
    assert c.put("/api/settings", json={"autoplay": False}).status_code == 200
    a, b, x = (seed_track(app, n, "Z", duration_ms=200_000) for n in ("A", "B", "X"))
    dev = _dev(c)
    # list A, B, A shuffled to A(2), X (added), B(1), A(0)
    s = _cmd(c, dev, "play", target_device_id=dev, keep_order=True, track_ids=[a, x, b, a],
             sources=["context", "queue", "context", "context"], orders=[2, None, 1, 0], index=0,
             repeat="off", shuffle_mode="on")
    s = _handoff(c, dev, s)
    s = _handoff(c, dev, s)
    assert [e["source"] for e in s["queue"]] == ["context", "queue", "context", "context"]
    s = _cmd(c, dev, "queue_clear", added_only=True)
    s = _cmd(c, dev, "shuffle", mode="off")
    # the playing A (place 2) stays first; nothing comes after place 2, so the rest follow from the start
    assert [(e["track"]["id"], e.get("o")) for e in s["queue"]] == [(a, 2), (a, 0), (b, 1)]


# ---------------------------------------------------------------- finding 5: trimming a repeating queue
def test_trimming_a_repeating_queue_keeps_the_picked_entry_and_its_details(app):
    core.set_setting(app.extensions["gs"].db, "max_queue", 10)
    c = new_client(app, "trim@example.com")
    assert c.put("/api/settings", json={"autoplay": False}).status_code == 200
    a, b = seed_track(app, "A", "X", duration_ms=200_000), seed_track(app, "B", "Y", duration_ms=200_000)
    dev = _dev(c)
    ids = [a, b] * 10
    sources = ["context"] * 20
    sources[11] = "queue"                          # the song after the picked one was added by hand
    s = _cmd(c, dev, "play", target_device_id=dev, keep_order=True, track_ids=ids, sources=sources,
             orders=list(range(20)), index=10, repeat="off", shuffle_mode="off")
    q = s["queue"]
    assert len(q) == 10
    i = s["queue_index"]
    assert q[i]["track"]["id"] == a and q[i]["o"] == 10            # the picked occurrence, not the first A
    assert q[i + 1]["source"] == "queue" and q[i + 1]["o"] == 11    # the added song kept its marker
    assert [e["o"] for e in q] == list(range(10 - i, 10 - i + 10))
