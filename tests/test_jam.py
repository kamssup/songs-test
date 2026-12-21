"""Jam: listen together with a code, host control, one advance per song end, drift resync, several processes."""
import pytest

import core
import jam
import player_state as ps
from conftest import add_user, build_app, login, new_client, seed_track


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


def reg(c, name="Phone"):
    r = c.post("/api/devices/register", json={"name": name, "type": "phone"})
    assert r.status_code == 200, r.get_json()
    return r.get_json()["device_id"]


def cmd(c, dev, name, expect=200, **args):
    r = c.post("/api/player/command", json={"device_id": dev, "cmd": name, **args})
    assert r.status_code == expect, (name, r.get_json())
    return r.get_json()


def state(c):
    return c.get("/api/player/state").get_json()


@pytest.fixture()
def world(app, clock):
    host = new_client(app, "host@example.com", name="Hana")
    guest = new_client(app, "guest@example.com", name="Gopi")
    ids = [seed_track(app, f"Song {i}", "Band", duration_ms=200_000) for i in range(4)]
    hd, gd = reg(host, "Hana's phone"), reg(guest, "Gopi's laptop")
    cmd(host, hd, "play", track_ids=ids, index=1)
    return app, host, guest, hd, gd, ids


def start(c, dev):
    r = c.post("/api/jam", json={"device_id": dev})
    assert r.status_code == 200, r.get_json()
    return r.get_json()


def join(c, dev, code, expect=200):
    r = c.post("/api/jam/join", json={"device_id": dev, "code": code})
    assert r.status_code == expect, r.get_json()
    return r.get_json()


def test_start_join_and_everyone_hears_the_same_song(world, clock):
    app, host, guest, hd, gd, ids = world
    clock.advance(30)
    j = start(host, hd)
    assert j["active"] and len(j["code"]) == 6 and j["you_are_host"] and j["link"] == f"/jam/{j['code']}"
    g = join(guest, gd, j["code"].lower())   # codes are typed in any case
    assert g["active"] and not g["you_are_host"] and not g["can_control"]
    assert [m["name"] for m in g["members"]] == ["Hana", "Gopi"]
    s1, s2 = state(host), state(guest)
    assert s1["track"]["id"] == s2["track"]["id"] == ids[1]
    assert [e["track"]["id"] for e in s2["queue"]] == ids
    assert abs(s1["position_ms"] - s2["position_ms"]) < 50 and s2["position_ms"] >= 29_000
    assert s2["is_playing"] and s2["active_device_id"] == gd     # the guest's device plays at once
    assert s2["context"]["type"] == "jam"


def test_host_controls_and_guest_play_adds_to_queue(world, clock):
    app, host, guest, hd, gd, ids = world
    code = start(host, hd)["code"]
    join(guest, gd, code)
    cmd(guest, gd, "pause", expect=403)
    cmd(guest, gd, "next", expect=403)
    # a guest who taps a song adds it to the Jam instead of taking over
    cmd(guest, gd, "play", track_ids=[ids[3]], index=0)
    # it plays next, after the song playing now (and after songs added before it), as the queue shows it
    q = [e["track"]["id"] for e in state(host)["queue"]]
    assert q[state(host)["queue_index"] + 1] == ids[3]
    assert state(host)["track"]["id"] == ids[1]
    # the host lets everyone control playback
    assert host.post("/api/jam/control", json={"control": "everyone"}).get_json()["control"] == "everyone"
    assert guest.get("/api/jam").get_json()["can_control"]
    cmd(guest, gd, "pause")
    assert not state(host)["is_playing"] and not state(guest)["is_playing"]
    cmd(guest, gd, "next")
    assert state(host)["track"]["id"] == ids[3]
    # shuffle is the Jam's, for everyone in it; repeat stays off in a Jam
    cmd(guest, gd, "shuffle", mode="on")
    assert state(host)["shuffle_mode"] == "on" and state(guest)["shuffle_mode"] == "on"
    cmd(guest, gd, "repeat", value="all", expect=409)


def test_song_end_moves_on_once_and_early_reports_are_ignored(world, clock):
    app, host, guest, hd, gd, ids = world
    cmd(host, hd, "seek", position_ms=0)
    code = start(host, hd)["code"]
    join(guest, gd, code)
    # a device that runs ahead says the song ended 30 s early: the Jam stays on it
    clock.advance(170)
    cmd(guest, gd, "report", track_id=ids[1], ended=True)
    assert state(host)["track"]["id"] == ids[1]
    # at the real end both devices report; the Jam moves on one song, not two
    clock.advance(30)
    cmd(host, hd, "report", track_id=ids[1], ended=True)
    cmd(guest, gd, "report", track_id=ids[1], ended=True)
    assert state(host)["track"]["id"] == ids[2] == state(guest)["track"]["id"]


def test_tick_moves_on_when_nobody_reports(world, clock):
    app, host, guest, hd, gd, ids = world
    cmd(host, hd, "seek", position_ms=0)
    start(host, hd)
    clock.advance(200 + 4)
    assert jam.tick(app.extensions["gs"]) == 1
    assert state(host)["track"]["id"] == ids[2]


def test_drifting_member_gets_resynced(world, clock):
    app, host, guest, hd, gd, ids = world
    code = start(host, hd)["code"]
    join(guest, gd, code)
    v = state(guest)["version"]
    clock.advance(10)
    cmd(guest, gd, "report", track_id=ids[1], position_ms=state(guest)["position_ms"] + 200)
    assert state(guest)["version"] == v              # close enough: nothing sent
    cmd(guest, gd, "report", track_id=ids[1], position_ms=state(guest)["position_ms"] + 5000)
    assert state(guest)["version"] > v               # 5 s off: the Jam's state again, so the player seeks back


def test_leave_hands_host_on_and_last_one_closes(world, clock, app):
    _, host, guest, hd, gd, ids = world
    code = start(host, hd)["code"]
    join(guest, gd, code)
    assert host.post("/api/jam/leave").get_json() == {"active": False}
    j = guest.get("/api/jam").get_json()
    assert j["you_are_host"] and [m["name"] for m in j["members"]] == ["Gopi"]
    # the one who left keeps listening on their own
    s = state(host)
    assert s["track"]["id"] == ids[1] and (s["context"] or {}).get("type") != "jam"
    cmd(host, hd, "shuffle", value=True)
    guest.post("/api/jam/leave")
    assert app.extensions["gs"].db.one("SELECT COUNT(*) c FROM jam_rooms")["c"] == 0


def test_bad_codes_full_jams_and_rate_limit(world, clock, app):
    _, host, guest, hd, gd, ids = world
    join(guest, gd, "nope", expect=422)
    join(guest, gd, "ZZZZZZ", expect=404)
    code = start(host, hd)["code"]
    for i in range(jam.MAX_MEMBERS - 1):
        c = new_client(app, f"f{i}@example.com")
        join(c, reg(c), code)
    join(guest, gd, code, expect=409)
    for _ in range(jam.JOIN_LIMIT):
        guest.post("/api/jam/join", json={"device_id": gd, "code": "ZZZZZZ"})
    join(guest, gd, code, expect=429)


def test_guest_cannot_see_drafts_from_host_queue(app, clock):
    host = new_client(app, "admin@example.com", role="admin")
    guest = new_client(app, "guest@example.com")
    pub = seed_track(app, "Public", "Band", duration_ms=100_000)
    draft = seed_track(app, "Draft", "Band", status="draft", duration_ms=100_000)
    hd, gd = reg(host), reg(guest)
    cmd(host, hd, "play", track_ids=[draft, pub], index=0)
    code = start(host, hd)["code"]
    join(guest, gd, code)
    assert [e["track"]["id"] for e in state(guest)["queue"]] == [pub]


def test_events_reach_streams_in_another_process(tmp_path, clock):
    """Two app instances on one data folder stand in for two gunicorn workers."""
    a = build_app(tmp_path)
    b = build_app(tmp_path)
    host = new_client(a, "host@example.com", name="Hana")
    guest = b.test_client()
    add_user(a, "guest@example.com", name="Gopi")
    login(guest, "guest@example.com")
    ids = [seed_track(a, f"Song {i}", "Band", duration_ms=200_000) for i in range(3)]
    hd, gd = reg(host), reg(guest)
    cmd(host, hd, "play", track_ids=ids)
    gs_b = b.extensions["gs"]
    guid = gs_b.db.one("SELECT id FROM users WHERE email='guest@example.com'")["id"]
    sub = gs_b.hub.subscribe(guid, gd)
    gs_b.hub.poll_once()
    while not sub.q.empty():
        sub.q.get_nowait()
    code = start(host, hd)["code"]                # process A
    join(guest, gd, code)                         # process B
    while not sub.q.empty():
        sub.q.get_nowait()
    cmd(host, hd, "next")                         # process A changes the Jam
    assert gs_b.hub.poll_once() >= 1              # process B hears about it and rebuilds the guest's state
    events = []
    while not sub.q.empty():
        events.append(sub.q.get_nowait())
    st = [d for e, d in events if e == "state"]
    assert st and st[-1]["track"]["id"] == ids[1]


def test_a_short_deliberate_seek_reaches_every_member(world, clock):
    app, host, guest, hd, gd, ids = world
    code = start(host, hd)["code"]
    join(guest, gd, code)
    before = state(guest)["seek_id"]
    clock.advance(1)
    cmd(host, hd, "seek", position_ms=3500)   # a 2.5 s jump: inside the drift allowance, but someone chose it
    s = state(guest)
    assert s["seek_id"] != before
    assert abs(s["position_ms"] - 3500) < 1000


def test_a_jam_started_from_a_shuffled_queue_can_go_back_to_the_list_order(world, clock):
    app, host, guest, hd, gd, ids = world
    cmd(host, hd, "play", track_ids=ids, index=0)
    cmd(host, hd, "shuffle", mode="on")
    start(host, hd)
    cmd(host, hd, "shuffle", mode="off")
    s = state(host)
    assert [e["track"]["id"] for e in s["queue"]][s["queue_index"]:] == ids[ids.index(s["track"]["id"]):]


def test_clear_queue_in_a_jam_takes_only_the_added_songs(world, clock):
    app, host, guest, hd, gd, ids = world
    cmd(host, hd, "play", track_ids=ids, index=0)
    code = start(host, hd)["code"]
    join(guest, gd, code)
    extra = seed_track(app, "Extra", "Other", duration_ms=200_000)
    cmd(guest, gd, "queue_add", track_ids=[extra])
    assert len(state(host)["queue"]) == 5
    cmd(host, hd, "queue_clear", added_only=True)
    q = [e["track"]["id"] for e in state(host)["queue"]]
    assert q == ids   # the four list songs stay, the added one is gone


def test_songs_added_in_a_jam_play_in_the_order_the_queue_shows(world, clock):
    app, host, guest, hd, gd, ids = world
    cmd(host, hd, "play", track_ids=ids, index=1)
    code = start(host, hd)["code"]
    join(guest, gd, code)
    x, y = seed_track(app, "X", "Other", duration_ms=200_000), seed_track(app, "Y", "Other", duration_ms=200_000)
    cmd(guest, gd, "queue_add", track_ids=[x])
    cmd(guest, gd, "queue_add", track_ids=[y])
    s = state(host)
    order = [e["track"]["id"] for e in s["queue"]][s["queue_index"]:]
    assert order == [ids[1], x, y, ids[2], ids[3]]
    cmd(host, hd, "queue_add", track_ids=[ids[0]], next=True)   # Play next goes straight after the playing song
    s = state(host)
    assert [e["track"]["id"] for e in s["queue"]][s["queue_index"] + 1] == ids[0]
