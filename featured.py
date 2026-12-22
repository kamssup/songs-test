"""Songs' own playlists ("Songs picks"): public smart playlists made from the library itself, in the style of the
playlists big music services lead with (Top Hits, Fresh Finds, a decade's throwbacks, Chill Vibes, a mix per big genre).

They are ordinary smart playlists owned by the first admin, marked with a stable key in `playlists.featured`, so they
are made once and every process agrees on them. Anyone can open one, play it, and add it to their library
(`playlist_saves`); nobody but an admin can change it. A pick is only made when the library has enough songs for it,
and the set is checked again at most once an hour.
"""
from __future__ import annotations

import datetime
import threading

from core import jdump, now, visible_sql

MIN_SONGS = 8          # a pick needs at least this many songs
CHECK_EVERY = 3600     # seconds between checks of which picks the library can fill
TOP_GENRES = 6
_lock = threading.Lock()
_checked = {"at": 0.0}

# Moods, matched against the songs' genres (any of these words in a genre name).
MOODS = [
    ("chill", "Chill Vibes", "Easy, slow songs to wind down to.",
     ["chill", "lofi", "lo-fi", "ambient", "acoustic", "jazz", "soul", "r&b", "folk", "classical", "melody", "downtempo"]),
    ("workout", "Workout Beats", "High-energy songs to keep you moving.",
     ["edm", "electronic", "dance", "hip hop", "hip-hop", "rap", "house", "trap", "rock", "metal", "kuthu", "drum"]),
    ("party", "Party Mix", "Turn it up: the most danceable songs here.",
     ["dance", "party", "disco", "pop", "kuthu", "edm", "house", "bhangra"]),
    ("love", "Love Songs", "Romantic songs for slow evenings.",
     ["romance", "romantic", "love", "melody", "ballad"]),
    ("devotional", "Devotional", "Bhakti, spiritual and devotional songs for a calm start.",
     ["devotional", "spiritual", "bhakti", "gospel"]),
]

DECADES = {1960: "60s Gold", 1970: "70s Classics", 1980: "80s Hits", 1990: "90s Rewind", 2000: "2000s Throwback",
           2010: "2010s Hits", 2020: "Hits of the 2020s"}


def _count(d, vis, where="1", params=()) -> int:
    return d.one(f"SELECT COUNT(*) c FROM tracks t WHERE {vis} AND ({where})", params)["c"]


def wanted(d) -> list[tuple[str, str, str, dict]]:
    """The picks this library can fill now: (key, name, description, rules)."""
    vis = visible_sql(False)
    out = []
    total = _count(d, vis)
    if total < MIN_SONGS:
        return out
    out.append(("top-hits", "Top Hits", "The songs everyone on Songs plays most right now.",
                {"match": "all", "conditions": [], "limit": 50, "sort": "popular"}))
    if _count(d, vis, "t.published_at>=?", (now() - 30 * 86400,)) >= MIN_SONGS:
        out.append(("fresh-finds", "Fresh Finds", "New on Songs: everything added in the last 30 days.",
                    {"match": "all", "conditions": [{"field": "added_days", "op": "lte", "value": 30}], "limit": 100, "sort": "recent"}))
    year = datetime.date.today().year
    for dec, name in DECADES.items():
        if dec > year:
            continue
        if _count(d, vis, "t.year BETWEEN ? AND ?", (dec, dec + 9)) >= MIN_SONGS:
            out.append((f"decade:{dec}", name, f"The best of the {dec}s on Songs.",
                        {"match": "all", "conditions": [{"field": "year", "op": "between", "value": [dec, dec + 9]}], "limit": 60, "sort": "random"}))
    genres = d.q(f"SELECT j.value g, COUNT(*) n FROM tracks t, json_each(t.genres) j WHERE {vis} AND trim(j.value)<>'' "
                 "GROUP BY lower(j.value) ORDER BY n DESC, lower(j.value) LIMIT 40")
    names = [r["g"] for r in genres]
    for key, name, desc, words in MOODS:
        hit = sorted({g for g in names if any(w in g.lower() for w in words)}, key=str.lower)
        conds = [{"field": "genre", "op": "is", "value": g} for g in hit[:20]]
        if conds and _count(d, vis, " OR ".join("EXISTS (SELECT 1 FROM json_each(t.genres) j WHERE j.value=? COLLATE NOCASE)" for _ in conds),
                            [c["value"] for c in conds]) >= MIN_SONGS:
            out.append((f"mood:{key}", name, desc, {"match": "any", "conditions": conds, "limit": 60, "sort": "random"}))
    for r in genres[:TOP_GENRES]:
        if r["n"] < MIN_SONGS:
            break
        g = r["g"].strip()
        out.append((f"genre:{g.lower()}", f"{g} Mix" if not g.lower().endswith("mix") else g, f"A mix of {g} songs from across Songs.",
                    {"match": "all", "conditions": [{"field": "genre", "op": "is", "value": g}], "limit": 50, "sort": "random"}))
    out.append(("long-drive", "Long Drive", "A long, shuffled mix for the road.",
                {"match": "all", "conditions": [], "limit": 100, "sort": "random"}))
    return out


def ensure(d, force: bool = False) -> None:
    """Makes the picks the library can fill (and updates their names and rules); at most once an hour unless forced."""
    t = now()
    if not force and t - _checked["at"] < CHECK_EVERY:
        return
    with _lock:
        if not force and t - _checked["at"] < CHECK_EVERY:
            return
        _checked["at"] = t
        owner = d.one("SELECT id FROM users WHERE role='admin' ORDER BY id LIMIT 1")
        if not owner:
            return
        with d.tx():
            for key, name, desc, rules in wanted(d):
                row = d.one("SELECT id, name, description, rules FROM playlists WHERE featured=?", (key,))
                if row is None:
                    d.x("INSERT OR IGNORE INTO playlists(user_id,name,description,rules,is_public,featured,created_at,updated_at) "
                        "VALUES (?,?,?,?,1,?,?,?)", (owner["id"], name, desc, jdump(rules), key, t, t))
                elif (row["name"], row["description"], row["rules"]) != (name, desc, jdump(rules)):
                    d.x("UPDATE playlists SET name=?, description=?, rules=?, is_public=1, updated_at=? WHERE id=?",
                        (name, desc, jdump(rules), t, row["id"]))


def reset_for_tests():
    _checked["at"] = 0.0


ORDER = ["top-hits", "fresh-finds", "mood:", "decade:", "genre:", "long-drive"]


def sort_key(key: str | None) -> tuple:
    k = key or ""
    for i, p in enumerate(ORDER):
        if k == p or (p.endswith(":") and k.startswith(p)):
            return (i, k)
    return (len(ORDER), k)

