"""Library read endpoints: home shelves, tracks, albums, artists, genres, search, likes, user settings."""
from __future__ import annotations

import datetime
import hashlib
import random

from flask import Blueprint, g, jsonify, request

import core
from auth import login_required, is_admin
from core import ApiError, db, jdump, jload, now, page_args, tracks_out, visible_sql

bp = Blueprint("library", __name__)

SORTS = {
    "title": "t.title COLLATE NOCASE", "artist": "a.name COLLATE NOCASE", "album": "al.title COLLATE NOCASE",
    "year": "t.year", "added": "t.published_at", "duration": "t.duration_ms", "created": "t.created_at",
}


def _uid():
    return g.user["id"]


def build_track_query(vis: str, args: dict, uid, extra_where=None, extra_args=()):
    where, params = [vis], []
    q = (args.get("q") or "").strip()
    if q:
        fq = core.fts_query(q)
        if not fq:
            where.append("0")
        else:
            where.append("t.id IN (SELECT ref FROM search_idx WHERE search_idx MATCH ? AND kind='track')")
            params.append(fq)
    if args.get("genre"):
        where.append("EXISTS (SELECT 1 FROM json_each(t.genres) j WHERE j.value=? COLLATE NOCASE)")
        params.append(args["genre"])
    if args.get("liked") in ("1", "true", 1, True):
        where.append("EXISTS (SELECT 1 FROM likes l WHERE l.track_id=t.id AND l.user_id=?)")
        params.append(uid)
    if args.get("ids"):
        # A batch lookup (the app refreshing its downloads' details): up to 500 ids, comma-separated.
        ids = [int(x) for x in str(args["ids"]).split(",")[:500] if x.strip().isdigit()]
        where.append(f"t.id IN ({','.join('?' * len(ids))})" if ids else "0")
        params.extend(ids)
    for key, col in (("artist_id", "t.artist_id"), ("album_id", "t.album_id")):
        if args.get(key):
            where.append(f"{col}=?")
            params.append(core.to_int(args[key], -1))
    if extra_where:
        where.append(extra_where)
        params.extend(extra_args)
    return " AND ".join(where), params


def list_tracks(d, vis, args, uid, default_sort="title", default_order="asc", limit_default=50, limit_max=500):
    offset = max(0, core.to_int(args.get("offset"), 0) or 0)
    limit = max(1, min(limit_max, core.to_int(args.get("limit"), limit_default) or limit_default))
    sort = args.get("sort") if args.get("sort") in SORTS else default_sort
    order = "DESC" if (args.get("order") or default_order).lower() == "desc" else "ASC"
    where, params = build_track_query(vis, args, uid)
    joins = ""
    if sort == "artist":
        joins += " LEFT JOIN artists a ON a.id=t.artist_id"
    if sort == "album":
        joins += " LEFT JOIN albums al ON al.id=t.album_id"
    total = d.one(f"SELECT COUNT(*) c FROM tracks t WHERE {where}", params)["c"]
    nulls = "" if sort in ("title",) else ""
    rows = d.q(f"SELECT t.* FROM tracks t{joins} WHERE {where} ORDER BY {SORTS[sort]} {order}{nulls}, t.id LIMIT ? OFFSET ?", [*params, limit, offset])
    return {"total": total, "items": tracks_out(d, rows, uid)}


@bp.get("/api/tracks")
@login_required
def tracks():
    return jsonify(list_tracks(db(), visible_sql(is_admin()), request.args, _uid()))


@bp.get("/api/tracks/<int:tid>")
@login_required
def track(tid):
    d = db()
    r = core.track_visible(d, tid, is_admin())
    if not r:
        raise ApiError(404, "not_found", "Track not found.")
    t = tracks_out(d, [r], _uid())[0]
    t["info"] = core.track_info(d, r)
    return jsonify(t)


RADIO_MAX = 100


@bp.get("/api/tracks/<int:tid>/radio")
@login_required
def track_radio(tid):
    """Song radio: the song first, then songs like it (same artists, genres, album, decade), mixed a little so two
    radios from the same song differ. Songs you play often get a small lift."""
    import json
    import random
    d, uid, admin = db(), _uid(), is_admin()
    seed = core.track_visible(d, tid, admin)
    if not seed:
        raise ApiError(404, "not_found", "Track not found.")
    limit = max(10, min(RADIO_MAX, core.to_int(request.args.get("limit"), 50) or 50))
    vis = core.visible_sql(admin)

    def genres_of(v):
        try:
            return {str(g).strip().lower() for g in json.loads(v or "[]") if str(g).strip()}
        except ValueError:
            return set()
    seed_artists = {r["artist_id"] for r in d.q("SELECT artist_id FROM track_artists WHERE track_id=?", (tid,))}
    if seed["artist_id"]:
        seed_artists.add(seed["artist_id"])
    seed_genres = genres_of(seed["genres"])
    seed_decade = (seed["year"] or 0) // 10
    artists_of: dict[int, set] = {}
    for r in d.q("SELECT track_id, artist_id FROM track_artists"):
        artists_of.setdefault(r["track_id"], set()).add(r["artist_id"])
    plays = {r["track_id"]: r["n"] for r in d.q("SELECT track_id, COUNT(*) n FROM play_history WHERE user_id=? GROUP BY track_id", (uid,))}
    rng = random.Random()
    scored = []
    for r in d.q(f"SELECT t.id, t.artist_id, t.album_id, t.year, t.genres FROM tracks t WHERE {vis} AND t.id!=?", (tid,)):
        arts = artists_of.get(r["id"], set()) | ({r["artist_id"]} if r["artist_id"] else set())
        s = 5.0 * len(arts & seed_artists) + 3.0 * len(genres_of(r["genres"]) & seed_genres)
        s += 2.0 if seed["album_id"] and r["album_id"] == seed["album_id"] else 0.0
        s += 1.0 if seed_decade and (r["year"] or 0) // 10 == seed_decade else 0.0
        if s <= 0:
            continue
        s += min(plays.get(r["id"], 0), 20) * 0.1 + rng.random() * 2.5
        scored.append((s, r["id"]))
    scored.sort(reverse=True)
    ids = [tid] + [i for _, i in scored[:limit - 1]]
    if len(ids) < limit:          # a song with nothing like it still gets a radio: fill with songs played most, then any
        have = set(ids)
        more = [r["id"] for r in d.q(f"SELECT t.id FROM tracks t WHERE {vis} ORDER BY RANDOM() LIMIT ?", (limit * 2,)) if r["id"] not in have]
        ids += more[:limit - len(ids)]
    items = core.tracks_by_ids(d, ids, uid, admin)
    return jsonify(seed_id=tid, name=f"{seed['title']} radio", items=items)


@bp.get("/api/tracks/<int:tid>/lyrics")
@login_required
def lyrics(tid):
    r = core.track_visible(db(), tid, is_admin())
    if not r:
        raise ApiError(404, "not_found", "Track not found.")
    return jsonify(lrc=r["lyrics_lrc"], text=r["lyrics_text"])


# ---- likes
@bp.post("/api/tracks/<int:tid>/like")
@login_required
def like(tid):
    d = db()
    r = core.track_visible(d, tid, is_admin())
    if not r:
        raise ApiError(404, "not_found", "Track not found.")
    cur = d.x("INSERT OR IGNORE INTO likes(user_id,track_id,ts) VALUES (?,?,?)", (_uid(), tid, now()))
    if cur.rowcount:
        core.log_activity(d, _uid(), "like", {"track_id": tid, "title": r["title"]})
    return jsonify(liked=True)


@bp.delete("/api/tracks/<int:tid>/like")
@login_required
def unlike(tid):
    d = db()
    cur = d.x("DELETE FROM likes WHERE user_id=? AND track_id=?", (_uid(), tid))
    if cur.rowcount:
        core.log_activity(d, _uid(), "unlike", {"track_id": tid})
    return jsonify(liked=False)


@bp.get("/api/likes")
@login_required
def likes():
    d = db()
    offset, limit = page_args(50, 500)
    vis = visible_sql(is_admin())
    total = d.one(f"SELECT COUNT(*) c FROM likes l JOIN tracks t ON t.id=l.track_id WHERE l.user_id=? AND {vis}", (_uid(),))["c"]
    rows = d.q(f"SELECT t.* FROM likes l JOIN tracks t ON t.id=l.track_id WHERE l.user_id=? AND {vis} ORDER BY l.ts DESC, t.id LIMIT ? OFFSET ?",
               (_uid(), limit, offset))
    return jsonify(total=total, items=tracks_out(d, rows, _uid()))


# ---- albums / artists / genres
def _albums_out(d, rows):
    out = []
    for r in rows:
        out.append({"id": r["id"], "title": r["title"], "artist": {"id": r["aid"], "name": r["an"]} if r["aid"] else None,
                    "album_artist": r["an"], "year": r["year"], "cover_id": r["cover_id"], "color": r["color"],
                    "track_count": r["n"]})
    return out


def _album_select(vis):
    return ("SELECT al.id,al.title,al.year,al.cover_id,a.id aid,a.name an,"
            "(SELECT color FROM images i WHERE i.id=al.cover_id) color,"
            f"(SELECT COUNT(*) FROM tracks t WHERE t.album_id=al.id AND {vis}) n "
            "FROM albums al LEFT JOIN artists a ON a.id=al.album_artist_id ")


@bp.get("/api/albums")
@login_required
def albums():
    d = db()
    vis = visible_sql(is_admin())
    offset, limit = page_args(60, 500)
    sort = {"title": "al.title COLLATE NOCASE", "year": "al.year DESC", "added": "al.id DESC", "artist": "a.name COLLATE NOCASE"}.get(
        request.args.get("sort"), "al.title COLLATE NOCASE")
    where = f"EXISTS (SELECT 1 FROM tracks t WHERE t.album_id=al.id AND {vis})"
    total = d.one(f"SELECT COUNT(*) c FROM albums al WHERE {where}")["c"]
    rows = d.q(_album_select(vis) + f"WHERE {where} ORDER BY {sort}, al.id LIMIT ? OFFSET ?", (limit, offset))
    return jsonify(total=total, items=_albums_out(d, rows))


@bp.get("/api/albums/<int:alid>")
@login_required
def album(alid):
    d = db()
    vis = visible_sql(is_admin())
    r = d.q(_album_select(vis) + "WHERE al.id=?", (alid,))
    if not r or not r[0]["n"]:
        raise ApiError(404, "not_found", "Album not found.")
    rows = d.q(f"SELECT t.* FROM tracks t WHERE t.album_id=? AND {vis} ORDER BY IFNULL(t.disc_no,1), IFNULL(t.track_no,9999), t.title COLLATE NOCASE, t.id", (alid,))
    ts = tracks_out(d, rows, _uid())
    discs = {}
    for t in ts:
        discs.setdefault(t["disc_no"] or 1, []).append(t)
    return jsonify(album=_albums_out(d, r)[0] | {"duration_ms": sum(t["duration_ms"] for t in ts)},
                   discs=[{"disc_no": k, "tracks": v} for k, v in sorted(discs.items())])


def _artist_select(vis):
    return ("SELECT a.id,a.name,a.image_id,a.bio,"
            f"(SELECT COUNT(*) FROM track_artists ta JOIN tracks t ON t.id=ta.track_id WHERE ta.artist_id=a.id AND {vis}) n FROM artists a ")


@bp.get("/api/artists")
@login_required
def artists():
    d = db()
    vis = visible_sql(is_admin())
    offset, limit = page_args(100, 1000)
    where = f"EXISTS (SELECT 1 FROM track_artists ta JOIN tracks t ON t.id=ta.track_id WHERE ta.artist_id=a.id AND {vis})"
    total = d.one(f"SELECT COUNT(*) c FROM artists a WHERE {where}")["c"]
    rows = d.q(_artist_select(vis) + f"WHERE {where} ORDER BY a.name COLLATE NOCASE LIMIT ? OFFSET ?", (limit, offset))
    return jsonify(total=total, items=[{"id": r["id"], "name": r["name"], "image_id": r["image_id"], "track_count": r["n"]} for r in rows])


@bp.get("/api/artists/<int:aid>")
@login_required
def artist(aid):
    d = db()
    vis = visible_sql(is_admin())
    r = d.q(_artist_select(vis) + "WHERE a.id=?", (aid,))
    if not r or not r[0]["n"]:
        raise ApiError(404, "not_found", "Artist not found.")
    a = r[0]
    top = d.q(f"""SELECT t.*, (SELECT COUNT(*) FROM play_history p WHERE p.track_id=t.id AND p.user_id=?) pc
                  FROM tracks t JOIN track_artists ta ON ta.track_id=t.id WHERE ta.artist_id=? AND {vis}
                  ORDER BY pc DESC, t.title COLLATE NOCASE LIMIT 10""", (_uid(), aid))
    own = d.q(_album_select(vis) + f"WHERE al.album_artist_id=? AND EXISTS (SELECT 1 FROM tracks t WHERE t.album_id=al.id AND {vis}) ORDER BY al.year DESC, al.title", (aid,))
    app = d.q(_album_select(vis) + f"""WHERE IFNULL(al.album_artist_id,0)!=? AND EXISTS (SELECT 1 FROM tracks t JOIN track_artists ta ON ta.track_id=t.id
              WHERE t.album_id=al.id AND ta.artist_id=? AND {vis}) ORDER BY al.year DESC, al.title""", (aid, aid))
    return jsonify(artist={"id": a["id"], "name": a["name"], "image_id": a["image_id"], "bio": a["bio"], "track_count": a["n"]},
                   top_tracks=tracks_out(d, top, _uid()), albums=_albums_out(d, own), appears_on=_albums_out(d, app))


@bp.get("/api/genres")
@login_required
def genres():
    vis = visible_sql(is_admin())
    rows = db().q(f"SELECT g.value name, COUNT(*) c FROM tracks t, json_each(t.genres) g WHERE {vis} GROUP BY g.value COLLATE NOCASE ORDER BY c DESC, name COLLATE NOCASE")
    return jsonify([{"name": r["name"], "count": r["c"], "color": core.genre_color(r["name"])} for r in rows])


@bp.get("/api/genres/<path:name>")
@login_required
def genre(name):
    args = dict(request.args)
    args["genre"] = name
    res = list_tracks(db(), visible_sql(is_admin()), args, _uid(), limit_default=100)
    return jsonify(name=name, color=core.genre_color(name), **res)


# ---- search
@bp.get("/api/search")
@login_required
def search():
    d, uid = db(), _uid()
    vis = visible_sql(is_admin())
    q = (request.args.get("q") or "").strip()[:100]
    fq = core.fts_query(q)
    empty = {"top": None, "songs": [], "artists": [], "albums": [], "playlists": []}
    if not fq:
        return jsonify(empty)
    core.log_activity(d, uid, "search", {"q": q})
    # Rank matches once. Repeating the full-text scan for each kind is costly
    # when a common term matches thousands of tracks but few artists or albums.
    limits = {"track": 60, "artist": 20, "album": 20}
    matches = {kind: [] for kind in limits}
    cursor = d.conn.execute("SELECT kind,ref FROM search_idx WHERE search_idx MATCH ? ORDER BY rank", (fq,))
    try:
        for r in cursor:
            kind = r["kind"]
            if kind in limits and len(matches[kind]) < limits[kind]:
                matches[kind].append(r["ref"])
                if all(len(matches[k]) == limit for k, limit in limits.items()):
                    break
    finally:
        cursor.close()
    ids = matches["track"]
    songs = []
    if ids:
        ph = ",".join("?" * len(ids))
        rows = {r["id"]: r for r in d.q(f"SELECT t.* FROM tracks t WHERE t.id IN ({ph}) AND {vis}", ids)}
        songs = tracks_out(d, [rows[i] for i in ids if i in rows][:20], uid)
    aids = matches["artist"]
    arts = []
    for aid in aids:
        r = d.q(_artist_select(vis) + "WHERE a.id=?", (aid,))
        if r and r[0]["n"]:
            arts.append({"id": r[0]["id"], "name": r[0]["name"], "image_id": r[0]["image_id"], "track_count": r[0]["n"]})
    alids = matches["album"]
    albs = []
    for alid in alids:
        r = d.q(_album_select(vis) + "WHERE al.id=?", (alid,))
        if r and r[0]["n"]:
            albs.extend(_albums_out(d, r))
    like = "%" + q.replace("%", "").replace("_", "") + "%"
    pls = [{"id": r["id"], "name": r["name"], "is_smart": bool(r["rules"]), "cover_id": r["cover_id"]} for r in
           d.q("SELECT id,name,rules,cover_id FROM playlists WHERE ((user_id=? AND featured IS NULL) OR is_public=1) AND name LIKE ? "
               "ORDER BY user_id<>?, name LIMIT 10", (uid, like, uid))]
    top = None
    nq = core.norm_text(q)
    exact = next((a for a in arts if core.norm_text(a["name"]) == nq), None)
    if exact:
        top = {"type": "artist", "item": exact}
    elif songs:
        top = {"type": "track", "item": songs[0]}
    elif arts:
        top = {"type": "artist", "item": arts[0]}
    elif albs:
        top = {"type": "album", "item": albs[0]}
    return jsonify(top=top, songs=songs, artists=arts, albums=albs, playlists=pls)


# ---- mixes
def _mix_candidates(d, uid, admin, mix_id):
    vis = visible_sql(admin)
    kind, _, val = mix_id.partition(":")
    if kind == "genre":
        rows = d.q(f"SELECT t.id FROM tracks t WHERE EXISTS (SELECT 1 FROM json_each(t.genres) j WHERE j.value=? COLLATE NOCASE) AND {vis}", (val,))
        title = f"{val} Mix"
    elif kind == "decade":
        dec = core.to_int(val, 0)
        rows = d.q(f"SELECT t.id FROM tracks t WHERE t.year>=? AND t.year<? AND {vis}", (dec, dec + 10))
        title = f"{dec}s Mix"
    else:
        raise ApiError(404, "not_found", "Unknown mix.")
    return [r["id"] for r in rows], title


def mix_track_ids(gs, uid, mix_id, admin=False, limit=50):
    ids, title = _mix_candidates(gs.db, uid, admin, mix_id)
    seed = hashlib.sha256(f"{uid}|{datetime.date.today().isoformat()}|{mix_id}".encode()).hexdigest()
    rnd = random.Random(seed)
    ids = sorted(ids)
    rnd.shuffle(ids)
    return ids[:limit], title


@bp.get("/api/mixes/<path:mix_id>")
@login_required
def mix(mix_id):
    ids, title = mix_track_ids(core.gs(), _uid(), mix_id, is_admin())
    if not ids:
        raise ApiError(404, "not_found", "Mix is empty.")
    return jsonify(id=mix_id, title=title, tracks=core.tracks_by_ids(db(), ids, _uid(), is_admin()))


# ---- home
def _recent_tracks(d, uid, vis, limit):
    return d.q(f"""SELECT t.* FROM tracks t JOIN (SELECT track_id, MAX(ts) m FROM play_history WHERE user_id=? GROUP BY track_id) h
                   ON h.track_id=t.id WHERE {vis} ORDER BY h.m DESC LIMIT ?""", (uid, limit))


@bp.get("/api/home")
@login_required
def home():
    d, uid = db(), _uid()
    admin = is_admin()
    vis = visible_sql(admin)
    hour = datetime.datetime.now().hour
    greet = "Good morning" if hour < 12 else "Good afternoon" if hour < 18 else "Good evening"
    name = (g.user["display_name"] or "").split(" ")[0]
    shelves = []

    def add(id_, title, kind, items):
        if items:
            shelves.append({"id": id_, "title": title, "kind": kind, "items": items})

    alb = d.q(_album_select(vis) + f"""JOIN (SELECT t.album_id aid, MAX(p.ts) m FROM play_history p JOIN tracks t ON t.id=p.track_id
              WHERE p.user_id=? AND t.album_id IS NOT NULL AND {vis} GROUP BY t.album_id) h ON h.aid=al.id ORDER BY h.m DESC LIMIT 10""", (uid,))
    # Your playlists: All songs (every published song, counted live) and Liked Songs.
    mine = []
    n_all = d.one(f"SELECT COUNT(*) c FROM tracks t WHERE {vis}")["c"]
    if n_all:
        covs = [r["cover_id"] for r in d.q(f"""SELECT t.cover_id FROM tracks t WHERE {vis} AND t.cover_id IS NOT NULL
                  GROUP BY t.cover_id ORDER BY MAX(t.published_at) DESC LIMIT 4""")]
        mine.append({"id": "all", "type": "library", "name": "All songs", "track_count": n_all, "cover_ids": covs})
    n_likes = d.one(f"SELECT COUNT(*) c FROM likes l JOIN tracks t ON t.id=l.track_id WHERE l.user_id=? AND {vis}", (uid,))["c"]
    if n_likes:
        cov = d.one(f"SELECT t.cover_id FROM likes l JOIN tracks t ON t.id=l.track_id WHERE l.user_id=? AND {vis} AND t.cover_id IS NOT NULL ORDER BY l.ts DESC LIMIT 1", (uid,))
        mine.append({"id": "liked", "type": "likes", "name": "Liked Songs", "track_count": n_likes, "cover_id": cov["cover_id"] if cov else None})
    add("your_playlists", "Your playlists", "playlists", mine)
    add("jump_back_in", "Jump back in", "albums", _albums_out(d, alb))
    add("recently_played", "Recently played", "tracks", tracks_out(d, _recent_tracks(d, uid, vis, 12), uid))
    add("recently_added", "Recently added", "tracks", tracks_out(d, d.q(f"SELECT t.* FROM tracks t WHERE {vis} ORDER BY t.published_at DESC, t.id DESC LIMIT 12"), uid))
    most = d.q(f"""SELECT t.*, h.c FROM tracks t JOIN (SELECT track_id, COUNT(*) c FROM play_history WHERE user_id=? GROUP BY track_id) h
                   ON h.track_id=t.id WHERE {vis} ORDER BY h.c DESC, t.id LIMIT 12""", (uid,))
    add("most_played", "Most played", "tracks", tracks_out(d, most, uid))
    # Made for you: daily mixes by genre + decade
    mixes = []
    for r in d.q(f"SELECT j.value name, COUNT(*) c FROM tracks t, json_each(t.genres) j WHERE {vis} GROUP BY j.value COLLATE NOCASE HAVING c>=3 ORDER BY c DESC LIMIT 4"):
        mixes.append(("genre:" + r["name"], r["name"] + " Mix", r["c"], core.genre_color(r["name"])))
    for r in d.q(f"SELECT (t.year/10)*10 dec, COUNT(*) c FROM tracks t WHERE t.year IS NOT NULL AND {vis} GROUP BY dec HAVING c>=3 ORDER BY c DESC LIMIT 2"):
        mixes.append((f"decade:{r['dec']}", f"{r['dec']}s Mix", r["c"], core.genre_color(str(r["dec"]))))
    items = []
    for mid, title, c, color in mixes:
        ids, _ = mix_track_ids(core.gs(), uid, mid, admin, limit=4)
        covers = [t["cover_id"] for t in core.tracks_by_ids(d, ids, uid, admin) if t["cover_id"]]
        items.append({"id": mid, "title": title, "track_count": min(c, 50), "color": color, "cover_ids": covers[:4]})
    add("made_for_you", "Made for you", "mixes", items)
    # Songs picks (Top Hits, Chill Vibes, a decade, a mix per big genre) and other people's public playlists, to play
    # or add to Your Library
    import featured
    from routes.playlists import _pl_out
    featured.ensure(d)
    picks = sorted(d.q("SELECT * FROM playlists WHERE featured IS NOT NULL AND is_public=1"), key=lambda p: featured.sort_key(p["featured"]))
    add("songs_picks", "Songs picks", "playlists", [o for o in (_pl_out(d, p, admin, uid) for p in picks) if o["track_count"] > 0])
    pub = d.q("SELECT * FROM playlists WHERE is_public=1 AND featured IS NULL AND user_id<>? ORDER BY updated_at DESC LIMIT 12", (uid,))
    add("public_playlists", "Public playlists", "playlists", [o for o in (_pl_out(d, p, admin, uid) for p in pub) if o["track_count"] > 0])
    forgotten = d.q(f"""SELECT t.* FROM tracks t
        LEFT JOIN (SELECT track_id, MAX(ts) m, COUNT(*) c FROM play_history WHERE user_id=? GROUP BY track_id) h ON h.track_id=t.id
        WHERE {vis} AND (EXISTS (SELECT 1 FROM likes l WHERE l.track_id=t.id AND l.user_id=?) OR IFNULL(h.c,0)>=3)
        AND IFNULL(h.m,0) < ? ORDER BY IFNULL(h.c,0) DESC, t.id LIMIT 12""", (uid, uid, now() - 60 * 86400))
    add("forgotten_favorites", "Forgotten favorites", "tracks", tracks_out(d, forgotten, uid))
    rep = d.q(f"""SELECT t.*, h.c FROM tracks t JOIN (SELECT track_id, COUNT(*) c FROM play_history WHERE user_id=? AND ts>? GROUP BY track_id HAVING c>=2) h
                  ON h.track_id=t.id WHERE {vis} ORDER BY h.c DESC LIMIT 12""", (uid, now() - 14 * 86400))
    add("on_repeat", "On repeat", "tracks", tracks_out(d, rep, uid))
    return jsonify(greeting=f"{greet}, {name}" if name else greet, shelves=shelves)


# ---- user settings blob
@bp.get("/api/settings")
@login_required
def get_settings():
    r = db().one("SELECT value FROM user_settings WHERE user_id=?", (_uid(),))
    return jsonify(jload(r["value"], {}) if r else {})


@bp.put("/api/settings")
@login_required
def put_settings():
    b = request.get_json(silent=True)
    if not isinstance(b, dict):
        raise ApiError(422, "bad_value", "Settings must be a JSON object.")
    d = db()
    # Merge into what is saved, so the website and the app each keep the other's keys. null removes a key. One write
    # transaction, so two devices saving at the same moment each keep their own change.
    with d.tx():
        r = d.one("SELECT value FROM user_settings WHERE user_id=?", (_uid(),))
        cur = jload(r["value"], {}) if r else {}
        if not isinstance(cur, dict):
            cur = {}
        for k, v in b.items():
            if v is None:
                cur.pop(k, None)
            else:
                cur[k] = v
        b = cur
        s = jdump(b)
        if len(s) > 32768:
            raise ApiError(413, "too_large", "Settings blob too large.")
        d.x("INSERT INTO user_settings(user_id,value) VALUES (?,?) ON CONFLICT(user_id) DO UPDATE SET value=excluded.value", (_uid(), s))
    core.log_activity(d, _uid(), "settings_change", {"keys": sorted(b.keys())[:20]})
    return jsonify(b)
