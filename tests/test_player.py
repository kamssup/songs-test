"""Devices, transfer, remote commands, offline takeover and position drift with simulated devices."""
import queue

import pytest

import core
import player_state as ps
from conftest import add_user, login, new_client, seed_track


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


@pytest.fixture()
def world(app, clock):
    uid = add_user(app, "user@example.com")
    c = new_client(app, "user@example.com")
    ids = [seed_track(app, f"Song {i}", "Band", duration_ms=240_000) for i in range(5)]
    # These tests are about the queue itself: Autoplay (on by default) would add songs when the queue runs out.
    assert c.put("/api/settings", json={"autoplay": False}).status_code == 200
    return app, c, uid, ids


def reg(c, name, typ="web", did=None):
    body = {"name": name, "type": typ}
    if did:
        body["id"] = did
    r = c.post("/api/devices/register", json=body)
    assert r.status_code == 200, r.get_data(as_text=True)
    return r.get_json()["device_id"]


def cmd(c, dev, name, expect=200, **args):
    r = c.post("/api/player/command", json={"device_id": dev, "cmd": name, **args})
    assert r.status_code == expect, (name, r.get_json())
    return r.get_json()


def state(c):
    return c.get("/api/player/state").get_json()


def hb(c, dev, **body):
    r = c.post(f"/api/devices/{dev}/heartbeat", json=body)
    assert r.status_code == 200, r.get_json()
    return r.get_json()


# ------------------------------------------------------------------ devices
def test_register_and_list_devices(world):
    app, c, uid, ids = world
    a = reg(c, "Laptop", "desktop")
    b = reg(c, "Phone", "mobile")
    assert a != b
    devs = c.get("/api/devices").get_json()
    assert {(d["name"], d["type"]) for d in devs} == {("Laptop", "desktop"), ("Phone", "mobile")}
    assert all(d["online"] for d in devs) and not any(d["active"] for d in devs)
    assert reg(c, "Laptop renamed", "desktop", did=a) == a            # idempotent re-register keeps id
    assert len(c.get("/api/devices").get_json()) == 2


def test_register_chosen_id_and_invalid_type_and_name_fallback(world):
    app, c, uid, ids = world
    did = reg(c, "", "toaster", did="my-device-0001")
    assert did == "my-device-0001"
    d = c.get("/api/devices").get_json()[0]
    assert d["name"] == "Unnamed device" and d["type"] == "other"
    assert reg(c, "x", did="../etc") != "../etc"                       # unsafe ids replaced


def test_rename_and_delete_device(world):
    app, c, uid, ids = world
    a = reg(c, "Laptop")
    assert c.patch(f"/api/devices/{a}", json={"name": "Desk"}).status_code == 200
    assert c.get("/api/devices").get_json()[0]["name"] == "Desk"
    assert c.patch("/api/devices/nonexistent", json={"name": "x"}).status_code == 404
    cmd(c, a, "play", track_ids=ids[:2])
    assert state(c)["active_device_id"] == a
    assert c.delete(f"/api/devices/{a}").status_code == 200
    st = state(c)
    assert st["active_device_id"] is None and st["is_playing"] is False and st["devices"] == []


def test_device_limit(world):
    app, c, uid, ids = world
    for i in range(ps.MAX_DEVICES):
        reg(c, f"d{i}")
    assert c.post("/api/devices/register", json={"name": "one too many"}).status_code == 429


def test_full_device_list_makes_room_for_a_new_tab(world, clock):
    app, c, uid, ids = world
    first = [reg(c, f"d{i}") for i in range(ps.MAX_DEVICES)]
    cmd(c, first[0], "play", track_ids=ids[:2])            # the active device must survive
    clock.advance(ps.DEVICE_TIMEOUT + 60)
    hb(c, first[0])
    new = reg(c, "new tab")                                  # the oldest offline device makes room
    have = {d["id"] for d in state(c)["devices"]}
    assert new in have and first[0] in have and len(have) == ps.MAX_DEVICES
    assert first[1] not in have


def test_long_unseen_devices_are_forgotten(world, clock):
    app, c, uid, ids = world
    old = reg(c, "old laptop")
    clock.advance(ps.STALE_DEVICE_S + 10)
    reg(c, "phone")
    assert old not in {d["id"] for d in state(c)["devices"]}


def test_command_requires_registered_device(world):
    app, c, uid, ids = world
    assert cmd(c, "nope", "pause", expect=400)["error"] == "unknown_device"
    assert cmd(c, None, "pause", expect=400)["error"] == "unknown_device"
    a = reg(c, "A")
    assert cmd(c, a, "explode", expect=400)["error"] == "bad_command"
    assert c.post("/api/player/command", json={"device_id": a}).status_code == 422


# ------------------------------------------------------------------ basic playback + queue
def test_play_pause_resume_seek_volume_repeat_shuffle(world, clock):
    app, c, uid, ids = world
    a = reg(c, "A")
    st = cmd(c, a, "play", track_ids=ids)
    assert st["active_device_id"] == a and st["is_playing"] and st["track"]["id"] == ids[0] and len(st["queue"]) == 5
    clock.advance(10)
    assert abs(state(c)["position_ms"] - 10_000) < 50
    st = cmd(c, a, "pause")
    assert not st["is_playing"] and abs(st["position_ms"] - 10_000) < 50
    clock.advance(30)
    assert abs(state(c)["position_ms"] - 10_000) < 50                  # paused: no movement
    st = cmd(c, a, "resume")
    assert st["is_playing"]
    st = cmd(c, a, "seek", position_ms=100_000)
    assert st["position_ms"] == 100_000
    cmd(c, a, "seek", position_ms=-5, expect=422)
    assert cmd(c, a, "volume", value=33)["volume"] == 33
    cmd(c, a, "volume", value=101, expect=422)
    assert cmd(c, a, "repeat", value="all")["repeat"] == "all"
    cmd(c, a, "repeat", value="sometimes", expect=422)
    assert cmd(c, a, "shuffle", value=True)["shuffle"] is True
    st = state(c)
    assert sorted(i["track"]["id"] for i in st["queue"]) == sorted(ids) and st["track"]["id"] == ids[0]


def test_position_clamped_to_duration(world, clock):
    app, c, uid, ids = world
    a = reg(c, "A")
    short = seed_track(app, "Short", "Band", duration_ms=5000)
    cmd(c, a, "play", track_ids=[short])
    clock.advance(10)
    assert state(c)["position_ms"] == 5000


def test_next_prev_and_repeat_modes(world, clock):
    app, c, uid, ids = world
    a = reg(c, "A")
    cmd(c, a, "play", track_ids=ids[:3])
    assert cmd(c, a, "next")["track"]["id"] == ids[1]
    assert cmd(c, a, "next")["track"]["id"] == ids[2]
    st = cmd(c, a, "next")                                              # end of queue, repeat off
    assert not st["is_playing"]
    cmd(c, a, "repeat", value="all")
    st = cmd(c, a, "play", track_ids=ids[:3], index=2)
    assert cmd(c, a, "next")["track"]["id"] == ids[0]                   # wraps
    clock.advance(1)
    assert cmd(c, a, "prev")["track"]["id"] == ids[2]                   # <3s -> previous (wrap)
    clock.advance(10)
    st = cmd(c, a, "prev")
    assert st["track"]["id"] == ids[2] and st["position_ms"] < 100      # >3s -> restart


def test_report_ended_advances_and_repeat_one_loops(world, clock):
    app, c, uid, ids = world
    a = reg(c, "A")
    cmd(c, a, "play", track_ids=ids[:2])
    st = cmd(c, a, "report", track_id=ids[0], ended=True)
    assert st["track"]["id"] == ids[1]
    cmd(c, a, "repeat", value="one")
    st = cmd(c, a, "report", track_id=ids[1], ended=True)
    assert st["track"]["id"] == ids[1] and st["is_playing"]
    # stale report for a track that is no longer current is ignored
    v = state(c)["version"]
    cmd(c, a, "report", track_id=ids[0], ended=True)
    assert state(c)["track"]["id"] == ids[1] and state(c)["version"] == v


def test_device_advance_report_moves_server_to_the_next_song(world, clock):
    """The web player reports the song that ended plus the queue entry it moved to (next_qid)."""
    app, c, uid, ids = world
    a = reg(c, "A")
    st = cmd(c, a, "play", track_ids=ids[:3])
    q = st["queue"]
    st = cmd(c, a, "report", track_id=ids[0], ended=True, next_qid=q[1]["qid"], queue_index=1, position_ms=0, is_playing=True)
    assert st["track"]["id"] == ids[1] and st["is_playing"] and st["position_ms"] < 100
    # a later progress report for the new song is accepted (not thrown away as stale)
    clock.advance(30)
    st = cmd(c, a, "report", track_id=ids[1], position_ms=30_000, is_playing=True)
    assert st["track"]["id"] == ids[1]
    # repeat all: after the last song the device moves to the first entry
    cmd(c, a, "repeat", value="all")
    st = cmd(c, a, "report", track_id=ids[1], ended=True, next_qid=q[2]["qid"])
    st = cmd(c, a, "report", track_id=ids[2], ended=True, next_qid=q[0]["qid"])
    assert st["track"]["id"] == ids[0] and st["queue_index"] == 0
    # an unknown next_qid falls back to the natural next song
    st = cmd(c, a, "report", track_id=ids[0], ended=True, next_qid=99999)
    assert st["track"]["id"] == ids[1]
    # the report for the song that started (not the one that ended) is ignored, as before
    v = state(c)["version"]
    cmd(c, a, "report", track_id=ids[2], ended=True, next_qid=q[0]["qid"])
    assert state(c)["track"]["id"] == ids[1] and state(c)["version"] == v


def test_queue_add_next_remove_move_clear(world):
    app, c, uid, ids = world
    a = reg(c, "A")
    cmd(c, a, "play", track_ids=ids[:2])
    st = cmd(c, a, "queue_add", track_ids=[ids[3]])   # user-queued tracks go before the rest of the context
    assert [q["track"]["id"] for q in st["queue"]] == [ids[0], ids[3], ids[1]]
    st = cmd(c, a, "queue_add", track_ids=[ids[4]])   # ...after earlier queued ones
    assert [q["track"]["id"] for q in st["queue"]] == [ids[0], ids[3], ids[4], ids[1]]
    st = cmd(c, a, "queue_add", track_ids=[ids[2]], next=True)   # play next goes first
    assert [q["track"]["id"] for q in st["queue"]] == [ids[0], ids[2], ids[3], ids[4], ids[1]]
    assert st["queue"][1]["source"] == "queue"
    qids = [q["qid"] for q in st["queue"]]
    assert len(set(qids)) == 5
    st = cmd(c, a, "queue_move", qid=qids[4], to_index=0)
    assert [q["track"]["id"] for q in st["queue"]][0] == ids[1] and st["track"]["id"] == ids[0]   # current preserved
    st = cmd(c, a, "queue_remove", qid=qids[1])
    assert ids[2] not in [q["track"]["id"] for q in st["queue"]]
    cmd(c, a, "queue_remove", qid=99999, expect=404)
    st = cmd(c, a, "queue_clear")
    assert [q["track"]["id"] for q in st["queue"]] == [ids[0]]


def test_queue_removing_current_track_stops_at_end(world):
    app, c, uid, ids = world
    a = reg(c, "A")
    st = cmd(c, a, "play", track_ids=ids[:1])
    st = cmd(c, a, "queue_remove", qid=st["queue"][0]["qid"])
    assert st["queue"] == [] and st["track"] is None and st["queue_index"] == -1 and not st["is_playing"]


def test_queue_rejects_drafts_unknown_and_overflow(world, app):
    app, c, uid, ids = world
    draft = seed_track(app, "Draft", "Band", status="pending")
    a = reg(c, "A")
    cmd(c, a, "play", track_ids=[draft], expect=404)
    cmd(c, a, "play", track_ids=[], expect=422)
    cmd(c, a, "play", track_ids=[ids[0]])
    cmd(c, a, "queue_add", track_ids=[draft, 99999], expect=404)
    st = cmd(c, a, "queue_add", track_ids=[draft, ids[1]])
    assert [q["track"]["id"] for q in st["queue"]] == [ids[0], ids[1]]
    core.set_setting(app.extensions["gs"].db, "max_queue", 2)
    cmd(c, a, "queue_add", track_ids=[ids[2]], expect=422)


def test_play_context_album_and_likes(world, app):
    app, c, uid, ids = world
    t1 = seed_track(app, "A1", "Band", "Album X", track_no=1)
    t2 = seed_track(app, "A2", "Band", "Album X", track_no=2)
    al = app.extensions["gs"].db.one("SELECT id FROM albums")["id"]
    a = reg(c, "A")
    st = cmd(c, a, "play", context={"type": "album", "id": al}, index=1)
    assert [q["track"]["id"] for q in st["queue"]] == [t1, t2] and st["track"]["id"] == t2
    assert st["context"]["type"] == "album" and st["context"]["title"] == "Album X"
    cmd(c, a, "play", context={"type": "nonsense", "id": 1}, expect=400)
    c.post(f"/api/tracks/{ids[2]}/like")
    st = cmd(c, a, "play", context={"type": "likes"})
    assert [q["track"]["id"] for q in st["queue"]] == [ids[2]]


# ------------------------------------------------------------------ transfer / remote control
def test_transfer_preserves_position_drift_under_1s(world, clock):
    """Two simulated devices hand playback back and forth; server position never drifts >1s from true elapsed."""
    app, c, uid, ids = world
    a, b = reg(c, "Laptop"), reg(c, "Phone")
    cmd(c, a, "play", track_ids=ids)
    true_pos = 0.0
    active, other = a, b
    for step in range(6):
        dt = 7.3 + step
        clock.advance(dt)
        true_pos += dt * 1000
        st = state(c)
        assert abs(st["position_ms"] - true_pos) < 1000, (step, st["position_ms"], true_pos)
        # active device reports its (slightly jittery) player position as a heartbeat
        hb(c, active, position_ms=int(true_pos + 120), playing=True)
        st = cmd(c, other, "transfer", target_device_id=other)          # remote hands over to the *other* device
        assert st["active_device_id"] == other and st["is_playing"]
        assert abs(st["position_ms"] - true_pos) < 1000
        active, other = other, active
    clock.advance(4)
    true_pos += 4000
    assert abs(state(c)["position_ms"] - true_pos) < 1000
    ev = [e["type"] for e in c.get("/api/activity?type=device_transfer").get_json()]
    assert ev.count("device_transfer") == 6


def test_transfer_to_offline_or_foreign_device_rejected(world, clock):
    app, c, uid, ids = world
    a, b = reg(c, "A"), reg(c, "B")
    cmd(c, a, "play", track_ids=ids)
    clock.advance(ps.DEVICE_TIMEOUT + 10)
    hb(c, a)
    r = cmd(c, a, "transfer", target_device_id=b, expect=409)
    assert r["error"] == "device_offline"
    cmd(c, a, "transfer", target_device_id="ghost-device", expect=404)
    cmd(c, a, "transfer", expect=422)
    other = new_client(app, "other@example.com")
    od = reg(other, "Others")
    cmd(c, a, "transfer", target_device_id=od, expect=404)


def test_remote_commands_control_active_device(world, clock):
    app, c, uid, ids = world
    gs = app.extensions["gs"]
    a, b = reg(c, "Speaker", "speaker"), reg(c, "Phone", "mobile")
    sub_a = gs.hub.subscribe(uid, a)
    sub_b = gs.hub.subscribe(uid, b)
    cmd(c, a, "play", track_ids=ids)
    while not sub_a.q.empty():
        sub_a.q.get_nowait()
    while not sub_b.q.empty():
        sub_b.q.get_nowait()
    clock.advance(5)
    st = cmd(c, b, "pause")                                             # phone (not active) acts as remote
    assert not st["is_playing"] and st["active_device_id"] == a
    evs_a = []
    while not sub_a.q.empty():
        evs_a.append(sub_a.q.get_nowait())
    names = [e for e, _ in evs_a]
    assert "state" in names and "device_command" in names
    dc = next(d for e, d in evs_a if e == "device_command")
    assert dc["cmd"] == "pause" and dc["from_device_id"] == b
    evs_b = []
    while not sub_b.q.empty():
        evs_b.append(sub_b.q.get_nowait())
    assert "state" in [e for e, _ in evs_b] and "device_command" not in [e for e, _ in evs_b]   # targeted only at active device
    cmd(c, b, "next")
    cmd(c, b, "volume", value=20)
    assert state(c)["volume"] == 20 and state(c)["track"]["id"] == ids[1]
    types = [e["type"] for e in c.get("/api/activity").get_json()]
    assert types.count("remote_command") == 3
    gs.hub.unsubscribe(sub_a)
    gs.hub.unsubscribe(sub_b)


def test_per_device_volume_only_changes_target(world):
    app, c, uid, ids = world
    a, b = reg(c, "A"), reg(c, "B")
    cmd(c, a, "play", track_ids=ids)
    cmd(c, a, "volume", value=10, target_device_id=b)
    devs = {d["id"]: d for d in state(c)["devices"]}
    assert devs[b]["volume"] == 10 and devs[a]["volume"] == 80
    assert state(c)["volume"] == 80


# ------------------------------------------------------------------ offline takeover
def test_active_device_timeout_pauses_and_unsets(world, clock):
    app, c, uid, ids = world
    a, b = reg(c, "A"), reg(c, "B")
    cmd(c, a, "play", track_ids=ids)
    clock.advance(5)
    hb(c, a, position_ms=5000, playing=True)
    clock.advance(ps.DEVICE_TIMEOUT + 10)
    hb(c, b)                                                            # b stays alive, a is silent
    st = state(c)
    assert st["active_device_id"] is None and st["is_playing"] is False
    assert abs(st["position_ms"] - 5000) < 1000                         # frozen at the last sign of life
    devs = {d["id"]: d for d in st["devices"]}
    assert devs[a]["online"] is False and devs[b]["online"] is True


def test_offline_takeover_resumes_from_last_position(world, clock):
    app, c, uid, ids = world
    a, b = reg(c, "A"), reg(c, "B")
    cmd(c, a, "play", track_ids=ids)
    clock.advance(12)
    hb(c, a, position_ms=12_000, playing=True)
    clock.advance(ps.DEVICE_TIMEOUT + 10)                               # A dies (laptop lid closed)
    st = state(c)
    assert st["active_device_id"] is None and abs(st["position_ms"] - 12_000) < 1000
    st = cmd(c, b, "resume")                                            # B takes over
    assert st["active_device_id"] == b and st["is_playing"] and st["track"]["id"] == ids[0]
    assert abs(st["position_ms"] - 12_000) < 1000
    clock.advance(3)
    assert abs(state(c)["position_ms"] - 15_000) < 1000


def test_reaper_sweeps_timeouts_without_requests(world, clock):
    app, c, uid, ids = world
    a = reg(c, "A")
    cmd(c, a, "play", track_ids=ids)
    clock.advance(ps.DEVICE_TIMEOUT + 1)
    assert ps.reap_all(app.extensions["gs"]) == 1
    assert ps.reap_all(app.extensions["gs"]) == 0
    assert state(c)["active_device_id"] is None


def test_heartbeat_drift_threshold_controls_broadcast(world, clock):
    app, c, uid, ids = world
    gs = app.extensions["gs"]
    a = reg(c, "A")
    cmd(c, a, "play", track_ids=ids)
    sub = gs.hub.subscribe(uid, a)
    clock.advance(10)
    hb(c, a, position_ms=10_300, playing=True)                          # 300ms jitter: absorbed silently
    assert sub.q.empty()
    clock.advance(10)
    hb(c, a, position_ms=60_000, playing=True)                          # user scrubbed locally: broadcast
    assert not sub.q.empty()
    assert abs(state(c)["position_ms"] - 60_000) < 50
    gs.hub.unsubscribe(sub)


def test_heartbeat_unknown_or_foreign_device(world):
    app, c, uid, ids = world
    assert c.post("/api/devices/nope/heartbeat", json={}).status_code == 404
    other = new_client(app, "other@example.com")
    od = reg(other, "O")
    assert c.post(f"/api/devices/{od}/heartbeat", json={}).status_code == 404
    assert c.delete(f"/api/devices/{od}").status_code == 404


def test_non_active_heartbeat_does_not_move_position(world, clock):
    app, c, uid, ids = world
    a, b = reg(c, "A"), reg(c, "B")
    cmd(c, a, "play", track_ids=ids)
    clock.advance(5)
    hb(c, b, position_ms=999_999, playing=False)
    assert abs(state(c)["position_ms"] - 5000) < 100 and state(c)["is_playing"]


# ------------------------------------------------------------------ SSE
def test_realtime_stream_sends_initial_state_and_requires_known_device(world):
    app, c, uid, ids = world
    assert c.get("/api/realtime").status_code == 404
    assert c.get("/api/realtime?device_id=ghost").status_code == 404
    a = reg(c, "A")
    r = c.get(f"/api/realtime?device_id={a}", buffered=False)
    assert r.status_code == 200 and r.mimetype == "text/event-stream"
    it = iter(r.response)
    first = b"".join([next(it), next(it), next(it)]).decode()
    assert "event: state" in first and "event: devices" in first
    assert app.extensions["gs"].hub.connected_devices(uid) == {a}
    cmd(c, a, "play", track_ids=ids)
    chunk = next(it).decode()
    assert "event: state" in chunk
    r.close()
    assert app.extensions["gs"].hub.connected_devices(uid) == set()


def test_other_users_do_not_receive_my_events(world):
    app, c, uid, ids = world
    gs = app.extensions["gs"]
    ouid = add_user(app, "other@example.com")
    sub_other = gs.hub.subscribe(ouid, "whatever")
    a = reg(c, "A")
    cmd(c, a, "play", track_ids=ids)
    assert sub_other.q.empty()
    gs.hub.unsubscribe(sub_other)


def test_playing_all_songs_queues_every_song_a_to_z(world):
    app, c, uid, ids = world
    seed_track(app, "Aardvark", "Band")
    dev = reg(c, "Phone")
    cmd(c, dev, "play", context={"type": "library", "id": "all"}, index=0)
    st = state(c)
    assert st["context"]["title"] == "All songs"
    assert len(st["queue"]) == 6
    assert st["queue"][0]["track"]["title"] == "Aardvark"



def test_autoplay_adds_similar_songs_when_the_last_song_starts(app, clock):
    uid = add_user(app, "auto@example.com")
    c = new_client(app, "auto@example.com")
    rock = [seed_track(app, f"Rock {i}", "Riffs", genres=["Rock"]) for i in range(4)]
    jazz = [seed_track(app, f"Jazz {i}", "Smooth", genres=["Jazz"]) for i in range(30)]
    a = reg(c, "Phone")
    st = cmd(c, a, "play", track_ids=rock[:2])
    assert [q["source"] for q in st["queue"]] == ["context", "context"]          # not the last song yet
    st = cmd(c, a, "next")                                                       # the last queued song starts
    auto = [q for q in st["queue"] if q["source"] == "autoplay"]
    assert len(auto) == 10 and st["is_playing"]
    ids = [q["track"]["id"] for q in auto]
    assert set(rock[2:]) <= set(ids)                                             # same artist and genre come first
    assert not set(ids) & set(rock[:2])                                          # nothing already in the queue
    st = cmd(c, a, "next")
    assert st["track"]["id"] == ids[0] and st["is_playing"]                      # playback carries on
    # Autoplay off: the queue ends as before.
    c.put("/api/settings", json={"autoplay": False})
    st = cmd(c, a, "play", track_ids=jazz[:1])
    assert len(st["queue"]) == 1
    st = cmd(c, a, "next")
    assert not st["is_playing"]


def test_clear_queue_stays_clear_until_the_song_nearly_ends(app, clock):
    uid = add_user(app, "clear@example.com")
    c = new_client(app, "clear@example.com")
    ids = [seed_track(app, f"Song {i}", "Band", genres=["Pop"], duration_ms=200_000) for i in range(20)]
    a = reg(c, "Phone")
    cmd(c, a, "play", track_ids=ids[:5])
    st = cmd(c, a, "queue_clear")
    assert len(st["queue"]) == 1                                  # only the song playing
    clock.advance(60)
    st = cmd(c, a, "report", position_ms=60_000, is_playing=True)
    assert len(st["queue"]) == 1                                  # a report doesn't refill it
    clock.advance(115)
    st = cmd(c, a, "report", position_ms=175_000, is_playing=True)
    assert len(st["queue"]) > 1                                   # 25 s left: Autoplay carries on after it
    assert all(q["source"] == "autoplay" for q in st["queue"][1:])


def test_autoplay_leaves_out_songs_heard_lately(app, clock):
    import player_state as ps
    uid = add_user(app, "recent@example.com")
    c = new_client(app, "recent@example.com")
    ids = [seed_track(app, f"S {i}", "Band") for i in range(6)]
    d = app.extensions["gs"].db
    d.x("INSERT INTO play_history(user_id,track_id,ms_played,ts) VALUES (?,?,?,?)", (uid, ids[1], 60000, core.now()))
    st = {"queue": [{"qid": 1, "track_id": ids[0], "source": "context"}], "next_qid": 2}
    got = ps.autoplay_ids(app.extensions["gs"], uid, False, st, n=4)
    assert ids[0] not in got and ids[1] not in got and len(got) == 4


def test_device_list_hides_offline_copies_and_old_devices(world, clock):
    app, c, uid, ids = world
    old_tab = reg(c, "Chrome on Windows")
    clock.advance(60)
    newer_tab = reg(c, "Chrome on Windows")
    phone_web = reg(c, "Motorola Edge 70 Fusion")
    laptop = reg(c, "Old laptop")
    clock.advance(ps.DEVICE_TIMEOUT + 60)
    app_dev = reg(c, "motorola edge 70 fusion", typ="phone")   # online now, same name as the offline web entry
    names = [d["name"] for d in state(c)["devices"]]
    ids_shown = {d["id"] for d in state(c)["devices"]}
    assert names.count("Chrome on Windows") == 1 and newer_tab in ids_shown and old_tab not in ids_shown
    assert app_dev in ids_shown and phone_web not in ids_shown   # the online device wins over its offline copy
    assert laptop in ids_shown
    clock.advance(ps.LIST_OFFLINE_S + 60)
    hb(c, app_dev)
    assert {d["id"] for d in state(c)["devices"]} == {app_dev}    # offline for over a week: not listed


def test_a_song_picked_on_another_device_stays_on_the_playing_one(world, clock):
    app, c, uid, ids = world
    phone, laptop = reg(c, "Phone", "phone"), reg(c, "Laptop", "computer")
    cmd(c, phone, "play", track_ids=ids[:2], target_device_id=phone)
    clock.advance(8)
    hb(c, phone, position_ms=8000, playing=True)
    s = cmd(c, laptop, "play", track_ids=ids[2:], index=1, follow_active=True)
    assert (s["active_device_id"], s["track"]["id"], s["is_playing"]) == (phone, ids[3], True)
    # the phone's tab was closed: still "online" for a minute, but a song must not be sent there
    clock.advance(ps.REACHABLE_S + 1)
    s = cmd(c, laptop, "play", track_ids=ids[:2], follow_active=True)
    assert (s["active_device_id"], s["track"]["id"]) == (laptop, ids[0])
    # older apps name themselves: the song still plays where it was tapped
    s = cmd(c, phone, "play", track_ids=ids[:2], target_device_id=phone)
    assert s["active_device_id"] == phone


def test_player_answers_and_events_are_compressed_when_asked(world):
    import gzip
    import json
    import zlib
    app, c, uid, ids = world
    a = reg(c, "A")
    cmd(c, a, "play", track_ids=ids * 60)
    plain = c.get("/api/player/state")
    assert "Content-Encoding" not in plain.headers
    small = c.get("/api/player/state", headers={"Accept-Encoding": "gzip"})
    assert small.headers["Content-Encoding"] == "gzip" and "Accept-Encoding" in small.headers["Vary"]
    assert int(small.headers["Content-Length"]) == len(small.data) < len(plain.data) / 10
    assert json.loads(gzip.decompress(small.data))["queue"] == plain.get_json()["queue"]

    r = c.get(f"/api/realtime?device_id={a}", buffered=False, headers={"Accept-Encoding": "gzip"})
    assert r.headers["Content-Encoding"] == "gzip"
    it, z = iter(r.response), zlib.decompressobj(31)
    assert z.decompress(next(it) + next(it)).decode().startswith("retry: 3000\n\nevent: state\n")
    z.decompress(next(it))
    cmd(c, a, "next")
    assert z.decompress(next(it)).decode().endswith("\n\n")   # one whole event per flush, not held back
    r.close()
    assert app.extensions["gs"].hub.connected_devices(uid) == set()


def test_a_closing_tab_is_let_go_within_seconds(world, clock):
    # A website tab closed while playing: other screens showed "playing" there for a whole minute, and a song picked on
    # the phone went to the closed tab. Now the tab says it is leaving and is let go after LEAVE_GRACE_S.
    app, c, uid, ids = world
    web, phone = reg(c, "Chrome on Windows"), reg(c, "Phone", "android")
    cmd(c, web, "play", track_ids=ids)
    clock.advance(7)
    assert c.post(f"/api/devices/{web}/leave").status_code == 200
    clock.advance(ps.LEAVE_GRACE_S - 2)
    assert state(c)["active_device_id"] == web                    # a reload has this long to come back
    clock.advance(4)
    st = state(c)
    assert st["active_device_id"] is None and st["is_playing"] is False
    assert abs(st["position_ms"] - 7000) < 1000                   # stopped where the tab closed
    assert {d["id"]: d for d in st["devices"]}[web]["online"] is False
    st = cmd(c, phone, "play", track_ids=ids[1:])                 # a pick on the phone now plays on the phone
    assert st["active_device_id"] == phone and st["is_playing"]


def test_a_reloading_tab_keeps_playing(world, clock):
    app, c, uid, ids = world
    web = reg(c, "Chrome on Windows")
    cmd(c, web, "play", track_ids=ids)
    c.post(f"/api/devices/{web}/leave")
    clock.advance(2)
    reg(c, "Chrome on Windows", did=web)                          # the reloaded page registers again
    clock.advance(ps.LEAVE_GRACE_S + 5)
    st = state(c)
    assert st["active_device_id"] == web and st["is_playing"]


def test_leave_only_touches_your_own_devices(world, clock):
    app, c, uid, ids = world
    web = reg(c, "Chrome on Windows")
    cmd(c, web, "play", track_ids=ids)
    add_user(app, "other@example.com")
    other = new_client(app, "other@example.com")
    assert other.post(f"/api/devices/{web}/leave").status_code == 200
    clock.advance(ps.LEAVE_GRACE_S + 5)
    assert state(c)["active_device_id"] == web


def test_a_closing_tab_stops_counting_as_connected(world, clock):
    # its realtime stream would keep it "online" (offered in Connect) until a write to the closed socket failed
    app, c, uid, ids = world
    gs = app.extensions["gs"]
    web = reg(c, "Chrome on Windows")
    sub = gs.hub.subscribe(uid, web)
    assert web in gs.hub.connected_devices(uid)
    c.post(f"/api/devices/{web}/leave")
    assert sub.closed and web not in gs.hub.connected_devices(uid)
    clock.advance(ps.LEAVE_GRACE_S + 1)
    assert {d["id"]: d for d in state(c)["devices"]}.get(web, {"online": False})["online"] is False
