"""Recheck songs: find songs that are in the library more than once and keep one copy of each.

Two songs are the same when they have the same file, the same audio, the same ISRC, came from the same Spotify song
through Add songs, or have the same title (after tidying and allowing for romanised spellings) by the same artist and
the same length within a few seconds. Songs keeps the best copy (published, better sound, more complete details),
moves likes, playlist places, plays and queue places to it, fills in details it lacks from the others, and removes the
others the normal way (a removed song can be restored from Tracks for 30 days, then its files are deleted).
"""
from __future__ import annotations

import logging

import core
import dtmatch
from core import jdump, jload, now

log = logging.getLogger("songs.dedupe")

LENGTH_SLACK_MS = 4000
REASONS = {"file": "same file", "audio": "same sound", "isrc": "same ISRC", "spotify": "same song from Add songs",
           "name": "same title and artist"}
LOSSLESS = {"flac", "alac", "wav", "pcm_s16le", "pcm_s24le"}


class _Sets:
    def __init__(self):
        self.p = {}

    def find(self, x):
        self.p.setdefault(x, x)
        while self.p[x] != x:
            self.p[x] = self.p[self.p[x]]
            x = self.p[x]
        return x

    def join(self, a, b):
        ra, rb = self.find(a), self.find(b)
        if ra != rb:
            self.p[max(ra, rb)] = min(ra, rb)


def _rows(d) -> dict[int, dict]:
    rows = {}
    for r in d.q("""SELECT t.id, t.title, t.status, t.duration_ms, t.file_hash, t.audio_hash, t.isrc, t.bitrate, t.codec,
                           t.cover_id, t.has_lyrics, t.album_id, t.year, t.created_at, al.title album,
                           GROUP_CONCAT(a.name, '|') names,
                           (SELECT MAX(bitrate) FROM track_files f WHERE f.track_id=t.id AND f.kind IN ('original','main')) fbr,
                           (SELECT COUNT(*) FROM play_history p WHERE p.track_id=t.id) plays,
                           (SELECT COUNT(*) FROM likes l WHERE l.track_id=t.id) likes
                    FROM tracks t LEFT JOIN track_artists ta ON ta.track_id=t.id LEFT JOIN artists a ON a.id=ta.artist_id
                    LEFT JOIN albums al ON al.id=t.album_id
                    WHERE t.deleted_at IS NULL AND t.status NOT IN ('processing','failed')
                    GROUP BY t.id"""):
        x = dict(r)
        x["artists"] = [n for n in (r["names"] or "").split("|") if n]
        rows[r["id"]] = x
    return rows


def _quality(x) -> tuple:
    """Higher is better: published first, then lossless, bitrate, cover, lyrics, album, plays, the older copy."""
    lossless = (x["codec"] or "").lower() in LOSSLESS
    return (x["status"] == "published", lossless, x["fbr"] or x["bitrate"] or 0, bool(x["cover_id"]),
            bool(x["has_lyrics"]), bool(x["album_id"]), bool(x["year"]), (x["likes"] or 0) + (x["plays"] or 0),
            -x["created_at"])


def find_groups(d) -> list[dict]:
    rows = _rows(d)
    sets = _Sets()
    why: dict[frozenset, str] = {}

    def link(ids, reason):
        ids = sorted(set(ids))
        for other in ids[1:]:
            sets.join(ids[0], other)
            why.setdefault(frozenset((ids[0], other)), reason)

    for key, reason in (("file_hash", "file"), ("audio_hash", "audio")):
        by = {}
        for x in rows.values():
            if x[key]:
                by.setdefault(x[key], []).append(x["id"])
        for ids in by.values():
            if len(ids) > 1:
                link(ids, reason)
    by = {}
    for x in rows.values():
        if (x["isrc"] or "").strip():
            by.setdefault(x["isrc"].strip().upper(), []).append(x["id"])
    for ids in by.values():
        if len(ids) > 1:
            link(ids, "isrc")
    by = {}
    for r in d.q("SELECT job_key, track_id FROM downtify_imports WHERE track_id IS NOT NULL AND status='done'"):
        if r["track_id"] in rows:
            by.setdefault(r["job_key"], set()).add(r["track_id"])
    for ids in by.values():
        if len(ids) > 1:
            link(ids, "spotify")
    # same title by a shared artist and about the same length
    by = {}
    for x in rows.values():
        t = dtmatch.loose(dtmatch.clean_title(x["title"])[0])
        if t:
            by.setdefault(t, []).append(x)
    for xs in by.values():
        if len(xs) < 2:
            continue
        for i, a in enumerate(xs):
            aa = {dtmatch.loose(n) for n in a["artists"]} - {""}
            for b in xs[i + 1:]:
                bb = {dtmatch.loose(n) for n in b["artists"]} - {""}
                if not (aa & bb):
                    continue
                if a["duration_ms"] and b["duration_ms"] and abs(a["duration_ms"] - b["duration_ms"]) > LENGTH_SLACK_MS:
                    continue
                link([a["id"], b["id"]], "name")

    groups = {}
    for tid in rows:
        if tid in sets.p:
            groups.setdefault(sets.find(tid), []).append(tid)
    out = []
    for ids in groups.values():
        if len(ids) < 2:
            continue
        keep = max(ids, key=lambda i: _quality(rows[i]))
        items = []
        for i in sorted(ids, key=lambda i: (i != keep, i)):
            x = rows[i]
            reason = next((REASONS[r] for pair, r in why.items() if i in pair and (keep in pair or i == keep)), None)
            if reason is None:
                reason = next((REASONS[r] for pair, r in why.items() if i in pair), "")
            items.append({"id": i, "title": x["title"], "artists": x["artists"], "album": x["album"] or "",
                          "duration_ms": x["duration_ms"], "status": x["status"], "bitrate": x["fbr"] or x["bitrate"],
                          "codec": x["codec"] or "", "cover_id": x["cover_id"], "plays": x["plays"], "likes": x["likes"],
                          "keep": i == keep, "reason": "" if i == keep else reason})
        out.append({"keep": keep, "remove": [i for i in ids if i != keep], "songs": items})
    out.sort(key=lambda g: g["songs"][0]["title"].lower())
    return out


def _move_refs(d, keep: int, gone: int):
    d.x("INSERT OR IGNORE INTO likes(user_id, track_id, ts) SELECT user_id, ?, ts FROM likes WHERE track_id=?", (keep, gone))
    d.x("DELETE FROM likes WHERE track_id=?", (gone,))
    d.x("UPDATE playlist_tracks SET track_id=? WHERE track_id=?", (keep, gone))
    # a playlist that had both copies keeps the first place only
    d.x("""DELETE FROM playlist_tracks WHERE track_id=? AND id NOT IN
           (SELECT MIN(id) FROM playlist_tracks WHERE track_id=? GROUP BY playlist_id)""", (keep, keep))
    d.x("UPDATE play_history SET track_id=? WHERE track_id=?", (keep, gone))
    d.x("UPDATE downtify_imports SET track_id=? WHERE track_id=?", (keep, gone))
    d.x("DELETE FROM navidrome_links WHERE track_id=?", (gone,))
    for q in d.q("SELECT user_id, items FROM queue_state"):
        items = jload(q["items"], [])
        if any(isinstance(it, dict) and it.get("track_id") == gone for it in items):
            for it in items:
                if isinstance(it, dict) and it.get("track_id") == gone:
                    it["track_id"] = keep
            d.x("UPDATE queue_state SET items=? WHERE user_id=?", (jdump(items), q["user_id"]))


def _fill_gaps(d, keep: int, gone: int):
    """The kept copy takes over details only the removed copy had (cover, lyrics, album, year, ISRC...)."""
    k = d.one("SELECT * FROM tracks WHERE id=?", (keep,))
    g = d.one("SELECT * FROM tracks WHERE id=?", (gone,))
    sets = {}
    for col in ("cover_id", "album_id", "year", "isrc", "composer", "label", "lyrics_text", "lyrics_lrc"):
        if not k[col] and g[col]:
            sets[col] = g[col]
    if sets.get("lyrics_text") or sets.get("lyrics_lrc"):
        sets["has_lyrics"] = 1
    if sets:
        d.x(f"UPDATE tracks SET {', '.join(f'{c}=?' for c in sets)}, updated_at=? WHERE id=?",
            (*sets.values(), now(), keep))


def apply(gs, wanted: list[dict], user_id=None) -> dict:
    """Remove the duplicates the admin confirmed. Each entry is {"keep": id, "remove": [ids]} from find_groups; it is
    checked against a fresh scan, so a song that changed since the preview is left alone."""
    d = gs.db
    fresh = {g["keep"]: g for g in find_groups(d)}
    together = {}
    for g in fresh.values():
        for i in [g["keep"], *g["remove"]]:
            together[i] = g["keep"]
    removed, skipped, ids = 0, 0, []
    with d.tx():
        for w in wanted:
            keep = int(w.get("keep") or 0)
            for gone in w.get("remove") or []:
                gone = int(gone)
                if gone == keep or keep not in together or together.get(gone) != together.get(keep):
                    skipped += 1
                    continue
                _fill_gaps(d, keep, gone)
                _move_refs(d, keep, gone)
                d.x("UPDATE tracks SET deleted_at=?, updated_at=? WHERE id=? AND deleted_at IS NULL", (now(), now(), gone))
                core.audit(d, "track.duplicate_removed", gone, {"kept": keep}, user_id=user_id)
                removed += 1
                ids.append(gone)
    log.info("Recheck songs removed %d duplicates (%d skipped)", removed, skipped)
    return {"removed": removed, "skipped": skipped, "ids": ids}
