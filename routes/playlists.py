"""Playlists: manual (float-ordered), smart (rule based), M3U import/export."""
from __future__ import annotations

import datetime
import hashlib
import random
import re

from flask import Blueprint, Response, g, jsonify, request

import core
from auth import login_required, is_admin
from core import ApiError, body, db, jdump, jload, now, tracks_out, visible_sql

bp = Blueprint("playlists", __name__)

MAX_PLAYLISTS = 500
MAX_PL_TRACKS = 20000
SMART_MAX = 1000
GAP = 1e-7  # below this neighbours are re-spaced

SMART_FIELDS = {"genre", "artist", "album", "year", "liked", "title", "plays", "added_days", "duration", "last_played_days"}
SMART_OPS = {"is", "not", "contains", "gt", "lt", "gte", "lte", "between"}
SMART_SORTS = {"random", "recent", "plays", "title", "year", "artist", "popular"}


def _uid():
    return g.user["id"]


# --------------------------------------------------------------------------- smart rules
def validate_rules(r):
    if r is None:
        return None
    if not isinstance(r, dict):
        raise ApiError(422, "bad_rules", "rules must be an object.")
    match = r.get("match", "all")
    if match not in ("all", "any"):
        raise ApiError(422, "bad_rules", "match must be 'all' or 'any'.")
    conds = []
    for c in r.get("conditions") or []:
        if not isinstance(c, dict) or c.get("field") not in SMART_FIELDS:
            raise ApiError(422, "bad_rules", "Unknown rule field.")
        op = c.get("op") or ("is" if c["field"] in ("genre", "artist", "album", "liked") else "contains")
        if op not in SMART_OPS:
            raise ApiError(422, "bad_rules", "Unknown rule operator.")
        conds.append({"field": c["field"], "op": op, "value": c.get("value")})
    if len(conds) > 20:
        raise ApiError(422, "bad_rules", "Too many rules.")
    limit = core.to_int(r.get("limit"), 50) or 50
    sort = r.get("sort") or "random"
    if sort not in SMART_SORTS:
        raise ApiError(422, "bad_rules", "Unknown sort.")
    return {"match": match, "conditions": conds, "limit": max(1, min(SMART_MAX, limit)), "sort": sort}


def _num(v):
    try:
        return float(v)
    except (TypeError, ValueError):
        return None


def _cond_sql(c, uid):
    f, op, v = c["field"], c["op"], c["value"]
    cmp_ = {"is": "=", "not": "!=", "gt": ">", "lt": "<", "gte": ">=", "lte": "<="}
    sv = "" if v is None else str(v).strip()
    like = "%" + sv.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%"
    if f == "liked":
        yes = str(v).lower() in ("1", "true", "yes", "on", "") if v is not None else True
        if op == "not":
            yes = not yes
        s = "EXISTS (SELECT 1 FROM likes l WHERE l.track_id=t.id AND l.user_id=?)"
        return (s if yes else "NOT " + s), [uid]
    if f == "genre":
        if op in ("is", "not"):
            s = "EXISTS (SELECT 1 FROM json_each(t.genres) j WHERE j.value=? COLLATE NOCASE)"
            return (s if op == "is" else "NOT " + s), [sv]
        return "EXISTS (SELECT 1 FROM json_each(t.genres) j WHERE j.value LIKE ? ESCAPE '\\')", [like]
    if f in ("artist", "album", "title"):
        sub = {"artist": "EXISTS (SELECT 1 FROM track_artists ta JOIN artists a ON a.id=ta.artist_id WHERE ta.track_id=t.id AND a.name {})",
               "album": "EXISTS (SELECT 1 FROM albums al WHERE al.id=t.album_id AND al.title {})",
               "title": "t.title {}"}[f]
        if op in ("is", "not"):
            s = sub.format("=? COLLATE NOCASE")
            return (s if op == "is" else "NOT (" + s + ")"), [sv]
        return sub.format("LIKE ? ESCAPE '\\'"), [like]
    # numeric fields
    col = {"year": "t.year", "duration": "t.duration_ms",
           "plays": "(SELECT COUNT(*) FROM play_history p WHERE p.track_id=t.id AND p.user_id=?)"}.get(f)
    pre = [uid] if f == "plays" else []
    if f in ("added_days", "last_played_days"):
        # "lte 30" = within the last 30 days; "gt 30" = longer ago than that (never played counts as long ago).
        when, pre = (("t.published_at", []) if f == "added_days" else
                     ("COALESCE((SELECT MAX(p.ts) FROM play_history p WHERE p.track_id=t.id AND p.user_id=?),0)", [uid]))
        if op == "between":
            lo, hi = (v if isinstance(v, (list, tuple)) and len(v) == 2 else (None, None))
            a, b = _num(lo), _num(hi)
            if a is None or b is None:
                return "0", []
            a, b = min(a, b), max(a, b)
            return f"{when} BETWEEN ? AND ?", [*pre, now() - b * 86400, now() - a * 86400]
        cutoff = now() - (_num(v) or 0) * 86400
        return (f"{when}<?" if op in ("gt", "gte", "not") else f"{when}>=?"), [*pre, cutoff]
    if op == "between":
        lo, hi = (v if isinstance(v, (list, tuple)) and len(v) == 2 else (None, None))
        a, b = _num(lo), _num(hi)
        if a is None or b is None:
            return "0", []
        if f == "duration":
            a, b = a * 1000, b * 1000   # rule values in seconds, like the single-value rules below
        return f"{col} BETWEEN ? AND ?", [*pre, a, b]
    if op == "contains":
        op = "is"
    n = _num(v)
    if n is None:
        return "0", []
    if f == "duration":
        n *= 1000   # rule value in seconds
    return f"{col} {cmp_[op]} ?", [*pre, n]


def smart_track_ids(d, uid, rules, admin=False, limit=None, seed=None) -> list[int]:
    """Track ids for a smart playlist. A "random" sort is shuffled once a day per playlist (`seed`), so the page,
    the queue and downloads agree: tapping the fifth song plays the fifth song."""
    vis = visible_sql(admin)
    rules = validate_rules(rules) or {"match": "all", "conditions": [], "limit": 50, "sort": "random"}
    parts, params = [], []
    for c in rules["conditions"]:
        s, p = _cond_sql(c, uid)
        parts.append("(" + s + ")")
        params += p
    joiner = " AND " if rules["match"] == "all" else " OR "
    cond = joiner.join(parts) if parts else "1"
    if rules["sort"] == "popular":
        # everyone's plays of the last 90 days, a like counting as three plays (Songs picks' Top Hits)
        return [r["id"] for r in d.q(
            "SELECT t.id FROM tracks t "
            "LEFT JOIN (SELECT track_id, COUNT(*) n FROM play_history WHERE ts>=? GROUP BY track_id) ph ON ph.track_id=t.id "
            "LEFT JOIN (SELECT track_id, COUNT(*) n FROM likes GROUP BY track_id) lk ON lk.track_id=t.id "
            f"WHERE {vis} AND ({cond}) ORDER BY COALESCE(ph.n,0)+3*COALESCE(lk.n,0) DESC, t.published_at DESC, t.id LIMIT ?",
            [now() - 90 * 86400, *params, min(limit or rules["limit"], rules["limit"])])]
    order = {"random": "random()", "recent": "t.published_at DESC", "title": "t.title COLLATE NOCASE", "year": "t.year DESC",
             "artist": "(SELECT a.name FROM artists a WHERE a.id=t.artist_id) COLLATE NOCASE",
             "plays": "(SELECT COUNT(*) FROM play_history p WHERE p.track_id=t.id AND p.user_id=?) DESC"}[rules["sort"]]
    if rules["sort"] == "plays":
        params = [*params, uid]
    lim = min(limit or rules["limit"], rules["limit"])
    if rules["sort"] == "random":
        ids = [r["id"] for r in d.q(f"SELECT t.id FROM tracks t WHERE {vis} AND ({cond}) ORDER BY t.id", params)]
        day = datetime.date.today().isoformat()
        random.Random(hashlib.sha256(f"{uid}|{seed}|{day}".encode()).hexdigest()).shuffle(ids)
        return ids[:lim]
    return [r["id"] for r in d.q(f"SELECT t.id FROM tracks t WHERE {vis} AND ({cond}) ORDER BY {order}, t.id LIMIT ?", [*params, lim])]


# --------------------------------------------------------------------------- access + serialisation
def is_member(d, p, uid) -> bool:
    """Whether uid joined this collaborative playlist (the owner is not a member)."""
    return bool(p["collaborative"]) and bool(d.one("SELECT 1 FROM playlist_members WHERE playlist_id=? AND user_id=?", (p["id"], uid)))


def _get_pl(d, pid, uid, write=False, songs=False):
    """The playlist, if uid may see it (write=False) or change it (write=True). songs=True: a change to its songs,
    which people who joined a collaborative playlist may make too; renaming, sharing and deleting stay the owner's."""
    p = d.one("SELECT * FROM playlists WHERE id=?", (pid,))
    if not p:
        raise ApiError(404, "not_found", "Playlist not found.")
    if p["user_id"] == uid:
        return p
    member = is_member(d, p, uid)
    if write and not (songs and member):
        raise ApiError(404, "not_found", "Playlist not found.")
    if not write and not (p["is_public"] or member):
        raise ApiError(404, "not_found", "Playlist not found.")
    return p


def _entries(d, pid, admin):
    return d.q(f"SELECT pt.id eid, pt.position, pt.added_at, t.* FROM playlist_tracks pt JOIN tracks t ON t.id=pt.track_id "
               f"WHERE pt.playlist_id=? AND {visible_sql(admin)} ORDER BY pt.position, pt.id", (pid,))


def playlist_track_ids(gs, uid, pid, admin=False):
    d = gs.db
    p = _get_pl(d, pid, uid)
    if p["rules"]:
        return smart_track_ids(d, p["user_id"], jload(p["rules"]), admin, seed=p["id"]), p["name"]
    return [r["id"] for r in _entries(d, pid, admin)], p["name"]


def _pl_out(d, p, admin, uid):
    rules = jload(p["rules"])
    if rules:
        ids = smart_track_ids(d, p["user_id"], rules, admin, seed=p["id"])
        n = len(ids)
        dur = sum(r["duration_ms"] or 0 for r in d.q("SELECT duration_ms FROM tracks WHERE id IN (%s)" % ",".join("?" * len(ids)), ids)) if ids else 0
        cov = None
        if p["cover_id"] is None and ids:
            r = d.one("SELECT cover_id FROM tracks WHERE id IN (%s) AND cover_id IS NOT NULL LIMIT 1" % ",".join("?" * len(ids)), ids)
            cov = r["cover_id"] if r else None
    else:
        r = d.one(f"SELECT COUNT(*) n, COALESCE(SUM(t.duration_ms),0) dur FROM playlist_tracks pt JOIN tracks t ON t.id=pt.track_id "
                  f"WHERE pt.playlist_id=? AND {visible_sql(admin)}", (p["id"],))
        n, dur = r["n"], r["dur"]
        c = d.one(f"SELECT t.cover_id FROM playlist_tracks pt JOIN tracks t ON t.id=pt.track_id WHERE pt.playlist_id=? AND {visible_sql(admin)} "
                  "AND t.cover_id IS NOT NULL ORDER BY pt.position LIMIT 1", (p["id"],)) if p["cover_id"] is None else None
        cov = c["cover_id"] if c else None
    featured = bool(p["featured"])
    # Songs picks belong to an admin's account but to nobody's library: they are never "mine"
    mine = p["user_id"] == uid and not featured
    collab = bool(p["collaborative"])
    member = collab and not mine and is_member(d, p, uid)
    extra = {}
    if not mine and not collab:
        owner = d.one("SELECT display_name, email FROM users WHERE id=?", (p["user_id"],))
        extra["owner_name"] = "Songs" if featured else ((owner["display_name"] or owner["email"].split("@")[0]) if owner else None)
        extra["saved"] = bool(d.one("SELECT 1 FROM playlist_saves WHERE user_id=? AND playlist_id=?", (uid, p["id"])))
    if collab:
        owner = d.one("SELECT display_name, email, avatar_id FROM users WHERE id=?", (p["user_id"],))
        extra = {"member_count": d.one("SELECT COUNT(*) c FROM playlist_members WHERE playlist_id=?", (p["id"],))["c"],
                 "owner_name": (owner["display_name"] or owner["email"].split("@")[0]) if owner else None,
                 "owner_avatar_id": owner["avatar_id"] if owner else None}
        if mine or member:
            # the people who add songs, for the faces on the playlist's header
            extra["members"] = [{"id": m["id"], "name": (m["display_name"] or m["email"].split("@")[0]), "avatar_id": m["avatar_id"]}
                                for m in d.q("SELECT u.id, u.display_name, u.email, u.avatar_id FROM playlist_members pm "
                                             "JOIN users u ON u.id=pm.user_id WHERE pm.playlist_id=? ORDER BY pm.joined_at LIMIT 20",
                                             (p["id"],))]
        if mine or member:
            extra["invite_code"] = p["invite_code"]
    return {**extra, "id": p["id"], "name": p["name"], "title": p["name"], "description": p["description"],
            "collaborative": collab, "member": member, "can_edit_songs": (mine or member) and not rules,
            "cover_id": p["cover_id"] if p["cover_id"] is not None else cov, "rules": rules, "is_smart": bool(rules),
            "is_public": bool(p["is_public"]), "public": bool(p["is_public"]), "owner_id": p["user_id"], "mine": mine, "featured": featured,
            "track_count": n, "duration_ms": dur, "created_at": p["created_at"], "updated_at": p["updated_at"]}


def _log(d, uid, action, pl, **extra):
    core.log_activity(d, uid, "playlist_create" if action == "create" else "playlist_edit",
                      {"playlist_id": pl["id"], "name": pl["name"], "action": action, **extra})


def _touch(d, pid):
    d.x("UPDATE playlists SET updated_at=? WHERE id=?", (now(), pid))


# --------------------------------------------------------------------------- CRUD
@bp.get("/api/playlists")
@login_required
def list_playlists():
    d, uid, admin = db(), _uid(), is_admin()
    # your own playlists, the collaborative ones you joined, and the public ones (and Songs picks) you added to your
    # library; one its owner made private again drops out of your library until it is public again
    rows = d.q("SELECT p.*, s.saved_at FROM playlists p LEFT JOIN playlist_saves s ON s.playlist_id=p.id AND s.user_id=? "
               "WHERE (p.user_id=? AND p.featured IS NULL) "
               "OR (p.collaborative=1 AND p.id IN (SELECT playlist_id FROM playlist_members WHERE user_id=?)) "
               "OR (s.user_id IS NOT NULL AND p.user_id<>? AND p.is_public=1) "
               "OR (s.user_id IS NOT NULL AND p.featured IS NOT NULL) "
               "ORDER BY MAX(p.updated_at, COALESCE(s.saved_at, 0)) DESC, p.id DESC", (uid, uid, uid, uid))
    return jsonify([_pl_out(d, p, admin, uid) for p in rows])


@bp.get("/api/playlists/browse")
@login_required
def browse():
    """Playlists to discover: Songs picks first, then other people's public playlists, each saying whether it is in
    your library."""
    import featured
    d, uid, admin = db(), _uid(), is_admin()
    featured.ensure(d)
    picks = sorted(d.q("SELECT * FROM playlists WHERE featured IS NOT NULL AND is_public=1"), key=lambda p: featured.sort_key(p["featured"]))
    others = d.q("SELECT * FROM playlists WHERE is_public=1 AND featured IS NULL AND user_id<>? ORDER BY updated_at DESC, id DESC LIMIT 60", (uid,))
    picks_out = [o for o in (_pl_out(d, p, admin, uid) for p in picks) if o["track_count"] > 0]
    others_out = [o for o in (_pl_out(d, p, admin, uid) for p in others) if o["track_count"] > 0]
    return jsonify(featured=picks_out, public=others_out)


@bp.post("/api/playlists/<int:pid>/save")
@login_required
def save_to_library(pid):
    """Adds someone's public playlist (or a Songs pick) to your library."""
    d, uid = db(), _uid()
    p = _get_pl(d, pid, uid)
    if p["user_id"] == uid and not p["featured"]:
        raise ApiError(409, "own_playlist", "This playlist is already yours.")
    if not (p["is_public"] or p["featured"]):
        raise ApiError(404, "not_found", "Playlist not found.")
    g.sync_users = {uid}
    d.x("INSERT OR IGNORE INTO playlist_saves(user_id, playlist_id, saved_at) VALUES (?,?,?)", (uid, pid, now()))
    return jsonify(_pl_out(d, p, is_admin(), uid))


@bp.delete("/api/playlists/<int:pid>/save")
@login_required
def remove_from_library(pid):
    """Takes a playlist you added out of your library (the playlist itself is not changed)."""
    d, uid = db(), _uid()
    g.sync_users = {uid}
    d.x("DELETE FROM playlist_saves WHERE user_id=? AND playlist_id=?", (uid, pid))
    p = d.one("SELECT * FROM playlists WHERE id=?", (pid,))
    if p and (p["user_id"] == uid or p["is_public"] or p["featured"]):
        return jsonify(_pl_out(d, p, is_admin(), uid))
    return jsonify(ok=True, saved=False)


def _new_code(d) -> str:
    import secrets
    alphabet = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
    while True:
        code = "".join(secrets.choice(alphabet) for _ in range(10))
        if not d.one("SELECT 1 FROM playlists WHERE invite_code=?", (code,)):
            return code


@bp.post("/api/playlists/<int:pid>/invite")
@login_required
def new_invite(pid):
    """A new invite link for a collaborative playlist (the old one stops working). Owner only."""
    d, uid = db(), _uid()
    p = _get_pl(d, pid, uid, write=True)
    if not p["collaborative"]:
        raise ApiError(409, "not_collaborative", "Make the playlist collaborative first.")
    with d.tx():
        d.x("UPDATE playlists SET invite_code=? WHERE id=?", (_new_code(d), pid))
        p = d.one("SELECT * FROM playlists WHERE id=?", (pid,))
    return jsonify(_pl_out(d, p, is_admin(), uid))


@bp.get("/api/playlists/invite/<code>")
@login_required
def invite_preview(code):
    """What an invite link leads to, shown before joining: the playlist's name, owner, size and cover."""
    d, uid = db(), _uid()
    p = d.one("SELECT * FROM playlists WHERE invite_code=? AND collaborative=1", (core.clean_str(code, 40).strip().upper(),))
    if not p:
        raise ApiError(404, "not_found", "That invite link doesn't work any more. Ask for a new one.")
    out = _pl_out(d, p, is_admin(), uid)
    joined = out["mine"] or out["member"]
    return jsonify({**{k: out.get(k) for k in ("id", "name", "owner_name", "track_count", "cover_id", "member_count", "mine")}, "joined": joined})


@bp.post("/api/playlists/join")
@login_required
def join():
    """Join a collaborative playlist from its invite link's code."""
    d, uid = db(), _uid()
    code = core.clean_str(body().get("code"), 40).strip().upper()
    p = d.one("SELECT * FROM playlists WHERE invite_code=? AND collaborative=1", (code,)) if code else None
    if not p:
        raise ApiError(404, "not_found", "That invite link doesn't work any more. Ask for a new one.")
    if p["user_id"] != uid:
        with d.tx():
            d.x("INSERT OR IGNORE INTO playlist_members(playlist_id,user_id,joined_at) VALUES (?,?,?)", (p["id"], uid, now()))
            core.log_activity(d, uid, "playlist_join", {"playlist_id": p["id"], "name": p["name"]})
        _tell(d, p["id"])
    return jsonify(_pl_out(d, p, is_admin(), uid))


@bp.post("/api/playlists/<int:pid>/leave")
@login_required
def leave(pid):
    d, uid = db(), _uid()
    _tell(d, pid)
    if d.x("DELETE FROM playlist_members WHERE playlist_id=? AND user_id=?", (pid, uid)).rowcount != 1:
        raise ApiError(404, "not_found", "You're not in that playlist.")
    return jsonify(ok=True)


def _name(b, required=True):
    n = core.clean_str(b.get("name"), 200)
    if required and not n:
        raise ApiError(422, "bad_value", "Playlist name is required.")
    return n


def _flag(b):
    v = b.get("is_public", b.get("public"))
    return None if v is None else int(bool(v))


def _people_of(d, pid) -> set:
    """The owner and everyone who joined: who must hear about a change to this playlist."""
    out = {r["user_id"] for r in d.q("SELECT user_id FROM playlist_members WHERE playlist_id=?", (pid,))}
    own = d.one("SELECT user_id FROM playlists WHERE id=?", (pid,))
    if own:
        out.add(own["user_id"])
    return out


def _tell(d, pid):
    """Live sync tells these people about this request's change (read before the change can hide them)."""
    g.sync_users = set(getattr(g, "sync_users", set())) | _people_of(d, pid)


def _check_room(d, uid):
    """Every way of making a playlist (new, duplicate, M3U import) keeps to the same limit; call inside the insert's
    transaction so two at once can't both slip under it."""
    if d.one("SELECT COUNT(*) c FROM playlists WHERE user_id=? AND featured IS NULL", (uid,))["c"] >= MAX_PLAYLISTS:
        raise ApiError(409, "limit", "Playlist limit reached.")


@bp.post("/api/playlists")
@login_required
def create():
    d, uid, b = db(), _uid(), body()
    name = _name(b)
    rules = validate_rules(b.get("rules")) if b.get("rules") else None
    t = now()
    with d.tx():
        _check_room(d, uid)
        pid = d.x("INSERT INTO playlists(user_id,name,description,rules,is_public,created_at,updated_at) VALUES (?,?,?,?,?,?,?)",
                  (uid, name, core.clean_str(b.get("description"), 2000), jdump(rules) if rules else None, _flag(b) or 0, t, t)).lastrowid
        tids = b.get("track_ids")
        if tids and not rules:
            _insert(d, pid, uid, tids, None)
        p = d.one("SELECT * FROM playlists WHERE id=?", (pid,))
        _log(d, uid, "create", p)
    return jsonify(_pl_out(d, p, is_admin(), uid)), 201


@bp.get("/api/playlists/<int:pid>")
@login_required
def get_one(pid):
    d, uid, admin = db(), _uid(), is_admin()
    p = _get_pl(d, pid, uid)
    out = _pl_out(d, p, admin, uid)
    if out["is_smart"]:
        ids = smart_track_ids(d, p["user_id"], out["rules"], admin, seed=p["id"])
        ts = core.tracks_by_ids(d, ids, uid, admin)
        items = [{**t, "entry_id": None, "position": i + 1} for i, t in enumerate(ts)]
    else:
        rows = _entries(d, pid, admin)
        ts = tracks_out(d, rows, uid)
        items = [{**t, "entry_id": r["eid"], "position": r["position"], "added_at": r["added_at"]} for t, r in zip(ts, rows)]
    return jsonify(**out, playlist=out, tracks=items, total=len(items))


@bp.patch("/api/playlists/<int:pid>")
@login_required
def patch(pid):
    d, uid, b = db(), _uid(), body()
    p = _get_pl(d, pid, uid, write=True)
    _tell(d, pid)          # turning collaboration off still reaches the people who were in it
    sets, args = [], []
    if "collaborative" in b:
        on = bool(b.get("collaborative"))
        if on and p["rules"]:
            raise ApiError(409, "smart_playlist", "Smart playlists fill themselves, so they can't be collaborative.")
        sets.append("collaborative=?")
        args.append(int(on))
        if on and not p["invite_code"]:
            sets.append("invite_code=?")
            args.append(_new_code(d))
    if "name" in b:
        sets.append("name=?")
        args.append(_name(b))
    if "description" in b:
        sets.append("description=?")
        args.append(core.clean_str(b.get("description"), 2000))
    if _flag(b) is not None:
        sets.append("is_public=?")
        args.append(_flag(b))
    if "rules" in b:
        rules = validate_rules(b["rules"]) if b["rules"] else None
        if rules is None and p["rules"]:
            raise ApiError(422, "bad_rules", "Cannot convert a smart playlist to manual.")
        if rules is not None and not p["rules"] and d.one("SELECT 1 FROM playlist_tracks WHERE playlist_id=? LIMIT 1", (pid,)):
            raise ApiError(409, "not_empty", "Only an empty playlist can become smart.")
        # the end result counts, in one edit or several: a smart playlist can't be collaborative
        stays_collab = bool(b.get("collaborative")) if "collaborative" in b else bool(p["collaborative"])
        if rules is not None and stays_collab:
            raise ApiError(409, "smart_playlist", "Smart playlists fill themselves, so they can't be collaborative.")
        sets.append("rules=?")
        args.append(jdump(rules) if rules else None)
    if "cover_id" in b:
        cid = core.to_int(b["cover_id"])
        if cid is not None and not d.one("SELECT 1 FROM images WHERE id=?", (cid,)):
            raise ApiError(422, "bad_value", "Unknown image.")
        sets.append("cover_id=?")
        args.append(cid)
    if not sets:
        raise ApiError(422, "bad_value", "Nothing to update.")
    sets.append("updated_at=?")
    args += [now(), pid]
    with d.tx():
        d.x(f"UPDATE playlists SET {', '.join(sets)} WHERE id=?", args)
        p = d.one("SELECT * FROM playlists WHERE id=?", (pid,))
        _log(d, uid, "edit", p, fields=[s.split("=")[0] for s in sets[:-1]])
    return jsonify(_pl_out(d, p, is_admin(), uid))


@bp.delete("/api/playlists/<int:pid>")
@login_required
def delete(pid):
    d, uid = db(), _uid()
    p = _get_pl(d, pid, uid, write=True)
    _tell(d, pid)          # before the members' rows go with the playlist
    with d.tx():
        d.x("DELETE FROM playlists WHERE id=?", (pid,))
        _log(d, uid, "delete", p)
    return jsonify(ok=True)


@bp.post("/api/playlists/<int:pid>/duplicate")
@login_required
def duplicate(pid):
    d, uid = db(), _uid()
    p = _get_pl(d, pid, uid)
    t = now()
    with d.tx():
        _check_room(d, uid)
        nid = d.x("INSERT INTO playlists(user_id,name,description,rules,is_public,cover_id,created_at,updated_at) VALUES (?,?,?,?,?,?,?,?)",
                  (uid, (p["name"] + " (copy)")[:200], p["description"], p["rules"], 0, p["cover_id"], t, t)).lastrowid
        if not p["rules"]:
            d.x("INSERT INTO playlist_tracks(playlist_id,track_id,position,added_at) "
                "SELECT ?,track_id,position,? FROM playlist_tracks WHERE playlist_id=? ORDER BY position,id", (nid, t, pid))
        np_ = d.one("SELECT * FROM playlists WHERE id=?", (nid,))
        _log(d, uid, "create", np_, duplicate_of=pid)
    return jsonify(_pl_out(d, np_, is_admin(), uid)), 201


# --------------------------------------------------------------------------- tracks
def _positions(d, pid):
    return [(r["id"], r["position"]) for r in d.q("SELECT id,position FROM playlist_tracks WHERE playlist_id=? ORDER BY position,id", (pid,))]


def _respace(d, pid):
    for i, (eid, _) in enumerate(_positions(d, pid)):
        d.x("UPDATE playlist_tracks SET position=? WHERE id=?", (float(i + 1), eid))


def _between(lo, hi, n):
    """n positions strictly between lo and hi (hi None -> open ended)."""
    if hi is None:
        return [lo + i + 1.0 for i in range(n)]
    step = (hi - lo) / (n + 1)
    return [lo + step * (i + 1) for i in range(n)]


def _slot(d, pid, before_pos_id=None, after_pos_id=None, index=None, n=1, exclude=None):
    """Compute n float positions for an insertion described by a neighbour entry or an index."""
    for attempt in range(2):
        pos = [(i, p) for i, p in _positions(d, pid) if i != exclude]
        if before_pos_id is not None:
            k = next((j for j, (i, _) in enumerate(pos) if i == before_pos_id), None)
        elif after_pos_id is not None:
            k = next((j + 1 for j, (i, _) in enumerate(pos) if i == after_pos_id), None)
        else:
            k = len(pos) if index is None else max(0, min(index, len(pos)))
        if k is None:
            raise ApiError(404, "not_found", "Reference entry not found in this playlist.")
        lo = pos[k - 1][1] if k > 0 else 0.0
        hi = pos[k][1] if k < len(pos) else None
        if k == 0 and hi is not None:
            lo = hi - (n + 1.0)       # room before the first entry
        if hi is not None and (hi - lo) / (n + 1) < GAP:
            _respace(d, pid)           # neighbours too close: renumber once and retry
            continue
        return _between(lo, hi, n)
    raise ApiError(500, "server_error", "Could not order playlist.")


def _insert(d, pid, uid, track_ids, index):
    if not isinstance(track_ids, list) or not track_ids or len(track_ids) > 1000:
        raise ApiError(422, "bad_value", "track_ids must be a list of 1-1000 ids.")
    ids = []
    for x in track_ids:
        i = core.to_int(x)
        if i is None:
            raise ApiError(422, "bad_value", "track_ids must be integers.")
        ids.append(i)
    ok = {r["id"] for r in d.q("SELECT t.id FROM tracks t WHERE t.id IN (%s) AND %s" % (",".join("?" * len(ids)), visible_sql(is_admin())), ids)}
    ids = [i for i in ids if i in ok]
    if not ids:
        raise ApiError(404, "not_found", "None of those tracks are available.")
    if d.one("SELECT COUNT(*) c FROM playlist_tracks WHERE playlist_id=?", (pid,))["c"] + len(ids) > MAX_PL_TRACKS:
        raise ApiError(409, "limit", "Playlist is full.")
    t = now()
    for tid, pos in zip(ids, _slot(d, pid, index=index, n=len(ids))):
        d.x("INSERT INTO playlist_tracks(playlist_id,track_id,position,added_at,added_by) VALUES (?,?,?,?,?)", (pid, tid, pos, t, uid))
    return len(ids)


@bp.post("/api/playlists/<int:pid>/tracks")
@login_required
def add_tracks(pid):
    d, uid, b = db(), _uid(), body()
    p = _get_pl(d, pid, uid, write=True, songs=True)
    if p["rules"]:
        raise ApiError(409, "smart_playlist", "Smart playlists fill themselves; edit the rules instead.")
    with d.tx():
        n = _insert(d, pid, uid, b.get("track_ids"), core.to_int(b.get("position")))
        _touch(d, pid)
        _log(d, uid, "add_tracks", p, count=n)
        total = d.one("SELECT COUNT(*) c FROM playlist_tracks WHERE playlist_id=?", (pid,))["c"]
    return jsonify(added=n, track_count=total), 201


@bp.delete("/api/playlists/<int:pid>/tracks/<int:eid>")
@login_required
def remove_track(pid, eid):
    d, uid = db(), _uid()
    p = _get_pl(d, pid, uid, write=True, songs=True)
    with d.tx():
        if d.x("DELETE FROM playlist_tracks WHERE id=? AND playlist_id=?", (eid, pid)).rowcount != 1:
            raise ApiError(404, "not_found", "Entry not found.")
        _touch(d, pid)
        _log(d, uid, "remove_track", p, entry_id=eid)
    return jsonify(ok=True)


@bp.patch("/api/playlists/<int:pid>/tracks/<int:eid>")
@login_required
def move_track(pid, eid):
    d, uid, b = db(), _uid(), body()
    p = _get_pl(d, pid, uid, write=True, songs=True)
    if not d.one("SELECT 1 FROM playlist_tracks WHERE id=? AND playlist_id=?", (eid, pid)):
        raise ApiError(404, "not_found", "Entry not found.")
    bid, aid, idx = core.to_int(b.get("before_id")), core.to_int(b.get("after_id")), core.to_int(b.get("to_index"))
    if bid is None and aid is None and idx is None:
        raise ApiError(422, "bad_value", "Provide before_id, after_id or to_index.")
    if eid in (bid, aid):
        raise ApiError(422, "bad_value", "Cannot position an entry relative to itself.")
    with d.tx():
        pos = _slot(d, pid, before_pos_id=bid, after_pos_id=aid if bid is None else None, index=idx, exclude=eid)[0]
        d.x("UPDATE playlist_tracks SET position=? WHERE id=?", (pos, eid))
        _touch(d, pid)
        _log(d, uid, "move_track", p, entry_id=eid)
    return jsonify(entry_id=eid, position=pos)


# --------------------------------------------------------------------------- M3U
def attachment_header(base, ext, fallback="playlist"):
    """A download's Content-Disposition that every server can send: headers must be Latin-1, so a Tamil or Chinese
    name goes in filename* (UTF-8) with a plain ASCII filename beside it for older browsers."""
    from urllib.parse import quote
    import unicodedata
    plain = unicodedata.normalize("NFKD", base).encode("ascii", "ignore").decode()
    plain = re.sub(r"[^A-Za-z0-9 ._()\-]+", "_", plain).strip(" ._") or fallback
    return f"attachment; filename=\"{plain}.{ext}\"; filename*=UTF-8''{quote(base + '.' + ext, safe='')}"


def _fname(s):
    """A file name from a playlist name: keeps every script's letters and marks, drops what file systems refuse."""
    return re.sub(r'[\\/:*?"<>|\x00-\x1f]+', "_", s).strip(" .") or "playlist"


@bp.get("/api/playlists/<int:pid>/export.m3u")
@login_required
def export_m3u(pid):
    d, uid, admin = db(), _uid(), is_admin()
    p = _get_pl(d, pid, uid)
    if p["rules"]:
        ids = smart_track_ids(d, p["user_id"], jload(p["rules"]), admin, seed=p["id"])
        rows = core.tracks_by_ids(d, ids, uid, admin)
    else:
        rows = tracks_out(d, _entries(d, pid, admin), uid)
    lines = ["#EXTM3U", "#PLAYLIST:" + p["name"].replace("\n", " ")]
    for t in rows:
        title, artist = t["title"].replace("\n", " "), (t["artist"]["name"] or "").replace("\n", " ")
        lines.append(f"#EXTINF:{round((t['duration_ms'] or 0) / 1000)},{artist} - {title}" if artist else f"#EXTINF:{round((t['duration_ms'] or 0) / 1000)},{title}")
        lines.append(_fname(f"{artist} - {title}" if artist else title) + ".mp3")
    resp = Response("\n".join(lines) + "\n", mimetype="audio/x-mpegurl")
    resp.headers["Content-Disposition"] = attachment_header(_fname(p["name"]), "m3u")
    return resp


def parse_m3u(text: str):
    """-> list of (artist, title) guesses in file order."""
    out, pending = [], None
    for raw in text.replace("\r", "").split("\n"):
        line = raw.strip().lstrip("﻿")
        if not line:
            continue
        if line.startswith("#EXTINF:"):
            _, _, info = line.partition(",")
            pending = info.strip()
            continue
        if line.startswith("#"):
            continue
        name = pending
        pending = None
        if not name:
            base = re.split(r"[\\/]", line)[-1]
            name = re.sub(r"\.\w{2,5}$", "", base)
            name = re.sub(r"^\d{1,3}[\s.\-_]+", "", name)
        artist, title = "", name
        if " - " in name:
            artist, _, title = name.partition(" - ")
        out.append((artist.strip(), title.strip()))
    return out[:MAX_PL_TRACKS]


@bp.post("/api/playlists/import-m3u")
@login_required
def import_m3u():
    d, uid, admin = db(), _uid(), is_admin()
    f = request.files.get("file")
    if f:
        raw = f.read(5 * 1024 * 1024 + 1)
        name = core.clean_str(request.form.get("name"), 200) or re.sub(r"\.\w+$", "", f.filename or "Imported playlist")
    else:
        raw = request.get_data(cache=False)[:5 * 1024 * 1024 + 1]
        name = core.clean_str(request.args.get("name") or request.headers.get("X-Name"), 200) or "Imported playlist"
    if len(raw) > 5 * 1024 * 1024:
        raise ApiError(413, "too_large", "M3U file is too large.")
    try:
        text = raw.decode("utf-8-sig")
    except UnicodeDecodeError:
        text = raw.decode("latin-1")
    m = re.search(r"^#PLAYLIST:(.+)$", text, re.M)
    if m and not (f and request.form.get("name")):
        name = m.group(1).strip()[:200] or name
    entries = parse_m3u(text)
    if not entries:
        raise ApiError(422, "bad_m3u", "No tracks found in that file.")
    vis = visible_sql(admin)
    ids, missing = [], []
    for artist, title in entries:
        found = None
        cand = d.q(f"SELECT t.id, a.name an FROM tracks t LEFT JOIN artists a ON a.id=t.artist_id WHERE t.title=? COLLATE NOCASE AND {vis} ORDER BY t.id LIMIT 25", (title,))
        for r in cand:
            if not artist or core.norm_text(r["an"] or "") == core.norm_text(artist):
                found = r["id"]
                break
        if found is None and cand and not artist:
            found = cand[0]["id"]
        (ids.append(found) if found else missing.append(f"{artist} - {title}" if artist else title))
    t = now()
    with d.tx():
        _check_room(d, uid)
        pid = d.x("INSERT INTO playlists(user_id,name,description,is_public,created_at,updated_at) VALUES (?,?,?,0,?,?)",
                  (uid, name or "Imported playlist", "", t, t)).lastrowid
        for i, tid in enumerate(ids):
            d.x("INSERT INTO playlist_tracks(playlist_id,track_id,position,added_at) VALUES (?,?,?,?)", (pid, tid, float(i + 1), t))
        p = d.one("SELECT * FROM playlists WHERE id=?", (pid,))
        _log(d, uid, "create", p, imported=len(ids), source="m3u")
    out = _pl_out(d, p, admin, uid)
    return jsonify(**out, playlist=out, matched=len(ids), imported=len(ids), missing=len(missing), missing_items=missing[:200]), 201
