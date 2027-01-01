"""Realtime player: devices, SSE pub/sub, authoritative per-user playback state, transfer + remote control."""
from __future__ import annotations

import os
import queue
import random
import re
import threading
import uuid

import core
import shuffle
from core import ApiError, jdump, jload, now

DEVICE_TIMEOUT = 60.0     # active device without heartbeat for this long -> pause + unset (phones on patchy mobile data miss a few)
DRIFT_MS = 4000           # accepted divergence between server-extrapolated and reported position (a song still loading lags)
MAX_DEVICES = 50
LEAVE_GRACE_S = 10.0      # a website tab that says it is closing counts as gone this long after, unless it comes back
STALE_DEVICE_S = 14 * 86400   # devices unseen this long are forgotten when a new one registers
# The web app sends phone / tablet / computer; API clients may use the older web / mobile / desktop names.
DEVICE_TYPES = ("web", "mobile", "desktop", "phone", "tablet", "computer", "tv", "speaker", "other")


# --------------------------------------------------------------------------- pub/sub
class Sub:
    def __init__(self, uid, device_id):
        self.uid, self.device_id = uid, device_id
        self.q: queue.Queue = queue.Queue(maxsize=500)
        self.closed = False


class Hub:
    """In-process pub/sub for the realtime streams, shared with other Songs processes through SQLite.

    Every event is delivered at once to this process's own streams. When a database is attached (attach_db),
    it is also written to `realtime_events`, and each process reads the rows the others wrote (poll_once, a few
    times a second) and delivers them to its own streams. So a listener's phone and laptop see each other, and the
    members of a Jam see each other, even when gunicorn runs several workers and their streams land in different
    processes. A "state" event is not copied (it can be large and is per listener); the reading process rebuilds it
    from the database with `rebuild`, which the app sets."""

    SHARED_MAX_BYTES = 65536
    KEEP_S = 120.0

    def __init__(self):
        self.lock = threading.Lock()
        self.subs: dict[int, list[Sub]] = {}
        self.origin = f"{os.getpid()}-{uuid.uuid4().hex[:8]}"
        self.db = None
        self.last_id = 0
        self.rebuild = None          # callable(uid, event) -> data, for events not copied into the table
        self._trimmed = 0.0

    # ---- shared events between processes
    def attach_db(self, db):
        self.db = db
        try:
            self.last_id = db.one("SELECT IFNULL(MAX(id),0) m FROM realtime_events")["m"]
        except Exception:
            self.db = None

    def _share(self, uid, event, data, device_id):
        if self.db is None:
            return
        try:
            payload = None
            if event != "state":
                payload = jdump(data)
                if len(payload) > self.SHARED_MAX_BYTES:
                    payload = None
            self.db.x("INSERT INTO realtime_events(origin,user_id,device_id,event,data,created_at) VALUES (?,?,?,?,?,?)",
                      (self.origin, uid, device_id, event, payload, now()))
        except Exception:   # realtime is best effort: never fail the request that made the change
            pass

    def poll_once(self) -> int:
        """Delivers events other processes wrote since the last call. Returns how many were delivered."""
        if self.db is None:
            return 0
        rows = self.db.q("SELECT * FROM realtime_events WHERE id>? ORDER BY id LIMIT 500", (self.last_id,))
        n = 0
        for r in rows:
            self.last_id = max(self.last_id, r["id"])
            if r["origin"] == self.origin:
                continue
            uid, ev = r["user_id"], r["event"]
            uids = [uid] if uid is not None else None
            with self.lock:
                if uids is None:
                    uids = list(self.subs.keys())
                uids = [u for u in uids if self.subs.get(u)]
            for u in uids:
                data = jload(r["data"]) if r["data"] is not None else None
                if data is None:
                    if not self.rebuild:
                        continue
                    try:
                        data = self.rebuild(u, ev)
                    except Exception:
                        continue
                    if data is None:
                        continue
                self._deliver(u, ev, data, r["device_id"])
                n += 1
        t = now()
        if t - self._trimmed > 30:
            self._trimmed = t
            try:
                self.db.x("DELETE FROM realtime_events WHERE created_at<?", (t - self.KEEP_S,))
            except Exception:
                pass
        return n

    # ---- local delivery
    def subscribe(self, uid, device_id) -> Sub:
        s = Sub(uid, device_id)
        with self.lock:
            self.subs.setdefault(uid, []).append(s)
        return s

    def unsubscribe(self, s: Sub):
        s.closed = True
        with self.lock:
            lst = self.subs.get(s.uid, [])
            if s in lst:
                lst.remove(s)
            if not lst:
                self.subs.pop(s.uid, None)

    def _deliver(self, uid, event, data, device_id=None):
        with self.lock:
            targets = list(self.subs.get(uid, []))
        for s in targets:
            if device_id is not None and s.device_id != device_id:
                continue
            try:
                s.q.put_nowait((event, data))
            except queue.Full:
                s.closed = True

    def publish(self, uid, event, data, device_id=None):
        self._deliver(uid, event, data, device_id)
        self._share(uid, event, data, device_id)

    def broadcast(self, event, data):
        """Sends an event to every connected device of every listener."""
        with self.lock:
            uids = list(self.subs.keys())
        for uid in uids:
            self._deliver(uid, event, data)
        self._share(None, event, data, None)

    def close_device(self, uid, device_id):
        """Ends this process's streams for a device that said it is leaving (see leave): its stream would otherwise
        count as connected (online) until the next write to the closed socket failed."""
        with self.lock:
            targets = [s for s in self.subs.get(uid, []) if s.device_id == device_id]
        for s in targets:
            s.closed = True
            try:
                s.q.put_nowait(("ping", {"ts": now()}))    # wakes the stream, which then ends
            except queue.Full:
                pass

    def connected_devices(self, uid) -> set:
        with self.lock:
            return {s.device_id for s in self.subs.get(uid, []) if not s.closed}


_locks: dict[int, threading.RLock] = {}
_locks_guard = threading.Lock()


def user_lock(uid) -> threading.RLock:
    with _locks_guard:
        return _locks.setdefault(uid, threading.RLock())


# --------------------------------------------------------------------------- persistence
def load(gs, uid) -> dict:
    d = gs.db
    d.x("INSERT OR IGNORE INTO playback_state(user_id) VALUES (?)", (uid,))
    d.x("INSERT OR IGNORE INTO queue_state(user_id) VALUES (?)", (uid,))
    p = d.one("SELECT * FROM playback_state WHERE user_id=?", (uid,))
    q = d.one("SELECT * FROM queue_state WHERE user_id=?", (uid,))
    return {
        "active": p["active_device_id"], "idx": p["queue_index"], "pos": p["position_ms"], "ts": p["server_ts"] or now(),
        "playing": bool(p["is_playing"]), "volume": p["volume"], "shuffle": {0: "off", 2: "smart"}.get(p["shuffle"] or 0, "on"), "repeat": p["repeat"],
        "context": jload(p["context"]), "version": p["version"], "seek_id": p["seek_id"] if "seek_id" in p.keys() else 0,
        "control_id": p["control_id"] if "control_id" in p.keys() else 0,
        "control_at": p["control_at"] if "control_at" in p.keys() else 0.0,
        "report_sid": p["report_sid"] if "report_sid" in p.keys() else None,
        "report_seq": p["report_seq"] if "report_seq" in p.keys() else 0,
        "queue": jload(q["items"], []), "next_qid": q["next_qid"],
    }


def save(gs, uid, st):
    d = gs.db
    with d.tx():
        d.x("""UPDATE playback_state SET active_device_id=?, queue_index=?, position_ms=?, server_ts=?, is_playing=?, volume=?,
               shuffle=?, repeat=?, context=?, version=?, seek_id=?, control_id=?, control_at=?,
               report_sid=?, report_seq=? WHERE user_id=?""",
            (st["active"], st["idx"], int(st["pos"]), st["ts"], int(st["playing"]), st["volume"], shuffle.as_int(shuffle.mode_of(st)),
             st["repeat"], jdump(st["context"]) if st["context"] else None, st["version"], int(st.get("seek_id") or 0),
             int(st.get("control_id") or 0), float(st.get("control_at") or 0),
             st.get("report_sid"), int(st.get("report_seq") or 0), uid))
        d.x("UPDATE queue_state SET items=?, next_qid=? WHERE user_id=?", (jdump(st["queue"]), st["next_qid"], uid))


def current_item(st):
    if 0 <= st["idx"] < len(st["queue"]):
        return st["queue"][st["idx"]]
    return None


def _duration(gs, track_id):
    if not track_id:
        return None
    r = gs.db.one("SELECT duration_ms FROM tracks WHERE id=?", (track_id,))
    return r["duration_ms"] if r else None


def live_position(st, t, gs=None) -> int:
    pos = st["pos"]
    if st["playing"]:
        pos += (t - st["ts"]) * 1000
    pos = max(0, int(pos))
    if gs is not None:
        it = current_item(st)
        dur = _duration(gs, it["track_id"]) if it else None
        if dur:
            pos = min(pos, dur)
    return pos


def _device(gs, uid, did):
    if not did:
        return None
    return gs.db.one("SELECT * FROM devices WHERE id=? AND user_id=?", (did, uid))


def is_online(gs, row, t, connected=()) -> bool:
    return bool(row and (t - row["last_seen"] <= DEVICE_TIMEOUT or row["id"] in connected))


def check_timeout(gs, uid, st, t) -> bool:
    """If the active device went silent, pause and unset it. Returns True if state changed."""
    if not st["active"]:
        return False
    dev = _device(gs, uid, st["active"])
    if dev and t - dev["last_seen"] <= DEVICE_TIMEOUT:
        return False
    last = dev["last_seen"] if dev else t
    st["pos"] = live_position(st, min(t, max(last, st["ts"])), gs)
    st["playing"] = False
    gone = dev["name"] if dev else "Device"
    st["active"] = None
    st["ts"] = t
    st["version"] += 1
    gs.hub.publish(uid, "toast", {"message": f"{gone} went offline; playback paused.", "kind": "warning"})
    return True


# --------------------------------------------------------------------------- serialization
LIST_OFFLINE_S = 7 * 86400   # offline devices unseen this long are left out of the device list


def devices_out(gs, uid, st, t) -> list[dict]:
    """The devices to show in "Play on". Every online or active device is listed. An offline device is listed
    only if it was seen in the last week and no other listed device has the same name, so old browser tabs
    and reinstalls don't pile up as copies of the same phone or computer."""
    conn = gs.hub.connected_devices(uid)
    rows = gs.db.q("SELECT * FROM devices WHERE user_id=? ORDER BY created_at", (uid,))
    live = [(r, is_online(gs, r, t, conn)) for r in rows]
    shown_names = {(r["name"] or "").strip().casefold() for r, on in live if on or r["id"] == st["active"]}
    keep = set()
    for r, on in sorted(live, key=lambda x: -x[0]["last_seen"]):
        if on or r["id"] == st["active"]:
            keep.add(r["id"])
            continue
        name = (r["name"] or "").strip().casefold()
        if t - r["last_seen"] > LIST_OFFLINE_S or name in shown_names:
            continue
        shown_names.add(name)
        keep.add(r["id"])
    return [{"id": r["id"], "name": r["name"], "type": r["type"], "online": on,
             "volume": r["volume"], "active": r["id"] == st["active"]} for r, on in live if r["id"] in keep]


def state_out(gs, uid, st, t=None, is_admin=False) -> dict:
    t = t or now()
    ids = [i["track_id"] for i in st["queue"]]
    tmap = {x["id"]: x for x in core.tracks_by_ids(gs.db, list(dict.fromkeys(ids)), uid, is_admin)}
    queue_out, new_idx = [], 0
    cur = current_item(st)
    for i, it in enumerate(st["queue"]):
        tr = tmap.get(it["track_id"])
        if not tr:
            continue
        if i == st["idx"]:
            new_idx = len(queue_out)
        e = {"qid": it["qid"], "track": tr, "source": it.get("source", "context")}
        if it.get("o") is not None:
            e["o"] = it["o"]    # the song's place in its list: a device handing its queue back sends it again (shuffle off)
        queue_out.append(e)
    track = tmap.get(cur["track_id"]) if cur else None
    if cur and not track:
        new_idx = min(new_idx, max(0, len(queue_out) - 1))
    return {
        "active_device_id": st["active"], "track": track,
        "position_ms": live_position(st, t, gs) if track else 0, "server_ts": t,
        "is_playing": bool(st["playing"] and track), "volume": st["volume"], "shuffle": shuffle.mode_of(st) != "off", "shuffle_mode": shuffle.mode_of(st), "repeat": st["repeat"],
        "queue": queue_out, "queue_index": new_idx if queue_out else -1, "context": st["context"],
        "devices": devices_out(gs, uid, st, t), "version": st["version"], "seek_id": int(st.get("seek_id") or 0),
        "control_id": int(st.get("control_id") or 0),
    }


def _user_admin(gs, uid) -> bool:
    r = gs.db.one("SELECT role FROM users WHERE id=?", (uid,))
    return bool(r and r["role"] == "admin")


def broadcast(gs, uid, st):
    t = now()
    gs.hub.publish(uid, "state", state_out(gs, uid, st, t, _user_admin(gs, uid)))


def broadcast_devices(gs, uid, st=None):
    st = st or load(gs, uid)
    gs.hub.publish(uid, "devices", devices_out(gs, uid, st, now()))


def get_state(gs, uid, is_admin=False) -> dict:
    with user_lock(uid):
        t = now()
        st = load(gs, uid)
        if check_timeout(gs, uid, st, t):
            save(gs, uid, st)
            broadcast(gs, uid, st)
            broadcast_devices(gs, uid, st)
        return state_out(gs, uid, st, t, is_admin)


def reap_all(gs) -> int:
    n = 0
    for r in gs.db.q("SELECT user_id FROM playback_state WHERE active_device_id IS NOT NULL"):
        uid = r["user_id"]
        with user_lock(uid):
            st = load(gs, uid)
            if check_timeout(gs, uid, st, now()):
                save(gs, uid, st)
                broadcast(gs, uid, st)
                broadcast_devices(gs, uid, st)
                n += 1
    return n


# --------------------------------------------------------------------------- devices
_DEV_ID = re.compile(r"^[A-Za-z0-9_\-]{8,64}$")


def _prune_devices(gs, uid, t):
    """Forget devices that have not been seen for a long time, and make room when the list is full.

    Every browser tab, private window and reinstalled app registers a device, so without this the list
    fills up and new tabs could no longer start the player. Online and active devices are never removed."""
    d = gs.db
    conn = gs.hub.connected_devices(uid)
    active = (d.one("SELECT active_device_id a FROM playback_state WHERE user_id=?", (uid,)) or {"a": None})["a"]
    rows = d.q("SELECT id,last_seen FROM devices WHERE user_id=? ORDER BY last_seen", (uid,))
    gone = [r["id"] for r in rows if r["id"] != active and r["id"] not in conn and t - r["last_seen"] > STALE_DEVICE_S]
    room = len(rows) - len(gone) - (MAX_DEVICES - 1)
    if room > 0:
        for r in rows:
            if room <= 0:
                break
            if r["id"] in gone or r["id"] == active or r["id"] in conn or t - r["last_seen"] <= DEVICE_TIMEOUT:
                continue
            gone.append(r["id"])
            room -= 1
    for did in gone:
        d.x("DELETE FROM devices WHERE id=? AND user_id=?", (did, uid))


def register_device(gs, uid, did, name, typ) -> str:
    d = gs.db
    name = core.clean_str(name, 60) or "Unnamed device"
    typ = typ if typ in DEVICE_TYPES else "other"
    t = now()
    row = d.one("SELECT * FROM devices WHERE id=?", (did,)) if did and _DEV_ID.match(str(did)) else None
    if row and row["user_id"] == uid:
        d.x("UPDATE devices SET name=?, type=?, last_seen=? WHERE id=?", (name, typ, t, did))
        dev_id = did
    else:
        _prune_devices(gs, uid, t)
        if d.one("SELECT COUNT(*) c FROM devices WHERE user_id=?", (uid,))["c"] >= MAX_DEVICES:
            raise ApiError(429, "too_many_devices", "Device limit reached; remove unused devices.")
        dev_id = did if (did and _DEV_ID.match(str(did)) and not row) else uuid.uuid4().hex
        d.x("INSERT INTO devices(id,user_id,name,type,last_seen,created_at) VALUES (?,?,?,?,?,?)", (dev_id, uid, name, typ, t, t))
    broadcast_devices(gs, uid)
    return dev_id


def rename_device(gs, uid, did, name):
    if not _device(gs, uid, did):
        raise ApiError(404, "not_found", "Device not found.")
    gs.db.x("UPDATE devices SET name=? WHERE id=?", (core.clean_str(name, 60) or "Unnamed device", did))
    broadcast_devices(gs, uid)


def delete_device(gs, uid, did):
    with user_lock(uid):
        if not _device(gs, uid, did):
            raise ApiError(404, "not_found", "Device not found.")
        st = load(gs, uid)
        if st["active"] == did:
            t = now()
            st["pos"] = live_position(st, t, gs)
            st["playing"], st["active"], st["ts"] = False, None, t
            st["version"] += 1
            save(gs, uid, st)
            broadcast(gs, uid, st)
        gs.db.x("DELETE FROM devices WHERE id=?", (did,))
        broadcast_devices(gs, uid, st)


def leave(gs, uid, did) -> dict:
    """The device is going away (a website tab closing or reloading). It is treated as last seen long ago, so the usual
    timeout (check_timeout, which the sweeper runs every few seconds) pauses and unsets it LEAVE_GRACE_S from now
    instead of a whole DEVICE_TIMEOUT. Until then other screens kept showing music "playing" on a closed tab, and a
    song picked on the phone was sent to it. A page that is only reloading registers again within the grace time, which
    counts as seen, so its music carries on."""
    with user_lock(uid):
        dev = _device(gs, uid, did)
        if not dev:
            return {"ok": True}
        t = now()
        st = load(gs, uid)
        if st["active"] == did and st["playing"]:
            # check_timeout freezes the position at the last sign of life; make that now, not the last report
            st["pos"] = live_position(st, t, gs)
            st["ts"] = t
            save(gs, uid, st)
        gs.db.x("UPDATE devices SET last_seen=MIN(last_seen, ?) WHERE id=?", (t - DEVICE_TIMEOUT + LEAVE_GRACE_S, did))
    gs.hub.close_device(uid, did)
    return {"ok": True}


def heartbeat(gs, uid, did, pos=None, playing=None, track_id=None, qid=None, control_id=None, rs=None, seq=None) -> dict:
    """The device is online; its position counts only when it is about the song (and queue entry) playing now, so a
    heartbeat sent before a skip and delivered after it can't move the new song to the old one's position. It must
    also come after the last seek, pause or resume (control_id), or it would roll those back."""
    with user_lock(uid):
        dev = _device(gs, uid, did)
        if not dev:
            raise ApiError(404, "unknown_device", "Device is not registered; call /api/devices/register.")
        t = now()
        was_online = t - dev["last_seen"] <= DEVICE_TIMEOUT
        gs.db.x("UPDATE devices SET last_seen=? WHERE id=?", (t, did))
        st = load(gs, uid)
        changed = False
        cur = current_item(st)
        stale = ((track_id is not None and (not cur or cur["track_id"] != track_id))
                 or (qid is not None and cur is not None and cur.get("qid") != qid)
                 or _before_control(st, control_id, t)
                 or _older_report(st, rs, seq))
        if st["active"] == did and (pos is not None or playing is not None) and not stale:
            _note_report(st, rs, seq)
            changed = _apply_report(gs, st, t, pos, playing)
            save(gs, uid, st)
            if changed:
                broadcast(gs, uid, st)
        elif st["active"] and st["active"] != did:
            if check_timeout(gs, uid, st, t):   # someone else's stale active gets reaped opportunistically
                save(gs, uid, st)
                broadcast(gs, uid, st)
        if not was_online:
            broadcast_devices(gs, uid, st)
        return {"ok": True, "active": st["active"] == did}


def _apply_report(gs, st, t, pos, playing) -> bool:
    """Adopt a device-reported position/playing flag. Returns True when clients should be notified."""
    changed = False
    if pos is not None:
        live = live_position(st, t)
        if abs(int(pos) - live) > DRIFT_MS:
            changed = True
        st["pos"] = max(0, int(pos))
        st["ts"] = t
    if playing is not None and bool(playing) != st["playing"]:
        if pos is None:
            st["pos"] = live_position(st, t)
            st["ts"] = t
        st["playing"] = bool(playing)
        changed = True
    elif pos is not None:
        st["ts"] = t
    if changed:
        st["version"] += 1
    return changed


# --------------------------------------------------------------------------- queue helpers
def _new_item(st, track_id, source):
    it = {"qid": st["next_qid"], "track_id": int(track_id), "source": source}
    st["next_qid"] += 1
    return it


def _visible_ids(gs, uid, ids, admin) -> list[int]:
    ids = [int(i) for i in ids if str(i).lstrip("-").isdigit()]
    if not ids:
        return []
    out = set()
    for i in range(0, len(ids), 500):
        ch = ids[i:i + 500]
        ph = ",".join("?" * len(ch))
        out.update(r["id"] for r in gs.db.q(f"SELECT t.id FROM tracks t WHERE t.id IN ({ph}) AND {core.visible_sql(admin)}", ch))
    return [i for i in ids if i in out]


def keep_with_index(raw, keep, index):
    """The items of [raw] that pass [keep], and where the picked occurrence ([index] in raw) ended up. When the picked
    item itself was dropped, the next one that stays is picked instead (or the last), and gone is True so the caller
    starts it from the beginning, not at the old song's position."""
    out, new, gone = [], None, False
    for j, x in enumerate(raw):
        if not keep(x):
            continue
        if new is None and j >= index:
            new, gone = len(out), j != index
        out.append(x)
    if new is None:
        new, gone = max(0, len(out) - 1), True
    return out, new, gone


def _playable_with_index(gs, uid, admin, raw, index, from_context):
    """The playable songs of a play request, keeping the song that was picked (see keep_with_index)."""
    if from_context:
        ids = [int(i) if str(i).lstrip("-").isdigit() else None for i in raw]
        return keep_with_index(ids, lambda i: bool(i), index)
    ids = [int(i) if str(i).lstrip("-").isdigit() else None for i in raw]
    vis = set(_visible_ids(gs, uid, [i for i in ids if i is not None], admin))
    return keep_with_index(ids, lambda i: i is not None and i in vis, index)


def resolve_context(gs, uid, admin, ctx: dict):
    from routes import library, playlists
    typ, cid = ctx.get("type"), ctx.get("id")
    d = gs.db
    vis = core.visible_sql(admin)
    if typ == "album":
        rows = d.q(f"SELECT t.id FROM tracks t WHERE t.album_id=? AND {vis} ORDER BY IFNULL(t.disc_no,1), IFNULL(t.track_no,9999), t.title COLLATE NOCASE, t.id", (core.to_int(cid, -1),))
        title = (d.one("SELECT title FROM albums WHERE id=?", (core.to_int(cid, -1),)) or {"title": "Album"})["title"]
    elif typ == "artist":
        rows = d.q(f"SELECT t.id FROM tracks t JOIN track_artists ta ON ta.track_id=t.id WHERE ta.artist_id=? AND {vis} "
                   "ORDER BY t.album_id, IFNULL(t.disc_no,1), IFNULL(t.track_no,9999), t.id", (core.to_int(cid, -1),))
        title = (d.one("SELECT name FROM artists WHERE id=?", (core.to_int(cid, -1),)) or {"name": "Artist"})["name"]
    elif typ == "playlist":
        ids, title = playlists.playlist_track_ids(gs, uid, core.to_int(cid, -1), admin)
        return ids, title
    elif typ == "likes":
        rows = d.q(f"SELECT t.id FROM likes l JOIN tracks t ON t.id=l.track_id WHERE l.user_id=? AND {vis} ORDER BY l.ts DESC, t.id", (uid,))
        title = "Liked Songs"
    elif typ == "genre":
        rows = d.q(f"SELECT t.id FROM tracks t WHERE EXISTS (SELECT 1 FROM json_each(t.genres) g WHERE g.value=? COLLATE NOCASE) AND {vis} ORDER BY t.title COLLATE NOCASE, t.id", (str(cid),))
        title = str(cid)
    elif typ == "mix":
        ids, title = library.mix_track_ids(gs, uid, str(cid), admin)
        return ids, title
    elif typ == "library":
        # Every published song, A to Z. The play command trims a long list to the queue size around the chosen song.
        rows = d.q(f"SELECT t.id FROM tracks t WHERE {vis} ORDER BY t.title COLLATE NOCASE, t.id")
        title = "All songs"
    else:
        raise ApiError(400, "bad_context", "Unknown context type.")
    return [r["id"] for r in rows], title


def queue_window(ids, index, max_q):
    """Trim a list longer than the queue limit to a window that holds the chosen song,
    with a few songs before it, so playing song 2,500 of a big library still starts that song."""
    max_q = max(1, int(max_q))
    if len(ids) <= max_q:
        return ids, index
    start = min(max(0, index - max_q // 10), len(ids) - max_q)
    return ids[start:start + max_q], index - start


def _sought(st):
    """The position was set on purpose (not by a device's progress report): devices playing should jump to it."""
    st["seek_id"] = int(st.get("seek_id") or 0) + 1
    _controlled(st)


# Older apps don't send control_id: their progress is ignored this long after a seek, pause or resume instead.
LEGACY_CONTROL_GRACE = 3.0


def _controlled(st, t=None):
    """The position or play/pause was set on purpose (seek, play, skip, pause, resume): progress reports made before
    this no longer count. Unlike seek_id, a pause or resume raises it too, and devices don't jump when it changes.
    [t] is given for a change within the same queue entry (seek, pause, resume, restart): only those start the short
    wait for older apps, since their reports after a skip already name the old song and are dropped for that."""
    st["control_id"] = int(st.get("control_id") or 0) + 1
    if t is not None:
        st["control_at"] = t


def _before_control(st, control_id, t) -> bool:
    """A progress report made before the last seek, pause or resume. Devices name the control_id they last saw; for
    an older app that doesn't, a report arriving just after the change is taken as one made before it."""
    cur = int(st.get("control_id") or 0)
    if control_id is not None:
        return int(control_id) < cur
    return cur > 0 and t - float(st.get("control_at") or 0) < LEGACY_CONTROL_GRACE


def _older_report(st, rs, seq) -> bool:
    """A progress report older than one already taken from this report session (a page load or app start): within one
    seek or pause, control_id can't order two heartbeats, this does. A new session starts its own numbering."""
    if not rs or seq is None:
        return False
    return str(rs) == (st.get("report_sid") or "") and int(seq) <= int(st.get("report_seq") or 0)


def _note_report(st, rs, seq):
    if rs and seq is not None:
        st["report_sid"], st["report_seq"] = str(rs)[:64], int(seq)


def _goto(st, idx, t, play=True):
    _sought(st)
    st["idx"] = idx
    st["pos"] = 0
    st["ts"] = t
    st["playing"] = play


def _advance(st, t, natural=False, gs=None, first_qid=None):
    """Move to the next track honouring repeat. natural=True when the track ended by itself.

    first_qid: on a new shuffled round, the entry the device has already started (it preloaded it), kept first so the
    device and the server agree on what plays."""
    n = len(st["queue"])
    if n == 0:
        st["playing"] = False
        _controlled(st, t)
        return
    if natural and st["repeat"] == "one":
        _goto(st, st["idx"], t, True)
    elif st["idx"] + 1 < n:
        _goto(st, st["idx"] + 1, t, True)
    elif st["repeat"] == "all":
        if gs is not None and shuffle.mode_of(st) != "off" and n > 2:
            # a new round in a new order, never starting with the song that just ended
            last = st["queue"][-1]["track_id"]
            st["queue"] = shuffle.shuffle_items(gs, [it for it in st["queue"] if it.get("source") != shuffle.SMART_SOURCE],
                                                avoid_first=last)
            if first_qid is not None:
                at = next((i for i, it in enumerate(st["queue"]) if it["qid"] == first_qid), None)
                if at:
                    st["queue"].insert(0, st["queue"].pop(at))
        _goto(st, 0, t, True)
    else:   # end of queue
        st["pos"], st["ts"], st["playing"] = 0, t, False
        st["idx"] = 0 if natural else st["idx"]
        # stopped on purpose: a heartbeat from before the end (same song, same entry in a one-song queue) must not
        # start it again at its old position
        _controlled(st, t)


# --------------------------------------------------------------------------- commands
CMDS = {"play", "pause", "resume", "toggle", "next", "prev", "seek", "volume", "shuffle", "repeat", "queue_add",
        "queue_remove", "queue_move", "queue_clear", "transfer", "report"}


def command(gs, user, sender_id, cmd, a: dict) -> dict:
    uid = user["id"]
    admin = user["role"] == "admin"
    if cmd not in CMDS:
        raise ApiError(400, "bad_command", f"Unknown command '{cmd}'.")
    import jam
    if cmd in jam.JAM_CMDS and jam.code_of(gs, uid):
        # A member of a Jam: the command changes the Jam, which every member's player follows (jam.py).
        out = jam.handle_command(gs, user, sender_id, cmd, a)
        if out is not None:
            return out
    with user_lock(uid):
        t = now()
        sender = _device(gs, uid, sender_id)
        if not sender:
            raise ApiError(400, "unknown_device", "Register this device first (POST /api/devices/register).")
        gs.db.x("UPDATE devices SET last_seen=? WHERE id=?", (t, sender_id))
        st = load(gs, uid)
        timed_out = check_timeout(gs, uid, st, t)
        before_active = st["active"]
        remote = bool(st["active"] and st["active"] != sender_id)
        notify = True
        if cmd == "report":
            # a stale report changes nothing, but a reaped device (above) still has to reach every screen
            notify = _cmd_report(gs, st, uid, sender_id, a, t) or timed_out
        else:
            _dispatch(gs, st, uid, admin, sender_id, cmd, a, t)
            if remote and cmd != "transfer":
                core.log_activity(gs.db, uid, "remote_command", {"cmd": cmd, "from": sender_id, "to": st["active"]})
            if cmd == "transfer":
                core.log_activity(gs.db, uid, "device_transfer", {"from": before_active, "to": st["active"]})
        if autoplay_fill(gs, st, uid, admin, t):
            notify = True
        if notify:
            st["version"] += 1
        save(gs, uid, st)
        if notify:
            broadcast(gs, uid, st)
            if st["active"] != before_active:
                broadcast_devices(gs, uid, st)
            if st["active"] and sender_id != st["active"] and cmd != "report":
                gs.hub.publish(uid, "device_command", {"cmd": cmd, "args": {k: v for k, v in a.items() if k not in ("device_id", "cmd")},
                                                       "from_device_id": sender_id}, device_id=st["active"])
        if cmd == "report" and not notify and not a.get("ended") and core.to_int(a.get("known_version")) == st["version"]:
            # A routine progress report from a device that already has this state: answer with a few numbers instead
            # of the whole queue. With a long queue the full answer is about half a kilobyte per song, and a phone
            # reports every 5 seconds, which came to around 100 MB an hour of mobile data for a 300-song queue.
            return report_ack(gs, st, t)
        return state_out(gs, uid, st, t, admin)


def report_ack(gs, st, t) -> dict:
    """The short answer to a progress report when nothing changed (see command)."""
    return {"unchanged": True, "version": st["version"], "server_ts": t,
            "position_ms": live_position(st, t, gs) if current_item(st) else 0, "is_playing": bool(st["playing"]),
            "active_device_id": st["active"], "seek_id": int(st.get("seek_id") or 0), "control_id": int(st.get("control_id") or 0)}


# --------------------------------------------------------------------------- autoplay
AUTOPLAY_BATCH = 10


AUTOPLAY_AFTER_CLEAR_MS = 30_000   # after Clear queue, Autoplay waits for the last 30 s of the song playing


def autoplay_on(gs, uid) -> bool:
    """The listener's "Autoplay" setting (Settings > Playback); on unless they turned it off."""
    r = gs.db.one("SELECT value FROM user_settings WHERE user_id=?", (uid,))
    s = core.jload(r["value"], {}) if r else {}
    return s.get("autoplay", True) is not False if isinstance(s, dict) else True


def autoplay_ids(gs, uid, admin, st, n=AUTOPLAY_BATCH, rnd=random) -> list[int]:
    """Songs to play after the queue: by the same artists or in the same genres as what was queued, then anything,
    leaving out songs already in the queue and songs heard in the last three hours."""
    d, vis = gs.db, core.visible_sql(admin)
    in_queue = {it["track_id"] for it in st["queue"]}
    seeds = [it["track_id"] for it in st["queue"] if it.get("source") != "autoplay"][-8:] or [it["track_id"] for it in st["queue"]][-8:]
    recent = {r["track_id"] for r in d.q("SELECT DISTINCT track_id FROM play_history WHERE user_id=? AND ts>?", (uid, now() - 3 * 3600))}
    skip = in_queue | recent
    score: dict[int, float] = {}
    if seeds:
        marks = ",".join("?" * len(seeds))
        for r in d.q(f"""SELECT t.id FROM tracks t JOIN track_artists ta ON ta.track_id=t.id
                         WHERE ta.artist_id IN (SELECT artist_id FROM track_artists WHERE track_id IN ({marks})) AND {vis} LIMIT 300""", seeds):
            score[r["id"]] = score.get(r["id"], 0) + 3
        for r in d.q(f"""SELECT DISTINCT t.id FROM tracks t, json_each(t.genres) g
                         WHERE g.value COLLATE NOCASE IN (SELECT g2.value FROM tracks t2, json_each(t2.genres) g2 WHERE t2.id IN ({marks}))
                         AND {vis} LIMIT 300""", seeds):
            score[r["id"]] = score.get(r["id"], 0) + 2
        for r in d.q(f"""SELECT t.id FROM tracks t WHERE t.album_id IN (SELECT album_id FROM tracks WHERE id IN ({marks}) AND album_id IS NOT NULL)
                         AND {vis} LIMIT 300""", seeds):
            score[r["id"]] = score.get(r["id"], 0) + 1
    ranked = sorted((i for i in score if i not in skip), key=lambda i: score[i] + rnd.random() * 2, reverse=True)
    out = ranked[:n]
    if len(out) < n:                       # a small or untagged library: fill up with any other songs
        have = skip | set(out)
        for r in d.q(f"SELECT t.id FROM tracks t WHERE {vis} ORDER BY RANDOM() LIMIT ?", (n * 4 + len(have),)):
            if r["id"] not in have:
                out.append(r["id"])
                have.add(r["id"])
                if len(out) >= n:
                    break
    if len(out) < n and recent:            # still short: songs heard lately are better than silence
        for i in recent:
            if i not in in_queue and i not in out:
                out.append(i)
                if len(out) >= n:
                    break
    return out


def autoplay_fill(gs, st, uid, admin, t) -> bool:
    """When the last song in the queue starts, add similar songs after it, so playback carries on and the device can
    preload the next one. Only with repeat off, while playing, and when the listener has Autoplay on."""
    q = st["queue"]
    if not q or st["repeat"] != "off" or not st["playing"] or st["idx"] != len(q) - 1:
        return False
    if (st.get("context") or {}).get("type") == "jam":   # a Jam's queue belongs to the Jam (jam.py)
        return False
    if not autoplay_on(gs, uid):
        return False
    cur = current_item(st)
    if cur and cur.get("autoplay_hold"):
        dur = _duration(gs, cur["track_id"]) or 0
        if dur <= 0 or dur - live_position(st, t, gs) > AUTOPLAY_AFTER_CLEAR_MS:
            return False
    max_q = int(core.get_setting(gs.db, "max_queue") or 2000)
    room = max_q - len(q)
    if room <= 0:
        drop = min(st["idx"], AUTOPLAY_BATCH)  # a full queue: let go of the oldest songs already played
        if drop <= 0:
            return False
        del q[:drop]
        st["idx"] -= drop
        room = drop
    ids = autoplay_ids(gs, uid, admin, st, n=min(AUTOPLAY_BATCH, room))
    if not ids:
        return False
    q.extend(_new_item(st, i, "autoplay") for i in ids)
    return True


def _take_over(gs, st, uid, target, t):
    """Make `target` the active device, preserving the live position."""
    if st["active"] == target:
        return
    st["pos"] = live_position(st, t, gs)
    st["ts"] = t
    st["active"] = target


REACHABLE_S = 20.0   # a playing device sends something every 5 to 8 s


def _reachable(gs, uid, did, t) -> bool:
    """The playing device was heard from lately. Stricter than online: a song picked on another device ("follow_active")
    must not go to a tab that was just closed, which counts as online for a minute."""
    dev = _device(gs, uid, did)
    return bool(dev and t - dev["last_seen"] <= REACHABLE_S)


def _valid_target(gs, uid, target, t, require_online=True):
    dev = _device(gs, uid, target)
    if not dev:
        raise ApiError(404, "unknown_device", "Target device not found.")
    if require_online and not is_online(gs, dev, t, gs.hub.connected_devices(uid)):
        raise ApiError(409, "device_offline", "Target device is offline.")
    return dev


def _dispatch(gs, st, uid, admin, sender, cmd, a, t):
    max_q = int(core.get_setting(gs.db, "max_queue") or 2000)
    target = a.get("target_device_id")
    if cmd == "play":
        ids = a.get("track_ids")
        ctx = None
        if a.get("context"):
            ids, title = resolve_context(gs, uid, admin, a["context"])
            ctx = {"type": a["context"].get("type"), "id": a["context"].get("id"), "title": title}
        if not isinstance(ids, list) or not ids:
            raise ApiError(422, "nothing_to_play", "Provide track_ids or a context with tracks.")
        # The index points into the list as sent; songs that can't play are dropped without moving the pick.
        picked = core.to_int(a.get("index"))
        # A device back online hands over its queue: which songs were added to the queue ("sources") and each song's
        # place in its list ("orders"), lined up with track_ids, so Clear queue and shuffle off still work after it.
        sources, orders = a.get("sources"), a.get("orders")
        meta = None
        if not a.get("context") and (isinstance(sources, list) or isinstance(orders, list)):
            meta = [((sources[k] if isinstance(sources, list) and k < len(sources) else None),
                     (core.to_int(orders[k]) if isinstance(orders, list) and k < len(orders) else None), tid)
                    for k, tid in enumerate(ids)]
            vis = set(_visible_ids(gs, uid, [m[2] for m in meta if str(m[2]).lstrip("-").isdigit()], admin))
            meta, index, gone = keep_with_index(meta, lambda m: str(m[2]).lstrip("-").isdigit() and int(m[2]) in vis, max(0, picked or 0))
            ids = [int(m[2]) for m in meta]
        else:
            ids, index, gone = _playable_with_index(gs, uid, admin, ids, max(0, picked or 0), bool(a.get("context")))
        if not ids:
            raise ApiError(404, "not_found", "No playable tracks.")
        if a.get("keep_order"):
            # the device's own repeat and shuffle come with its queue
            if a.get("repeat") in ("off", "all", "one"):
                st["repeat"] = a["repeat"]
            if a.get("shuffle_mode") is not None:
                st["shuffle"] = shuffle.parse(a.get("shuffle_mode"), shuffle.mode_of(st))
        if a.get("shuffle"):
            # "Shuffle" buttons: turn shuffle on (keeping Smart Shuffle if it's on) and start from a random song
            # unless one was picked.
            if shuffle.mode_of(st) == "off":
                st["shuffle"] = "on"
            if picked is None:
                index, gone = random.randrange(len(ids)), False
        index = max(0, min(index, len(ids) - 1))
        if meta is not None:
            start_at = 0
            if len(meta) > max_q:
                # The window's offset comes from the index; searching for the first matching run of ids picks the
                # wrong place when the list repeats (A, B, A, B...), and with it the wrong sources and orders.
                ids, index2 = queue_window(ids, index, max_q)
                start_at = index - index2
                meta, index = meta[start_at:start_at + len(ids)], index2
            items = []
            for src, o, tid in meta:
                it = _new_item(st, tid, "queue" if src == "queue" else "context")
                if o is not None:
                    it["o"] = o
                items.append(it)
            st["queue"] = shuffle.number(items)
        else:
            ids, index = queue_window(ids, index, max_q)
            st["queue"] = shuffle.number([_new_item(st, i, "context") for i in ids])
        st["context"] = ctx
        mode = shuffle.mode_of(st)
        if mode != "off" and len(ids) > 1 and not a.get("keep_order"):
            cur = st["queue"].pop(index)
            st["queue"] = [cur] + shuffle.shuffle_items(gs, st["queue"])
            index = 0
        if mode == "smart" and len(ids) > 1:
            st["idx"] = index
            shuffle.add_smart(gs, st, uid, admin, _new_item, max_q)
        start = 0 if gone else max(0, core.to_int(a.get("position_ms"), 0) or 0)
        st["idx"], st["pos"], st["ts"], st["playing"] = index, start, t, True
        _sought(st)
        if target:
            _valid_target(gs, uid, target, t)
            st["active"] = target
        elif not st["active"] or (a.get("follow_active") and st["active"] != sender and not _reachable(gs, uid, st["active"], t)):
            st["active"] = sender
        return
    if cmd in ("resume", "toggle", "pause"):
        if target and target != st["active"] and cmd != "pause":
            _valid_target(gs, uid, target, t)
            _take_over(gs, st, uid, target, t)
        want = {"resume": True, "pause": False, "toggle": not st["playing"]}[cmd]
        if want:
            if not current_item(st):
                raise ApiError(409, "nothing_to_play", "Queue is empty.")
            if not st["active"]:     # offline takeover: the sender continues where the dead device stopped
                st["active"] = sender
            st["pos"], st["ts"], st["playing"] = live_position(st, t, gs), t, True
        else:
            st["pos"], st["ts"], st["playing"] = live_position(st, t, gs), t, False
        _controlled(st, t)
        return
    if cmd == "next":
        _advance(st, t, gs=gs)
        return
    if cmd == "prev":
        if live_position(st, t, gs) > 3000 or st["idx"] == 0 and st["repeat"] != "all":
            st["pos"], st["ts"] = 0, t
            _sought(st)
            st["control_at"] = t
        else:
            _goto(st, (st["idx"] - 1) % max(1, len(st["queue"])), t, st["playing"])
        return
    if cmd == "seek":
        pos = core.to_int(a.get("position_ms"))
        if pos is None or pos < 0:
            raise ApiError(422, "bad_value", "position_ms must be >= 0.")
        st["pos"], st["ts"] = pos, t
        _sought(st)
        st["control_at"] = t
        return
    if cmd == "volume":
        v = core.to_int(a.get("value"))
        if v is None or not 0 <= v <= 100:
            raise ApiError(422, "bad_value", "value must be 0-100.")
        tgt = target or st["active"] or sender
        _valid_target(gs, uid, tgt, t, require_online=False)
        gs.db.x("UPDATE devices SET volume=? WHERE id=?", (v, tgt))
        if tgt == st["active"] or not st["active"]:
            st["volume"] = v
        return
    if cmd == "shuffle":
        # "mode": off | on | smart. Older apps send "value": true/false.
        want = shuffle.parse(a.get("mode", a.get("value")), shuffle.mode_of(st))
        shuffle.set_mode(gs, st, uid, admin, want, _new_item, max_q)
        return
    if cmd == "repeat":
        if a.get("value") not in ("off", "all", "one"):
            raise ApiError(422, "bad_value", "value must be off|all|one.")
        st["repeat"] = a["value"]
        return
    if cmd == "queue_add":
        ids = _visible_ids(gs, uid, a.get("track_ids") or [], admin)
        if not ids:
            raise ApiError(404, "not_found", "No valid tracks to add.")
        if len(st["queue"]) + len(ids) > max_q:
            raise ApiError(422, "queue_full", "Queue is full.")
        items = [_new_item(st, i, "queue") for i in ids]
        if st["queue"]:
            at = st["idx"] + 1
            if not a.get("next"):   # after earlier user-queued items, but before the rest of the playing context
                while at < len(st["queue"]) and st["queue"][at].get("source") == "queue":
                    at += 1
            st["queue"][at:at] = items
        else:
            st["queue"].extend(items)
        return
    if cmd == "queue_remove":
        qid = core.to_int(a.get("qid"))
        pos = next((i for i, it in enumerate(st["queue"]) if it["qid"] == qid), None)
        if pos is None:
            raise ApiError(404, "not_found", "qid not in queue.")
        st["queue"].pop(pos)
        if pos < st["idx"]:
            st["idx"] -= 1
        elif pos == st["idx"]:
            st["pos"], st["ts"] = 0, t
            if st["idx"] >= len(st["queue"]):
                st["idx"] = max(0, len(st["queue"]) - 1)
                st["playing"] = False
        return
    if cmd == "queue_move":
        qid, to = core.to_int(a.get("qid")), core.to_int(a.get("to_index"))
        pos = next((i for i, it in enumerate(st["queue"]) if it["qid"] == qid), None)
        if pos is None or to is None:
            raise ApiError(404, "not_found", "qid not in queue.")
        cur_qid = current_item(st)["qid"] if current_item(st) else None
        it = st["queue"].pop(pos)
        to = max(0, min(to, len(st["queue"])))
        st["queue"].insert(to, it)
        if cur_qid is not None:
            st["idx"] = next(i for i, x in enumerate(st["queue"]) if x["qid"] == cur_qid)
        return
    if cmd == "queue_clear" and a.get("added_only"):
        # "Clear queue": only the songs someone added; the album or playlist carries on after them
        st["queue"] = st["queue"][:st["idx"] + 1] + [it for it in st["queue"][st["idx"] + 1:] if it.get("source") != "queue"]
        return
    if cmd == "queue_clear":
        cur = current_item(st)
        st["queue"] = [cur] if cur else []
        st["idx"] = 0
        # A cleared queue stays empty while this song plays; Autoplay adds songs only near its end.
        if cur:
            cur["autoplay_hold"] = True
        return
    if cmd == "transfer":
        tgt = target or a.get("device_id_to")
        if not tgt:
            raise ApiError(422, "bad_value", "target_device_id required.")
        _valid_target(gs, uid, tgt, t)
        _take_over(gs, st, uid, tgt, t)
        return


def _follow_completion(gs, st, a, t):
    """The playing song ended on the device: move on as it did. Moving to another entry that keeps playing doesn't raise
    control_id (late reports about the old entry are already told apart by their qid), so two short songs ending one
    after the other are both followed; staying on the same entry (Repeat One) or stopping at the end raises it."""
    before = current_item(st)
    before_qid, before_ctl = (before or {}).get("qid"), int(st.get("control_id") or 0)
    # The device names the queue entry it moved on to (it may have preloaded it already); follow it when it is in
    # the queue, so server and device agree on what is playing. Without one, take the natural next track.
    nq = core.to_int(a.get("next_qid"))
    at = next((i for i, it in enumerate(st["queue"]) if it["qid"] == nq), None) if nq is not None else None
    if at is not None and at > st["idx"]:
        _goto(st, at, t, True)
    elif at is not None and not (st["repeat"] == "one" and at == st["idx"]):
        # back to the start: a new round (Repeat all), shuffled again when shuffle is on, starting with that entry
        _advance(st, t, natural=True, gs=gs, first_qid=nq)
    elif at is not None:
        _goto(st, at, t, True)
    else:
        _advance(st, t, natural=True, gs=gs)
    after = current_item(st)
    if st["playing"] and after is not None and after.get("qid") != before_qid:
        st["control_id"] = before_ctl


def _cmd_report(gs, st, uid, sender, a, t) -> bool:
    """Device progress/ended report. Only the active device is authoritative."""
    if st["active"] != sender:
        return False
    cur = current_item(st)
    tid = core.to_int(a.get("track_id"))
    if tid is not None and (not cur or cur["track_id"] != tid):
        return False    # stale report from before a skip
    qid = core.to_int(a.get("qid"))
    if qid is not None and cur and cur.get("qid") != qid:
        return False    # about another play of the same song (a song queued twice): stale too
    ctl = core.to_int(a.get("control_id"))
    if a.get("ended") and ctl is not None and _before_control(st, ctl, t):
        # The song ended before a seek, pause or skip the device hadn't heard of yet (from another device, or one it
        # sent itself): that command wins, the queue stays put, and the device follows the state it gets back. An app
        # that sends no control_id keeps the old rule: its song ending always moves on.
        return False
    if a.get("ended"):
        _follow_completion(gs, st, a, t)
        return True
    if _before_control(st, ctl, t):
        return False    # made before the last seek, pause or resume
    rs, seq = a.get("rs"), core.to_int(a.get("seq"))
    if _older_report(st, rs, seq):
        return False    # older than a report already taken from this device
    _note_report(st, rs, seq)
    return _apply_report(gs, st, t, core.to_int(a.get("position_ms")), a.get("is_playing") if "is_playing" in a else None) and True
