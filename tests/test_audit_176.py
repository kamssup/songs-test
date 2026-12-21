"""Fixes for the findings of the outside audit of 1.7.6 (server side)."""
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


def _dev(c, name="Browser"):
    return c.post("/api/devices/register", json={"name": name, "type": "web"}).get_json()["device_id"]


def _cmd(c, dev, name, **a):
    r = c.post("/api/player/command", json={"device_id": dev, "cmd": name, **a})
    assert r.status_code == 200, r.get_json()
    return r.get_json()


def _beat(c, dev, **b):
    assert c.post(f"/api/devices/{dev}/heartbeat", json=b).status_code == 200


def _state(c):
    return c.get("/api/player/state").get_json()


@pytest.fixture()
def world(app, clock):
    c = new_client(app, "end@example.com")
    assert c.put("/api/settings", json={"autoplay": False}).status_code == 200
    ids = [seed_track(app, f"Song {i}", "Band", duration_ms=200_000) for i in range(3)]
    return c, ids


def _ended(c, dev, s, **extra):
    """The device's report that the playing entry ended and it moved to the next one."""
    cur, nxt = s["queue"][s["queue_index"]], s["queue"][s["queue_index"] + 1]
    return _cmd(c, dev, "report", track_id=cur["track"]["id"], qid=cur["qid"], next_qid=nxt["qid"],
                queue_index=s["queue_index"] + 1, position_ms=0, is_playing=True, ended=True, **extra)


# ---------------------------------------------------------------- finding 1: a late completion and a newer Pause or Seek
def test_a_completion_made_before_a_remote_pause_never_moves_on(world, clock):
    c, ids = world
    browser, remote = _dev(c), _dev(c, "Phone")
    s = _cmd(c, browser, "play", track_ids=ids, index=0, target_device_id=browser)
    held = dict(s)                                   # what the browser knew when its song ended
    clock.advance(30)
    _beat(c, browser)                                # the browser stays online (and active)
    _cmd(c, remote, "pause")                         # the other device pauses first
    assert _state(c)["active_device_id"] == browser
    out = _ended(c, browser, held, control_id=held["control_id"])
    assert out["queue_index"] == 0 and out["is_playing"] is False
    clock.advance(1.6)
    s = _state(c)
    assert s["queue_index"] == 0 and s["is_playing"] is False


def test_a_completion_made_before_a_seek_back_never_moves_on(world, clock):
    c, ids = world
    dev = _dev(c)
    s = _cmd(c, dev, "play", track_ids=ids, index=0)
    clock.advance(199)
    held = dict(s)
    _cmd(c, dev, "seek", position_ms=20_000)
    out = _ended(c, dev, held, control_id=held["control_id"])
    assert out["queue_index"] == 0 and 20_000 <= out["position_ms"] < 21_000 and out["is_playing"] is True


def test_a_completion_made_before_a_pause_never_switches_playback_back_on(world, clock):
    c, ids = world
    dev = _dev(c)
    s = _cmd(c, dev, "play", track_ids=ids, index=0)
    held = dict(s)
    _cmd(c, dev, "pause")
    out = _ended(c, dev, held, control_id=held["control_id"])
    assert out["queue_index"] == 0 and out["is_playing"] is False


def test_a_completion_that_is_up_to_date_moves_on(world):
    c, ids = world
    dev = _dev(c)
    s = _cmd(c, dev, "play", track_ids=ids, index=0)
    out = _ended(c, dev, s, control_id=s["control_id"])
    assert out["queue_index"] == 1 and out["is_playing"] is True


def test_two_short_songs_ending_one_after_the_other_are_both_followed(world):
    c, ids = world
    dev = _dev(c)
    s = _cmd(c, dev, "play", track_ids=ids, index=0)
    ctl = s["control_id"]
    s1 = _ended(c, dev, s, control_id=ctl)
    # the second song ends before the device has seen the answer to the first report: it still names the old id
    s2 = _ended(c, dev, s1, control_id=ctl)
    assert s2["queue_index"] == 2 and s2["is_playing"] is True


def test_a_retried_completion_moves_on_once(world):
    c, ids = world
    dev = _dev(c)
    s = _cmd(c, dev, "play", track_ids=ids, index=0)
    _ended(c, dev, s, control_id=s["control_id"])
    again = _ended(c, dev, s, control_id=s["control_id"])          # the same body, sent again after a dropped answer
    assert again["queue_index"] == 1


def test_a_song_queued_twice_in_a_row_still_moves_to_the_second_copy(world):
    c, ids = world
    dev = _dev(c)
    s = _cmd(c, dev, "play", track_ids=[ids[0], ids[0], ids[1]], index=0)
    s = _ended(c, dev, s, control_id=s["control_id"])
    assert s["queue_index"] == 1 and s["queue"][1]["track"]["id"] == ids[0]
    s = _ended(c, dev, s, control_id=s["control_id"])
    assert s["queue_index"] == 2


def test_apps_without_control_id_keep_moving_on_when_their_song_ends(world):
    c, ids = world
    dev = _dev(c)
    s = _cmd(c, dev, "play", track_ids=ids, index=0)
    held = dict(s)
    _cmd(c, dev, "pause")
    _cmd(c, dev, "resume")
    out = _ended(c, dev, held)                                       # no control_id: the old rule
    assert out["queue_index"] == 1


def test_repeat_one_still_raises_control_id(world):
    c, ids = world
    dev = _dev(c)
    _cmd(c, dev, "play", track_ids=ids, index=0)
    s = _cmd(c, dev, "repeat", value="one")
    cur = s["queue"][0]
    out = _cmd(c, dev, "report", track_id=cur["track"]["id"], qid=cur["qid"], next_qid=cur["qid"], queue_index=0,
               position_ms=0, is_playing=True, ended=True, control_id=s["control_id"])
    assert out["queue_index"] == 0 and out["control_id"] > s["control_id"]


# ---------------------------------------------------------------- finding 2: a stopped queue starting again
def test_a_heartbeat_from_before_the_last_song_ended_never_restarts_it(world, clock):
    c, ids = world
    dev = _dev(c)
    s = _cmd(c, dev, "play", track_ids=[ids[0]], index=0)
    cur = s["queue"][0]
    clock.advance(195)
    beat = dict(position_ms=195_000, playing=True, track_id=cur["track"]["id"], qid=cur["qid"], control_id=s["control_id"])
    clock.advance(5)
    out = _cmd(c, dev, "report", track_id=cur["track"]["id"], qid=cur["qid"], position_ms=200_000, is_playing=False,
               ended=True, control_id=s["control_id"])
    assert out["is_playing"] is False and out["position_ms"] == 0
    _beat(c, dev, **beat)
    s = _state(c)
    assert s["is_playing"] is False and s["position_ms"] == 0


def test_a_heartbeat_from_before_next_on_the_last_song_never_restarts_it(world, clock):
    c, ids = world
    dev = _dev(c)
    s = _cmd(c, dev, "play", track_ids=[ids[0]], index=0)
    cur = s["queue"][0]
    clock.advance(195)
    beat = dict(position_ms=195_000, playing=True, track_id=cur["track"]["id"], qid=cur["qid"], control_id=s["control_id"])
    out = _cmd(c, dev, "next")
    assert out["is_playing"] is False
    _beat(c, dev, **beat)
    s = _state(c)
    assert s["is_playing"] is False and s["position_ms"] == 0


# ---------------------------------------------------------------- finding 3: progress moving backwards
def test_a_late_heartbeat_never_moves_the_position_back(world, clock):
    c, ids = world
    dev = _dev(c)
    s = _cmd(c, dev, "play", track_ids=ids, index=0)
    cur = s["queue"][0]
    base = dict(playing=True, track_id=cur["track"]["id"], qid=cur["qid"], control_id=s["control_id"], rs="tab-1")
    clock.advance(15)
    _beat(c, dev, position_ms=15_000, seq=2, **base)
    _beat(c, dev, position_ms=5_000, seq=1, **base)                  # sent earlier, delivered later
    assert 15_000 <= _state(c)["position_ms"] < 16_000
    _cmd(c, dev, "report", position_ms=6_000, is_playing=True, track_id=cur["track"]["id"], qid=cur["qid"],
         control_id=s["control_id"], rs="tab-1", seq=1)
    assert 15_000 <= _state(c)["position_ms"] < 16_000
    clock.advance(10)
    _beat(c, dev, position_ms=25_000, seq=3, **base)
    assert 25_000 <= _state(c)["position_ms"] < 26_000


def test_a_reloaded_page_starts_its_own_numbering(world, clock):
    c, ids = world
    dev = _dev(c)
    s = _cmd(c, dev, "play", track_ids=ids, index=0)
    cur = s["queue"][0]
    base = dict(playing=True, track_id=cur["track"]["id"], qid=cur["qid"], control_id=s["control_id"])
    clock.advance(30)
    _beat(c, dev, position_ms=30_000, rs="tab-1", seq=40, **base)
    clock.advance(5)
    _beat(c, dev, position_ms=35_000, rs="tab-2", seq=1, **base)
    assert 35_000 <= _state(c)["position_ms"] < 36_000


def test_a_seek_back_still_works_with_numbered_reports(world, clock):
    c, ids = world
    dev = _dev(c)
    s = _cmd(c, dev, "play", track_ids=ids, index=0)
    cur = s["queue"][0]
    clock.advance(30)
    _beat(c, dev, position_ms=30_000, playing=True, track_id=cur["track"]["id"], qid=cur["qid"],
          control_id=s["control_id"], rs="tab-1", seq=5)
    s = _cmd(c, dev, "seek", position_ms=2_000)
    _beat(c, dev, position_ms=3_000, playing=True, track_id=cur["track"]["id"], qid=cur["qid"],
          control_id=s["control_id"], rs="tab-1", seq=6)
    assert 3_000 <= _state(c)["position_ms"] < 4_000


# ---------------------------------------------------------------- finding 4: older apps (documented limit)
def test_older_apps_are_only_held_off_for_a_short_time_after_a_seek(world, clock):
    c, ids = world
    dev = _dev(c)
    s = _cmd(c, dev, "play", track_ids=ids, index=0)
    cur = s["queue"][0]
    _cmd(c, dev, "seek", position_ms=60_000)
    clock.advance(ps.LEGACY_CONTROL_GRACE - 1)
    _beat(c, dev, position_ms=5_000, playing=True, track_id=cur["track"]["id"], qid=cur["qid"])
    assert _state(c)["position_ms"] >= 60_000
