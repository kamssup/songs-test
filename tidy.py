"""Tidy song names and fill in missing details.

Many uploads are videos saved from the web, so their names look like
"SEETI MAAR Full VideoSong", "Tesher - Jalebi Baby (Official Music Video)" or
"Selfie Pulla Full Video Song | Kaththi | Vijay". tidy_meta() turns those into a clean title, an artist and an album
where the name holds them, and never overwrites an artist or album the file's tags or the uploader gave.

lookup() asks MusicBrainz (and Cover Art Archive for the picture) for the details still missing. It only accepts a
close match, only fills empty fields, and quietly gives up when the server is offline.
"""
from __future__ import annotations

import json
import logging
import re
import threading
import time
import unicodedata
import urllib.parse
import urllib.request

log = logging.getLogger("songs.tidy")

# Words that describe the upload, not the song. Matched as whole phrases, in brackets or at the end.
_JUNK = [
    r"official\s+(?:music\s+|lyrical\s+|lyric\s+|full\s+)?(?:video|audio|song|visuali[sz]er|trailer)(?:\s+song)?",
    r"full\s+(?:video\s*song|video|song|audio(?:\s+song)?|hd\s+video(?:\s+song)?)",
    r"(?:lyrical|lyric|lyrics)\s+(?:video|song)?", r"lyrics?", r"lyrical",
    r"video\s*song", r"audio\s+song", r"music\s+video", r"video", r"audio",
    r"(?:4k|8k|hd|hq|uhd|full\s*hd|1080p|720p|480p|360p)(?:\s+(?:video|audio|quality|remastered))?",
    r"remastered\s+\d{4}|\d{4}\s+remaster(?:ed)?", r"color\s*coded", r"with\s+lyrics", r"explicit",
    r"(?:dolby\s+)?atmos", r"5\.1(?:\s+surround)?", r"bass\s+boosted", r"slowed(?:\s*\+\s*reverb)?",
    r"\d{3,4}p", r"new\s+song", r"latest\s+song", r"trending", r"m/?v",
]
_JUNK_RE = "(?:" + "|".join(_JUNK) + ")"
_BRACKET_JUNK = re.compile(r"\s*[(\[{]\s*" + _JUNK_RE + r"(?:\s*[|/,&+-]\s*" + _JUNK_RE + r")*\s*[)\]}]", re.I)
_TRAIL_JUNK = re.compile(r"(?:\s*[-|:–—]?\s*" + _JUNK_RE + r")+\s*$", re.I)
_FROM = re.compile(r"\s*[(\[]\s*from\s+[\"“”']?(.+?)[\"“”']?\s*[)\]]", re.I)
_DASH = re.compile(r"\s+[-–—]\s+")
# "Jalabulajangu Video Sivakarthikeyan": a description word in the middle starts the credits; the song name is before it.
_MID_CUT = re.compile(r"^(\S.*?\S)\s+(?:full\s+video\s*song|video\s*song|full\s+video|lyrical(?:\s+video)?|lyric\s+video|video)\b\s+\S.*$", re.I)
_SPACES = re.compile(r"\s+")


def _squash(s: str) -> str:
    s = _SPACES.sub(" ", s or "").strip()
    return s.strip(" -–—|:_~.,;").strip()


def _drop_junk(s: str) -> str:
    prev = None
    while prev != s:                      # "(Official Video) [HD]" needs more than one pass
        prev = s
        s = _BRACKET_JUNK.sub("", s)
        s = _TRAIL_JUNK.sub("", s)
        s = _squash(s)
    return re.sub(r"\(\s*\)|\[\s*\]", "", s).strip()


def _smart_case(s: str) -> str:
    """ALL CAPS titles read as shouting: "SEETI MAAR" becomes "Seeti Maar". Mixed case is left as typed."""
    letters = [ch for ch in s if ch.isalpha()]
    if len(letters) < 4 or any(ch.islower() for ch in letters):
        return s
    small = {"a", "an", "and", "the", "of", "in", "on", "to", "for", "at", "by", "or", "feat.", "ft."}
    out = []
    for i, w in enumerate(s.split(" ")):
        lw = w.lower()
        if i and lw in small:
            out.append(lw)
        elif len(w) <= 3 and w.isalpha() and w in ("DJ", "MC", "UK", "USA", "BTS", "AR", "II", "III", "IV"):
            out.append(w)
        else:
            out.append(lw[:1].upper() + lw[1:])
    return " ".join(out)


def _split_artists(s: str) -> list[str]:
    parts = re.split(r"\s*(?:,|&|\band\b|\bx\b|\bft\.?|\bfeat\.?|\bfeaturing\b)\s*", s, flags=re.I)
    return [p for p in (_squash(x) for x in parts) if p][:8]


def tidy_title(raw: str, has_artist: bool, has_album: bool, artist_names=()) -> dict:
    """Clean one title. Returns {"title"} plus "artists" and "album" when the name holds them and they are missing.

    "artists_guess" is True when the artist came from "Left - Right" alone: film songs are often named
    "Film - Song", so a lookup may move that name to the album instead.
    """
    out: dict = {}
    s = unicodedata.normalize("NFC", str(raw or ""))
    s = s.replace("_", " ") if s.count("_") >= 2 and " " not in s else s
    s = _squash(re.sub(r"(\w)\(", r"\1 (", s))
    if not s:
        return {"title": raw}
    m = _FROM.search(s)                                    # Butta Bomma (From "Ala Vaikunthapurramuloo")
    if m:
        if not has_album:
            out["album"] = _squash(m.group(1))
        s = _squash(s[:m.start()] + s[m.end():])
    # "Song | Film | Actor | Label": the first part is the song; the rest are credits.
    parts = [p for p in (_squash(x) for x in s.split("|")) if p] or [s]
    first = parts[0]
    bits = _DASH.split(first, maxsplit=1)
    if len(bits) == 2 and bits[0] and _drop_junk(bits[1]) and len(bits[0]) <= 80:
        left, right = bits
        if left.startswith("#"):                           # "#AlaVaikunthapurramuloo - ButtaBomma": a hashtag names the film
            if not has_album and "album" not in out:
                out["album"] = re.sub(r"#(\w)", r"\1", left)
        elif not has_artist:
            names = _split_artists(_drop_junk(re.sub(r"#(\w)", r"\1", left)))
            if names:
                out["artists"] = [_smart_case(n) for n in names]
                out["artists_guess"] = True
        elif _key(left) not in {_key(a) for a in artist_names}:
            right = first                                  # the tags name a different artist: keep the whole name
        s = right
    else:
        s = first
        if len(parts) > 1 and not has_album and "album" not in out:   # "Selfie Pulla Full Video Song | Kaththi | Vijay"
            album = _drop_junk(re.sub(r"#(\w)", r"\1", parts[1]))
            if album:
                out["album"] = album
    s = re.sub(r"#(\w)", r"\1", s)
    s = _drop_junk(s)
    m = _MID_CUT.match(s)
    if m:
        s = m.group(1)
    s = _smart_case(_drop_junk(s))
    out["title"] = s or _squash(str(raw))
    if "album" in out:
        a = _smart_case(_drop_junk(out["album"]))
        if a and _key(a) != _key(out["title"]):
            out["album"] = a
        else:
            out.pop("album")
    return out


def tidy_meta(meta: dict, keep=()) -> dict:
    """Tidy an upload's metadata dict in place-safe fashion. Keys in `keep` (set by the uploader) are left alone."""
    meta = dict(meta)
    if "artists" not in keep and "artist" not in keep and isinstance(meta.get("artists"), list):
        # Songs saved from YouTube name the channel: "Anirudh Ravichander - Topic" is Anirudh Ravichander.
        meta["artists"] = [re.sub(r"\s+-\s+topic$", "", a, flags=re.I).strip() or a for a in meta["artists"]]
    if "title" in keep or not meta.get("title"):
        return meta
    has_artist = bool(meta.get("artists") or meta.get("artist")) or "artists" in keep or "artist" in keep
    has_album = bool(meta.get("album")) or "album" in keep
    names = meta.get("artists") or ([x.strip() for x in str(meta.get("artist") or "").split(";") if x.strip()])
    t = tidy_title(meta["title"], has_artist, has_album, names if isinstance(names, list) else [])
    meta["title"] = t["title"]
    if "artists" in t:
        meta["artists"] = t["artists"]
        meta.pop("artist", None)
        if t.get("artists_guess"):
            meta["_artists_guess"] = True
    if "album" in t:
        meta["album"] = t["album"]
    return meta


# --------------------------------------------------------------------------- online lookup
MB = "https://musicbrainz.org/ws/2/recording"
CAA = "https://coverartarchive.org/release/{}/front-500"
UA = "Songs/1.1 (self-hosted music server)"
_rate = threading.Lock()
_last = [0.0]


def _key(s: str) -> str:
    s = unicodedata.normalize("NFKD", (s or "").casefold())
    return re.sub(r"[^0-9a-z]+", "", "".join(ch for ch in s if not unicodedata.combining(ch)))


def _http(url: str, timeout=10, binary=False):
    with _rate:                                   # MusicBrainz asks for at most one request a second
        wait = 1.1 - (time.monotonic() - _last[0])
        if wait > 0:
            time.sleep(wait)
        _last[0] = time.monotonic()
    req = urllib.request.Request(url, headers={"User-Agent": UA, "Accept": "application/json"})
    with urllib.request.urlopen(req, timeout=timeout) as r:
        data = r.read(8 * 1024 * 1024)
    return data if binary else json.loads(data.decode("utf-8"))


def _q(s: str) -> str:
    return '"' + re.sub(r'(["\\])', r"\\\1", s) + '"'


def best_match(recs: list, title: str, artists: list[str]) -> dict | None:
    """The first recording that really is this song: high score, same title, and the same artist when one is known."""
    tk = _key(title)
    ak = {_key(a) for a in artists if a}
    for r in recs or []:
        if int(r.get("score") or 0) < 90:
            continue
        rt = _key(r.get("title"))
        if not rt or not (rt == tk or (len(tk) > 5 and (rt.startswith(tk) or tk.startswith(rt)))):
            continue
        names = [c.get("name") or (c.get("artist") or {}).get("name") or "" for c in r.get("artist-credit") or [] if isinstance(c, dict)]
        if ak and not ({_key(n) for n in names} & ak):
            continue
        rels = r.get("releases") or []
        rel = next((x for x in rels if x.get("status") == "Official" and (x.get("release-group") or {}).get("primary-type") in ("Album", "Single", "EP")), None) \
            or next((x for x in rels if x.get("status") == "Official"), None) or (rels[0] if rels else None)
        year = None
        if rel and re.match(r"\d{4}", str(rel.get("date") or "")):
            year = int(str(rel["date"])[:4])
        return {"artists": [n for n in names if n], "album": (rel or {}).get("title"), "year": year,
                "release_id": (rel or {}).get("id")}
    return None


def lookup(title: str, artists: list[str] | None = None, album: str | None = None, http=None) -> dict | None:
    """Ask MusicBrainz about one song. Returns {"artists", "album", "year", "release_id"} or None."""
    http = http or _http
    if not title or len(title) < 2:
        return None
    artists = artists or []
    q = "recording:" + _q(title)
    if artists:
        q += " AND artist:" + _q(artists[0])
    elif album:
        q += " AND release:" + _q(album)
    try:
        res = http(f"{MB}?query={urllib.parse.quote(q)}&fmt=json&limit=8")
    except Exception as e:
        log.info("music lookup for %r skipped: %s", title, e)
        return None
    return best_match(res.get("recordings") if isinstance(res, dict) else None, title, artists)


def cover_for(release_id: str, http=None) -> bytes | None:
    http = http or _http
    if not release_id or not re.fullmatch(r"[0-9a-f-]{36}", release_id):
        return None
    try:
        data = http(CAA.format(release_id), timeout=15, binary=True)
        return data if data and data[:3] == b"\xff\xd8\xff" or (data and data[:8] == b"\x89PNG\r\n\x1a\n") else None
    except Exception as e:
        log.info("cover lookup for %s skipped: %s", release_id, e)
        return None
