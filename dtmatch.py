"""Finding a song on YouTube when Downtify's own search gives up, and spotting songs already in the library.

Downtify searches YouTube Music, then YouTube, with the song's full title and every credited artist. Film songs from
Spotify often fail that: their titles carry ' - From "Film"', the credited singers differ from the uploader, and the
romanised spelling varies (Ponaal / Ponal, Vandhu / Vanthu). Songs then searches again with simpler words, compares
titles loosely and checks the length, and hands Downtify the video it found.
"""
from __future__ import annotations

import difflib
import re
import unicodedata

# ' - From "Film"', '(From "Film")', '[From Film]', and the common typo 'Form'
_FROM_RE = re.compile(r"""\s*(?:-\s*)?[\(\[]?\s*(?:from|form)\s+(?:the\s+)?(?:film\s+|movie\s+)?["“'‘]?([^"”'’\)\]]+?)["”'’]?\s*[\)\]]?\s*$""",
                      re.IGNORECASE)
_BRACKETS_RE = re.compile(r"\s*[\(\[][^\)\]]*[\)\]]")
_DASH_TAIL_RE = re.compile(r"\s+-\s+(?:(?:\d{4}\s+)?remaster(?:ed)?(?:\s+\d{4})?(?:\s+version)?|original motion picture soundtrack|"
                           r"from .*|version.*|male|female|duet|.*mix)\s*$", re.IGNORECASE)
_SOUNDTRACK_RE = re.compile(r"\s*[\(\[]?\s*(?:original\s+motion\s+picture\s+soundtrack|original\s+soundtrack|o\.?s\.?t\.?)"
                            r"\s*[\)\]]?\s*$", re.IGNORECASE)
# words that mark a different recording than the one asked for
_VARIANT_WORDS = ("karaoke", "instrumental", "cover", "remix", "slowed", "reverb", "lofi", "lo-fi", "8d", "bgm",
                  "ringtone", "whatsapp status", "status", "mashup", "reprise", "nightcore", "sped up", "speed up",
                  "lyrical video", "tamil lyrics", "lyrics in", "piano", "flute", "violin", "guitar")


def clean_title(name: str) -> tuple[str, str]:
    """('Yaarai Nambi', 'Bama Vijayam') from 'Yaarai Nambi - From "Bama Vijayam"'."""
    name = (name or "").strip()
    film = ""
    m = _FROM_RE.search(name)
    if m and m.start() > 0:
        film = m.group(1).strip(" -\"'")
        name = name[:m.start()]
    name = _DASH_TAIL_RE.sub("", name)
    name = _BRACKETS_RE.sub("", name)
    return re.sub(r"\s+", " ", name).strip(" -.,"), film


def film_name(album: str) -> str:
    album = _SOUNDTRACK_RE.sub("", (album or "").strip())
    return _BRACKETS_RE.sub("", album).strip(" -")


def plain(s: str) -> str:
    """Lowercase letters and digits only, accents dropped."""
    s = unicodedata.normalize("NFKD", s or "")
    s = "".join(ch for ch in s if not unicodedata.combining(ch)).lower()
    return re.sub(r"[^\w]+", " ", s, flags=re.UNICODE).replace("_", " ").strip()


def loose(s: str) -> str:
    """A spelling-tolerant key for romanised titles: Ponaal Pogattum and Ponal Pogatum give the same key."""
    s = plain(s)
    for a, b in (("zh", "l"), ("th", "t"), ("dh", "d"), ("bh", "b"), ("kh", "k"), ("gh", "g"), ("ph", "p"),
                 ("sh", "s"), ("ch", "c"), ("w", "v"), ("ee", "i"), ("oo", "u"), ("y", "i"),
                 # Tamil and other Indian scripts don't write voicing the way English does: Dhendral / Thendral
                 ("d", "t"), ("b", "p"), ("g", "k")):
        s = s.replace(a, b)
    s = re.sub(r"(.)\1+", r"\1", s)                 # double letters
    s = re.sub(r"(?<=\w)[aeiou](?=\b)", "", s)      # a trailing vowel often comes and goes (Vandhu / Vandh)
    return re.sub(r"\s+", " ", s).strip()


def title_score(want: str, got: str) -> float:
    """0..1, how well a found title matches the song's title (after cleaning both)."""
    a, b = loose(clean_title(want)[0]), loose(clean_title(got)[0])
    if not a or not b:
        return 0.0
    if a == b:
        return 1.0
    # an upload titled 'Yaarai Nambi | Bama Vijayam | TMS' still holds the whole title
    if len(a) >= 5 and (f" {a} " in f" {b} " or b.startswith(a)):
        return 0.92
    if len(b) >= 5 and f" {b} " in f" {a} ":
        return 0.85
    return difflib.SequenceMatcher(None, a, b).ratio()


def _variant(want: str, got: str) -> bool:
    w, g = plain(want), plain(got)
    return any(word in g and word not in w for word in _VARIANT_WORDS)


def artists_of(song: dict) -> list[str]:
    a = song.get("artists") or []
    if isinstance(a, str):
        a = [a]
    return [str(x) for x in a if str(x).strip()]


def queries(song: dict) -> list[str]:
    """Simpler searches, best first, without repeats."""
    title, film = clean_title(str(song.get("name") or song.get("title") or ""))
    film = film or film_name(str(song.get("album_name") or ""))
    artists = artists_of(song)
    main = artists[0] if artists else ""
    out = []
    for q in (f"{title} {main}", f"{title} {film}" if film and plain(film) != plain(title) else "",
              f"{main} {title} {film}" if film else "", f"{title} {film} song" if film else "", title):
        q = re.sub(r"\s+", " ", q).strip()
        if q and plain(q) not in [plain(x) for x in out]:
            out.append(q)
    return out


def _duration(x) -> int:
    try:
        v = float(x or 0)
    except (TypeError, ValueError):
        return 0
    return int(v / 1000) if v > 100000 else int(v)


def score(song: dict, cand: dict, plain_youtube=False) -> float | None:
    """How good a found video is for the song, or None when it is not the song.

    cand: {'title', 'artists' (list), 'channel', 'album', 'duration' (seconds)}."""
    want = str(song.get("name") or song.get("title") or "")
    got = str(cand.get("title") or "")
    if not got or _variant(want, got):
        return None
    ts = title_score(want, got)
    if ts < 0.78:
        return None
    d_want, d_got = _duration(song.get("duration")), _duration(cand.get("duration"))
    diff = abs(d_want - d_got) if d_want and d_got else None
    limit = max(20, d_want * 0.1) + (15 if plain_youtube else 0)
    if diff is not None and diff > limit:
        return None
    if diff is None and ts < 0.9:
        return None          # without a length to check, only a near-exact title
    s = ts * 2
    others = " ".join([*(cand.get("artists") or []), str(cand.get("channel") or ""), got, str(cand.get("album") or "")])
    ol = loose(others)
    if any(loose(a) and loose(a) in ol for a in artists_of(song)):
        s += 0.6
    film = clean_title(want)[1] or film_name(str(song.get("album_name") or ""))
    if film and loose(film) and loose(film) in ol:
        s += 0.4
    if diff is not None:
        s -= diff / 60
    if not plain_youtube:
        s += 0.2             # YouTube Music uploads are cleaner
    return s


def best(song: dict, cands: list[dict], plain_youtube=False) -> dict | None:
    scored = [(score(song, c, plain_youtube), i, c) for i, c in enumerate(cands) if c.get("id")]
    scored = [x for x in scored if x[0] is not None]
    if not scored:
        return None
    scored.sort(key=lambda x: (-x[0], x[1]))
    return scored[0][2]


# --------------------------------------------------------------------------- already in the library
def in_library(d, song: dict, index: list | None = None) -> int | None:
    """The id of a library song that is this song (same ISRC, or the same title by the same artist), else None."""
    isrc = str(song.get("isrc") or "").strip().upper()
    if isrc:
        r = d.one("SELECT id FROM tracks WHERE UPPER(isrc)=? AND deleted_at IS NULL LIMIT 1", (isrc,))
        if r:
            return r["id"]
    sid = str(song.get("song_id") or song.get("url") or "")
    if sid:
        r = d.one("""SELECT i.track_id FROM downtify_imports i JOIN tracks t ON t.id=i.track_id
                     WHERE i.job_key=? AND i.status='done' AND t.deleted_at IS NULL LIMIT 1""", (sid,))
        if r:
            return r["track_id"]
    title = loose(clean_title(str(song.get("name") or ""))[0])
    artists = {loose(a) for a in artists_of(song) if loose(a)}
    if not title or not artists:
        return None
    want_d = _duration(song.get("duration"))
    for tid, t_title, names, dur_ms in (index if index is not None else library_index(d)):
        if t_title != title or not names & artists:
            continue
        if want_d and dur_ms and abs(want_d - dur_ms / 1000) > 15:
            continue         # another recording of the same song
        return tid
    return None


def same_song(a: dict, b: dict) -> bool:
    """Two song objects (from Downtify) that are the same song: same id, or same title by a shared artist and
    about the same length. A song in several playlists comes with the same id; on an album and a single, not."""
    ia, ib = str(a.get("song_id") or a.get("url") or ""), str(b.get("song_id") or b.get("url") or "")
    if ia and ia == ib:
        return True
    ta, tb = loose(clean_title(str(a.get("name") or ""))[0]), loose(clean_title(str(b.get("name") or ""))[0])
    if not ta or ta != tb:
        return False
    if not ({loose(x) for x in artists_of(a)} - {""}) & ({loose(x) for x in artists_of(b)} - {""}):
        return False
    da, db_ = _duration(a.get("duration")), _duration(b.get("duration"))
    return not (da and db_ and abs(da - db_) > 15)


def library_index(d) -> list[tuple]:
    """(id, title key, artist keys, duration) for every song in the library, built once per batch."""
    out = []
    for r in d.q("""SELECT t.id, t.title, t.duration_ms, GROUP_CONCAT(a.name, '|') names FROM tracks t
                    LEFT JOIN track_artists ta ON ta.track_id=t.id LEFT JOIN artists a ON a.id=ta.artist_id
                    WHERE t.deleted_at IS NULL GROUP BY t.id"""):
        out.append((r["id"], loose(clean_title(r["title"])[0]), {loose(n) for n in (r["names"] or "").split("|") if n},
                    r["duration_ms"]))
    return out
