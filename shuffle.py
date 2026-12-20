"""Shuffle for the player and Jam.

Three modes, the same on every device: "off", "on" (shuffle) and "smart" (shuffle, with songs from the library that fit
the list mixed in and marked in the queue).

A shuffled list is a full reordering of the songs, so nothing repeats until every song has played. Songs by the same
artist, and from the same album, are spread out over the list instead of landing next to each other (each artist's
songs are placed at even gaps with a random offset, the way music players have done it since random clumps felt
"not random"). Turning shuffle on keeps the song that is playing and reorders only what comes after it; turning it off
puts the rest back in the list's own order from the playing song on. Every queue item remembers its place in the
list ("o") for that.
"""
from __future__ import annotations

import random

MODES = ("off", "on", "smart")
SMART_EVERY = 4          # one suggested song after every this many songs from the list
SMART_SOURCE = "smart"


def mode_of(st) -> str:
    v = st.get("shuffle")
    if isinstance(v, str):
        return v if v in MODES else "off"
    if v in (2,):
        return "smart"
    return "on" if v else "off"


def as_int(mode: str) -> int:
    return {"off": 0, "on": 1, "smart": 2}.get(mode, 0)


def parse(value, current: str) -> str:
    """The mode a command asks for. Older apps send true/false: true keeps Smart Shuffle if it is on."""
    if isinstance(value, str) and value in MODES:
        return value
    if value in (True, 1, "1", "true"):
        return current if current != "off" else "on"
    return "off"


def _meta(gs, ids):
    if not ids:
        return {}
    marks = ",".join("?" * len(ids))
    rows = gs.db.q(f"SELECT id, artist_id, album_id FROM tracks WHERE id IN ({marks})", list(ids))
    return {r["id"]: (r["artist_id"], r["album_id"]) for r in rows}


def spread(items, key_of, rnd=random):
    """Reorders [items] at random while keeping items that share a key (an artist) far apart."""
    n = len(items)
    if n < 3:
        out = list(items)
        rnd.shuffle(out)
        return out
    groups: dict = {}
    for it in items:
        groups.setdefault(key_of(it), []).append(it)
    placed = []
    for members in groups.values():
        rnd.shuffle(members)
        k = len(members)
        gap = n / k
        start = rnd.random() * gap
        for i, it in enumerate(members):
            jitter = (rnd.random() - 0.5) * gap * 0.2
            placed.append((start + i * gap + jitter, rnd.random(), it))
    placed.sort(key=lambda p: (p[0], p[1]))
    return [p[2] for p in placed]


def shuffle_items(gs, items, rnd=random, avoid_first=None):
    """A full reordering of queue items: artists spread out, and each artist's albums spread out within it."""
    meta = _meta(gs, {it["track_id"] for it in items})
    # Spread by album inside each artist first, then spread the artists over the list.
    by_artist: dict = {}
    for it in items:
        by_artist.setdefault(meta.get(it["track_id"], (None, None))[0], []).append(it)
    ordered = []
    for members in by_artist.values():
        ordered.extend(spread(members, lambda it: meta.get(it["track_id"], (None, None))[1], rnd))
    # keep each artist's album order when spreading the artists
    rank = {id(it): i for i, it in enumerate(ordered)}
    out = spread(ordered, lambda it: meta.get(it["track_id"], (None, None))[0], rnd)
    for members in by_artist.values():
        slots = sorted(i for i, it in enumerate(out) if it in members)
        for slot, it in zip(slots, sorted(members, key=lambda m: rank[id(m)])):
            out[slot] = it
    if avoid_first is not None and len(out) > 1 and out[0]["track_id"] == avoid_first:
        out.append(out.pop(0))   # a new round never starts with the song that just ended
    return out


def number(items):
    """Remembers each item's place in the list it came from, so shuffle off can put it back."""
    for i, it in enumerate(items):
        it.setdefault("o", i)
    return items


def turn_on(gs, st, rnd=random):
    """Shuffles what comes after the playing song; songs someone added to the queue stay first, in their order."""
    q, idx = st["queue"], st["idx"]
    head, tail = q[:idx + 1], q[idx + 1:]
    added = [it for it in tail if it.get("source") == "queue"]
    rest = [it for it in tail if it.get("source") != "queue"]
    st["queue"] = head + added + shuffle_items(gs, rest, rnd)


def turn_off(st):
    """Back to the list's own order from the playing song on (songs someone added stay next). Suggested songs go."""
    q, idx = st["queue"], st["idx"]
    head, tail = q[:idx + 1], q[idx + 1:]
    added = [it for it in tail if it.get("source") == "queue"]
    rest = [it for it in tail if it.get("source") not in ("queue", SMART_SOURCE)]
    cur = q[idx] if 0 <= idx < len(q) else None
    at = cur.get("o", -1) if cur else -1
    after = sorted((it for it in rest if it.get("o", 0) > at), key=lambda it: it.get("o", 0))
    before = sorted((it for it in rest if it.get("o", 0) <= at), key=lambda it: it.get("o", 0))
    st["queue"] = head + added + after + before


def drop_smart(st):
    q, idx = st["queue"], st["idx"]
    st["queue"] = q[:idx + 1] + [it for it in q[idx + 1:] if it.get("source") != SMART_SOURCE]


def add_smart(gs, st, uid, admin, new_item, max_q, rnd=random):
    """Mixes suggested songs into what comes after the playing song: one after every few songs of the list."""
    import player_state
    q, idx = st["queue"], st["idx"]
    tail = q[idx + 1:]
    if any(it.get("source") == SMART_SOURCE for it in tail):
        return
    room = max(0, max_q - len(q))
    want = min(room, max(1, len([it for it in tail if it.get("source") == "context"]) // SMART_EVERY))
    if not want:
        return
    ids = player_state.autoplay_ids(gs, uid, admin, st, n=want, rnd=rnd)
    if not ids:
        return
    out, k, picks = [], 0, iter(ids)
    for it in tail:
        out.append(it)
        if it.get("source") == "context":
            k += 1
            if k % SMART_EVERY == 0:
                nxt = next(picks, None)
                if nxt is not None:
                    out.append(new_item(st, nxt, SMART_SOURCE))
    st["queue"] = q[:idx + 1] + out


def set_mode(gs, st, uid, admin, mode, new_item, max_q, rnd=random):
    """Changes the shuffle mode of a player or Jam state, reordering what comes next to match."""
    old = mode_of(st)
    if mode == old:
        return
    if len(st["queue"]) > 1:
        if old == "off":
            turn_on(gs, st, rnd)
        if mode == "off":
            turn_off(st)
        elif old == "smart" and mode == "on":
            drop_smart(st)
        if mode == "smart":
            add_smart(gs, st, uid, admin, new_item, max_q, rnd)
    st["shuffle"] = mode
