"""Jam: listen together. Friends join with a 6-letter code and hear the same song at the same moment.

How it works
- A Jam is one row in `jam_rooms` (queue, playing song, position at a server time, play/pause) plus its members in
  `jam_members`. Keeping it in SQLite means every server process sees the same Jam, so Jam works with several
  gunicorn workers too. Changes to a Jam run inside one write transaction (BEGIN IMMEDIATE), so two processes can't
  change the same Jam at once.
- Each member keeps their own player state (player_state.py), and the Jam copies itself into it: the member's queue,
  song, position and play flag follow the Jam's ("fan out"). So the website and the phone app need no separate Jam
  player: the device that plays for that member plays the Jam's song from the Jam's position, and the usual "state"
  event on /api/realtime carries every change. A member keeps their own devices, volume and active device.
- Player commands from a member go to the Jam (player_state.command calls handle_command). Play, pause, seek, next
  and previous need the host, unless the host lets everyone control playback. Everyone can add songs. A guest who
  plays a song while only the host controls playback adds it to the Jam's queue instead.
- Song ends: every member's device reports "ended". The Jam moves on once: a report counts only when the Jam's own
  clock says the song is nearly over. If no device reports (all paused or closed), tick() moves on by the clock.
- Members drift: a member's device whose reported position is more than 2 s off the Jam gets the Jam's state again,
  and its player seeks back into step.
- The "jam" event (on /api/realtime) tells members who is in the Jam, who hosts it and who may control it.
"""
from __future__ import annotations

import re
import secrets

import core
import player_state as ps
import shuffle
from core import ApiError, jdump, jload, now

ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"   # no 0/O or 1/I, so codes read out loud are typed right
CODE_LEN = 6
MAX_ROOMS = 30
MAX_MEMBERS = 12
MAX_QUEUE = 500
JOIN_LIMIT = 20            # wrong or right codes per listener per 10 minutes
JOIN_WINDOW = 600
ENDED_SLACK_MS = 4000      # an "ended" report counts when the Jam is within this of the song's end
TICK_GRACE_MS = 3000       # tick() moves on this long after the end when nobody reported it
RESYNC_MS = 2000           # a member this far off the Jam gets its state again
IDLE_EXPIRE_S = 6 * 3600   # a Jam nobody has been online in for this long is closed
TRANSPORT = {"play", "pause", "resume", "toggle", "next", "prev", "seek", "queue_move", "queue_clear"}
QUEUE_CMDS = {"queue_add", "queue_remove"}
JAM_CMDS = TRANSPORT | QUEUE_CMDS | {"report", "shuffle", "repeat"}
_CODE = re.compile(r"^[A-Z2-9]{6}$")


def normalize_code(raw) -> str:
    c = re.sub(r"[\s\-]", "", str(raw or "")).upper()
    return c if _CODE.match(c) else ""


def new_code(d) -> str:
    for _ in range(50):
        c = "".join(secrets.choice(ALPHABET) for _ in range(CODE_LEN))
        if not d.one("SELECT 1 FROM jam_rooms WHERE code=?", (c,)):
            return c
    raise ApiError(503, "busy", "Couldn't make a Jam code. Try again.")


# --------------------------------------------------------------------------- storage
def code_of(gs, uid) -> str | None:
    r = gs.db.one("SELECT code FROM jam_members WHERE user_id=?", (uid,))
    return r["code"] if r else None


def load_room(gs, code) -> dict | None:
    r = gs.db.one("SELECT * FROM jam_rooms WHERE code=?", (code,))
    if not r:
        return None
    return {"code": r["code"], "host": r["host_user_id"], "control": r["control"], "queue": jload(r["queue"], []),
            "next_qid": r["next_qid"], "idx": r["queue_index"], "pos": r["position_ms"], "ts": r["server_ts"],
            "playing": bool(r["is_playing"]), "version": r["version"], "created_at": r["created_at"],
            "updated_at": r["updated_at"],
            "shuffle": {0: "off", 2: "smart"}.get((r["shuffle"] if "shuffle" in r.keys() else 0) or 0, "on")}


def save_room(gs, room):
    room["version"] += 1
    gs.db.x("""UPDATE jam_rooms SET host_user_id=?, control=?, queue=?, next_qid=?, queue_index=?, position_ms=?, server_ts=?,
               is_playing=?, version=?, updated_at=?, shuffle=? WHERE code=?""",
            (room["host"], room["control"], jdump(room["queue"]), room["next_qid"], room["idx"], int(room["pos"]), room["ts"],
             int(room["playing"]), room["version"], now(), shuffle.as_int(shuffle.mode_of(room)), room["code"]))


def members(gs, code) -> list:
    return gs.db.q("""SELECT m.user_id, m.joined_at, u.display_name, u.email, u.avatar_id FROM jam_members m JOIN users u ON u.id=m.user_id
                      WHERE m.code=? ORDER BY m.joined_at, m.user_id""", (code,))


def _name(r) -> str:
    return (r["display_name"] or "").strip() or (r["email"] or "Listener").split("@")[0]


def _online(gs, uid, t) -> bool:
    if gs.hub and gs.hub.connected_devices(uid):
        return True
    r = gs.db.one("SELECT MAX(last_seen) m FROM devices WHERE user_id=?", (uid,))
    return bool(r and r["m"] and t - r["m"] <= ps.DEVICE_TIMEOUT * 2)


def live_pos(gs, room, t) -> int:
    return ps.live_position({"pos": room["pos"], "ts": room["ts"], "playing": room["playing"], "idx": room["idx"],
                             "queue": room["queue"]}, t, gs)


def can_control(room, uid) -> bool:
    return room["host"] == uid or room["control"] == "everyone"


# --------------------------------------------------------------------------- what members see
def info(gs, uid) -> dict:
    code = code_of(gs, uid)
    room = load_room(gs, code) if code else None
    if not room:
        return {"active": False}
    t = now()
    out = []
    for m in members(gs, code):
        out.append({"id": m["user_id"], "name": _name(m), "avatar_id": m["avatar_id"], "host": m["user_id"] == room["host"],
                    "online": _online(gs, m["user_id"], t), "you": m["user_id"] == uid})
    return {"active": True, "code": code, "link": f"/jam/{code}", "control": room["control"],
            "host_user_id": room["host"], "you_are_host": room["host"] == uid, "can_control": can_control(room, uid),
            "members": out, "max_members": MAX_MEMBERS, "version": room["version"]}


def publish_info(gs, code, extra_uids=()):
    """Sends each member (and anyone in extra_uids, e.g. someone who just left) their own view of the Jam."""
    uids = [m["user_id"] for m in members(gs, code)] if code else []
    for uid in list(uids) + [u for u in extra_uids if u not in uids]:
        gs.hub.publish(uid, "jam", info(gs, uid))


def _toast(gs, uids, message, kind="info"):
    for u in uids:
        gs.hub.publish(u, "toast", {"message": message, "kind": kind})


# --------------------------------------------------------------------------- fan out into each member's player
def apply_to_member(gs, uid, room, t, activate=None, force=False):
    """Copies the Jam into one member's player state and tells their devices. `activate` makes that device the
    member's playing device when they have none playing (joining, or pressing play on a phone)."""
    with ps.user_lock(uid):
        st = ps.load(gs, uid)
        before_active = st["active"]
        if activate and (not st["active"] or force):
            st["active"] = activate
        elif st["active"]:
            dev = ps._device(gs, uid, st["active"])
            if not dev or t - dev["last_seen"] > ps.DEVICE_TIMEOUT:
                st["active"] = None
        same_song = (st["idx"] == room["idx"] and 0 <= st["idx"] < len(st["queue"]) and 0 <= room["idx"] < len(room["queue"])
                     and st["queue"][st["idx"]].get("qid") == room["queue"][room["idx"]].get("qid"))
        was = ps.live_position(st, t, gs) if same_song else None
        st["queue"] = [{"qid": it["qid"], "track_id": it["track_id"], "source": it.get("source", "jam")} for it in room["queue"]]
        st["next_qid"] = room["next_qid"]
        st["idx"] = room["idx"]
        st["pos"] = live_pos(gs, room, t)
        # a jump in the Jam (or a member far out of step) moves the member's device; a member a little behind because
        # their song is still loading is left alone, so it doesn't throw the loaded audio away and stall again
        if was is None or abs(was - st["pos"]) > 3000 or room.get("sought"):
            ps._sought(st)
        st["ts"] = t
        st["playing"] = bool(room["playing"] and st["active"] and room["queue"])
        st["shuffle"], st["repeat"] = shuffle.mode_of(room), "off"   # the Jam's shuffle; repeat is off in a Jam
        st["context"] = {"type": "jam", "id": room["code"], "title": "Jam"}
        st["version"] += 1
        ps.save(gs, uid, st)
        ps.broadcast(gs, uid, st)
        if st["active"] != before_active:
            ps.broadcast_devices(gs, uid, st)
        return st


def fan_out(gs, room, t=None, activate=None):
    t = t or now()
    for m in members(gs, room["code"]):
        apply_to_member(gs, m["user_id"], room, t, activate=activate.get(m["user_id"]) if activate else None)


# --------------------------------------------------------------------------- start / join / leave
def _touch(gs, uid, device_id) -> str | None:
    """The device that sent the request is alive: mark it seen, and return it when it is this listener's."""
    if not device_id or not ps._device(gs, uid, device_id):
        return None
    gs.db.x("UPDATE devices SET last_seen=? WHERE id=?", (now(), device_id))
    return device_id


def start(gs, user, device_id) -> dict:
    uid = user["id"]
    if code_of(gs, uid):
        return info(gs, uid)
    t = now()
    d = gs.db
    device_id = _touch(gs, uid, device_id)
    with ps.user_lock(uid):
        st = ps.load(gs, uid)
    with d.tx():
        if d.one("SELECT COUNT(*) c FROM jam_rooms")["c"] >= MAX_ROOMS:
            raise ApiError(429, "too_many_jams", "Too many Jams are open on this server right now. Try again later.")
        code = new_code(d)
        visible = set(ps._visible_ids(gs, uid, [it["track_id"] for it in st["queue"]], False))
        cur = ps.current_item(st)
        queue, idx = [], 0
        for it in st["queue"]:
            if it["track_id"] not in visible:
                continue
            if cur and it["qid"] == cur["qid"]:
                idx = len(queue)
            item = {"qid": len(queue) + 1, "track_id": it["track_id"], "source": "queue" if it.get("source") == "queue" else "jam", "by": uid}
            if it.get("o") is not None:
                item["o"] = it["o"]
            queue.append(item)
        if cur and cur["track_id"] not in visible:
            idx = min(idx, max(0, len(queue) - 1))
        if len(queue) > MAX_QUEUE:
            ids, idx = ps.queue_window([q["track_id"] for q in queue], idx, MAX_QUEUE)
            queue = [{"qid": i + 1, "track_id": tid, "source": "jam", "by": uid} for i, tid in enumerate(ids)]
        if not any("o" in q for q in queue if q["source"] != "queue"):
            shuffle.number([q for q in queue if q["source"] != "queue"])
        pos = ps.live_position(st, t, gs) if cur and cur["track_id"] in visible else 0
        # the Jam starts with the host's shuffle, so turning it off later puts the list back in order
        d.x("""INSERT INTO jam_rooms(code,host_user_id,control,queue,next_qid,queue_index,position_ms,server_ts,is_playing,version,
               created_at,updated_at,shuffle) VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?)""",
            (code, uid, "host", jdump(queue), len(queue) + 1, idx, pos, t, int(bool(st["playing"] and queue)), 1, t, t,
             shuffle.as_int(shuffle.mode_of(st))))
        d.x("INSERT INTO jam_members(user_id,code,joined_at) VALUES (?,?,?)", (uid, code, t))
    room = load_room(gs, code)
    apply_to_member(gs, uid, room, t, activate=device_id)
    core.log_activity(d, uid, "jam_start", {"code": code})
    publish_info(gs, code)
    return info(gs, uid)


def join(gs, user, device_id, raw_code) -> dict:
    uid = user["id"]
    d = gs.db
    ok, retry = core.rate_hit(d, f"jamjoin:{uid}", JOIN_LIMIT, JOIN_WINDOW)
    if not ok:
        raise ApiError(429, "rate_limited", "Too many tries. Wait a few minutes, then try the code again.", retry_after=retry)
    code = normalize_code(raw_code)
    if not code:
        raise ApiError(422, "bad_code", "A Jam code is 6 letters and numbers.")
    if code_of(gs, uid) == code:
        return info(gs, uid)
    if code_of(gs, uid):
        leave(gs, uid)
    t = now()
    device_id = _touch(gs, uid, device_id)
    with d.tx():
        if not d.one("SELECT 1 FROM jam_rooms WHERE code=?", (code,)):
            raise ApiError(404, "no_jam", "There's no Jam with that code. It may have ended.")
        if d.one("SELECT COUNT(*) c FROM jam_members WHERE code=?", (code,))["c"] >= MAX_MEMBERS:
            raise ApiError(409, "jam_full", f"This Jam is full ({MAX_MEMBERS} people).")
        d.x("INSERT OR REPLACE INTO jam_members(user_id,code,joined_at) VALUES (?,?,?)", (uid, code, t))
    room = load_room(gs, code)
    apply_to_member(gs, uid, room, t, activate=device_id)
    me = d.one("SELECT display_name, email FROM users WHERE id=?", (uid,))
    others = [m["user_id"] for m in members(gs, code) if m["user_id"] != uid]
    _toast(gs, others, f"{_name(me)} joined the Jam")
    core.log_activity(d, uid, "jam_join", {"code": code})
    publish_info(gs, code)
    return info(gs, uid)


def leave(gs, uid) -> dict:
    d = gs.db
    code = code_of(gs, uid)
    if not code:
        return {"active": False}
    new_host = None
    with d.tx():
        d.x("DELETE FROM jam_members WHERE user_id=?", (uid,))
        rest = d.q("SELECT user_id FROM jam_members WHERE code=? ORDER BY joined_at, user_id", (code,))
        if not rest:
            d.x("DELETE FROM jam_rooms WHERE code=?", (code,))
        else:
            room = load_room(gs, code)
            if room and room["host"] == uid:
                room["host"] = new_host = rest[0]["user_id"]
                save_room(gs, room)
    # The leaver keeps listening on their own: same queue and song, back to their own player.
    with ps.user_lock(uid):
        st = ps.load(gs, uid)
        if st.get("context") and st["context"].get("type") == "jam":
            st["context"] = None
            st["version"] += 1
            ps.save(gs, uid, st)
            ps.broadcast(gs, uid, st)
    me = d.one("SELECT display_name, email FROM users WHERE id=?", (uid,))
    remaining = [m["user_id"] for m in members(gs, code)]
    if remaining:
        _toast(gs, remaining, f"{_name(me)} left the Jam")
        if new_host:
            _toast(gs, [new_host], "You're the host of the Jam now")
    core.log_activity(d, uid, "jam_leave", {"code": code})
    publish_info(gs, code, extra_uids=[uid])
    return {"active": False}


def set_control(gs, uid, mode) -> dict:
    if mode not in ("host", "everyone"):
        raise ApiError(422, "bad_value", "control must be host or everyone.")
    code = code_of(gs, uid)
    if not code:
        raise ApiError(404, "no_jam", "You're not in a Jam.")
    with gs.db.tx():
        room = load_room(gs, code)
        if room["host"] != uid:
            raise ApiError(403, "not_host", "Only the host can change who controls the Jam.")
        room["control"] = mode
        save_room(gs, room)
    publish_info(gs, code)
    return info(gs, uid)


# --------------------------------------------------------------------------- player commands inside a Jam
def handle_command(gs, user, sender_id, cmd, a) -> dict | None:
    """Runs a player command for a member of a Jam. Returns the sender's state, or None when the command is not a
    Jam matter (volume, transfer between their own devices) and the normal player should handle it."""
    uid = user["id"]
    if cmd not in JAM_CMDS:
        return None
    code = code_of(gs, uid)
    if not code:
        return None
    t = now()
    if not ps._device(gs, uid, sender_id):
        raise ApiError(400, "unknown_device", "Register this device first (POST /api/devices/register).")
    gs.db.x("UPDATE devices SET last_seen=? WHERE id=?", (t, sender_id))
    if cmd == "repeat":
        raise ApiError(409, "jam_mode", "Repeat is off during a Jam.")
    with ps.user_lock(uid):
        mine = ps.load(gs, uid)
    target = a.get("target_device_id")

    if cmd == "report":
        return _report(gs, user, sender_id, code, mine, a, t)

    # Pressing play on a device that isn't playing for this member, while the Jam plays: start listening here.
    if cmd in ("resume", "toggle"):
        room = load_room(gs, code)
        here = target or sender_id
        if room and room["playing"] and mine["active"] != here and (target or not mine["active"]):
            if target:
                ps._valid_target(gs, uid, target, t)
            st = apply_to_member(gs, uid, room, t, activate=here, force=True)
            return ps.state_out(gs, uid, st, t, user["role"] == "admin")

    notice = None
    with gs.db.tx():
        room = load_room(gs, code)
        if not room:
            return None
        if cmd in TRANSPORT | {"shuffle"} and not can_control(room, uid):
            if cmd == "play":
                cmd, a = "queue_add", _chosen_as_add(gs, uid, a)
                notice = "Added to the Jam's queue. Only the host controls playback."
            else:
                raise ApiError(403, "not_host", "Only the host controls playback in this Jam. You can still add songs.")
        _apply(gs, room, uid, cmd, a, t)
        save_room(gs, room)
    activate = {uid: sender_id} if cmd in ("play", "resume", "toggle") and room["playing"] else None
    fan_out(gs, room, t, activate=activate)
    if notice:
        gs.hub.publish(uid, "toast", {"message": notice, "kind": "info"}, device_id=sender_id)
    with ps.user_lock(uid):
        st = ps.load(gs, uid)
    return ps.state_out(gs, uid, st, t, user["role"] == "admin")


def _chosen_as_add(gs, uid, a) -> dict:
    ids = a.get("track_ids")
    if a.get("context"):
        ids, _title = ps.resolve_context(gs, uid, False, a["context"])
    if not isinstance(ids, list) or not ids:
        raise ApiError(422, "nothing_to_play", "Provide track_ids or a context with tracks.")
    i = core.to_int(a.get("index"), 0) or 0
    i = max(0, min(i, len(ids) - 1))
    return {"track_ids": [ids[i]]}


def _item(room, track_id, uid):
    it = {"qid": room["next_qid"], "track_id": int(track_id), "source": "jam", "by": uid}
    room["next_qid"] += 1
    return it


def _goto(room, idx, t, play=True):
    room["idx"], room["pos"], room["ts"], room["playing"] = idx, 0, t, play


def _advance(room, t):
    if room["idx"] + 1 < len(room["queue"]):
        _goto(room, room["idx"] + 1, t, True)
    else:
        room["pos"], room["ts"], room["playing"] = 0, t, False


def _apply(gs, room, uid, cmd, a, t):
    q = room["queue"]
    if cmd == "shuffle":
        def new_item(_st, track_id, source):
            it = _item(room, track_id, uid)
            it["source"] = source if source == shuffle.SMART_SOURCE else "jam"
            return it
        want = shuffle.parse(a.get("mode", a.get("value")), shuffle.mode_of(room))
        shuffle.set_mode(gs, room, uid, False, want, new_item, MAX_QUEUE)
        return
    if cmd == "play":
        ids = a.get("track_ids")
        if a.get("context"):
            ids, _title = ps.resolve_context(gs, uid, False, a["context"])
        picked = core.to_int(a.get("index"))
        # songs that can't play are dropped without moving the pick to another song
        ids, index, _gone = ps._playable_with_index(gs, uid, False, ids or [], max(0, picked or 0), bool(a.get("context")))
        if not ids:
            raise ApiError(404, "not_found", "No playable tracks.")
        if a.get("shuffle") and picked is None:
            index = secrets.randbelow(len(ids))
        index = max(0, min(index, len(ids) - 1))
        if a.get("shuffle") and shuffle.mode_of(room) == "off":
            room["shuffle"] = "on"
        ids, index = ps.queue_window(ids, index, MAX_QUEUE)
        room["queue"] = shuffle.number([_item(room, i, uid) for i in ids])
        if shuffle.mode_of(room) != "off" and len(ids) > 1:
            first = room["queue"].pop(index)
            room["queue"], index = [first] + shuffle.shuffle_items(gs, room["queue"]), 0
        room["idx"], room["pos"], room["ts"], room["playing"] = index, 0 if _gone else max(0, core.to_int(a.get("position_ms"), 0) or 0), t, True
        return
    if cmd in ("resume", "toggle", "pause"):
        want = {"resume": True, "pause": False, "toggle": not room["playing"]}[cmd]
        if want and not (0 <= room["idx"] < len(q)):
            raise ApiError(409, "nothing_to_play", "The Jam's queue is empty. Add a song first.")
        room["pos"], room["ts"], room["playing"] = live_pos(gs, room, t), t, want
        return
    if cmd == "next":
        _advance(room, t)
        return
    if cmd == "prev":
        if live_pos(gs, room, t) > 3000 or room["idx"] == 0:
            room["pos"], room["ts"] = 0, t
            room["sought"] = True
        else:
            _goto(room, room["idx"] - 1, t, room["playing"])
        return
    if cmd == "seek":
        pos = core.to_int(a.get("position_ms"))
        if pos is None or pos < 0:
            raise ApiError(422, "bad_value", "position_ms must be >= 0.")
        room["pos"], room["ts"] = pos, t
        room["sought"] = True   # a jump someone chose: every member follows it, even a short one
        return
    if cmd == "queue_add":
        ids = ps._visible_ids(gs, uid, a.get("track_ids") or [], False)
        if not ids:
            raise ApiError(404, "not_found", "No valid tracks to add.")
        if len(q) + len(ids) > MAX_QUEUE:
            raise ApiError(422, "queue_full", "The Jam's queue is full.")
        items = [_item(room, i, uid) for i in ids]
        for it in items:
            it["source"] = "queue"
        if not q:
            q.extend(items)
            room["idx"], room["pos"], room["ts"] = 0, 0, t
            return
        at = room["idx"] + 1
        if not a.get("next"):
            # like a personal player (and as the queue shows it): after the songs people already added, in the order
            # they were added, before the rest of the list
            while at < len(q) and q[at].get("source") == "queue":
                at += 1
        q[at:at] = items
        return
    if cmd == "queue_remove":
        qid = core.to_int(a.get("qid"))
        pos = next((i for i, it in enumerate(q) if it["qid"] == qid), None)
        if pos is None:
            raise ApiError(404, "not_found", "qid not in queue.")
        if not can_control(room, uid) and q[pos].get("by") != uid:
            raise ApiError(403, "not_host", "You can remove the songs you added. The host can remove any song.")
        q.pop(pos)
        if pos < room["idx"]:
            room["idx"] -= 1
        elif pos == room["idx"]:
            room["pos"], room["ts"] = 0, t
            if room["idx"] >= len(q):
                room["idx"] = max(0, len(q) - 1)
                room["playing"] = False
        return
    if cmd == "queue_move":
        qid, to = core.to_int(a.get("qid")), core.to_int(a.get("to_index"))
        pos = next((i for i, it in enumerate(q) if it["qid"] == qid), None)
        if pos is None or to is None:
            raise ApiError(404, "not_found", "qid not in queue.")
        cur = q[room["idx"]]["qid"] if 0 <= room["idx"] < len(q) else None
        it = q.pop(pos)
        q.insert(max(0, min(to, len(q))), it)
        if cur is not None:
            room["idx"] = next(i for i, x in enumerate(q) if x["qid"] == cur)
        return
    if cmd == "queue_clear":
        cur = q[room["idx"]] if 0 <= room["idx"] < len(q) else None
        if a.get("added_only"):
            # only the songs people added after this one; the list carries on
            idx = room["idx"]
            room["queue"] = q[:idx + 1] + [it for it in q[idx + 1:] if it.get("source") != "queue"]
            return
        room["queue"] = [cur] if cur else []
        room["idx"] = 0
        return


def _report(gs, user, sender_id, code, mine, a, t):
    uid = user["id"]
    admin = user["role"] == "admin"
    if mine["active"] != sender_id:
        return ps.state_out(gs, uid, mine, t, admin)
    room = load_room(gs, code)
    if not room:
        return ps.state_out(gs, uid, mine, t, admin)
    cur = room["queue"][room["idx"]] if 0 <= room["idx"] < len(room["queue"]) else None
    tid = core.to_int(a.get("track_id"))
    qid = core.to_int(a.get("qid"))
    if qid is not None and cur and cur.get("qid") != qid:
        tid = -1   # about another play of a song queued twice: never moves the Jam on, only puts this device back in step
    if a.get("ended"):
        moved = False
        if cur and (tid is None or tid == cur["track_id"]):
            with gs.db.tx():
                room = load_room(gs, code)
                cur = room["queue"][room["idx"]] if room and 0 <= room["idx"] < len(room["queue"]) else None
                dur = ps._duration(gs, cur["track_id"]) if cur else None
                if cur and (tid is None or tid == cur["track_id"]) and (not dur or live_pos(gs, room, t) >= dur - ENDED_SLACK_MS):
                    _advance(room, t)
                    save_room(gs, room)
                    moved = True
        if moved:
            fan_out(gs, room, t)
        else:
            apply_to_member(gs, uid, room, t)   # this device ran ahead: put it back on the Jam's song
    else:
        rep = core.to_int(a.get("position_ms"))
        if rep is not None and cur and (tid is None or tid == cur["track_id"]) and room["playing"]:
            if abs(rep - live_pos(gs, room, t)) > RESYNC_MS:
                apply_to_member(gs, uid, room, t)
    with ps.user_lock(uid):
        st = ps.load(gs, uid)
    return ps.state_out(gs, uid, st, t, admin)


# --------------------------------------------------------------------------- clock and clean-up
def tick(gs) -> int:
    """Moves on Jams whose song ended with no device reporting it, and closes Jams nobody has been in for hours.
    Safe to run in every process at once."""
    t = now()
    n = 0
    for r in gs.db.q("SELECT code FROM jam_rooms"):
        code = r["code"]
        room = load_room(gs, code)
        if not room:
            continue
        mem = [m["user_id"] for m in members(gs, code)]
        if not mem:
            gs.db.x("DELETE FROM jam_rooms WHERE code=?", (code,))
            continue
        if t - room["updated_at"] > IDLE_EXPIRE_S and not any(_online(gs, u, t) for u in mem):
            for u in mem:
                leave(gs, u)
            continue
        if not room["playing"]:
            continue
        cur = room["queue"][room["idx"]] if 0 <= room["idx"] < len(room["queue"]) else None
        dur = ps._duration(gs, cur["track_id"]) if cur else None
        if not dur:
            continue
        moved = False
        with gs.db.tx():
            room = load_room(gs, code)
            if room and room["playing"] and live_pos_raw(room, t) >= dur + TICK_GRACE_MS:
                _advance(room, t)
                save_room(gs, room)
                moved = True
        if moved:
            fan_out(gs, room, t)
            n += 1
    return n


def live_pos_raw(room, t) -> int:
    pos = room["pos"] + ((t - room["ts"]) * 1000 if room["playing"] else 0)
    return max(0, int(pos))
