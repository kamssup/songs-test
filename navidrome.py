"""Navidrome inside Songs.

Songs runs Navidrome as a helper process on 127.0.0.1 and serves it at /navidrome on the Songs address, so apps that
speak the Subsonic API (Symfonium, Feishin, Tempo, DSub, ...) can play the Songs library. Songs stays in charge:

- Library: every published song gets a hard link in Navidrome's music folder (Artist/Album/NN Title [id].ext, plus a
  cover.jpg per folder). Navidrome reads tags, not Songs' database, so a song whose file tags differ from its names in
  Songs gets a tagged copy of its own there instead of a link. The stored file itself is never changed, because Songs
  streams it and phones keep it in their cache. Hard links share the stored file, so most songs take no extra space.
- Accounts: Songs makes Navidrome's admin account itself and a Navidrome account per Songs user who asks for one
  (Account > Other music apps). Accounts of users who are disabled or removed in Songs are removed from Navidrome.
- Web: Navidrome trusts Songs (127.0.0.1) to say who is signed in, so its web player opens already signed in.
"""
from __future__ import annotations

import hashlib
import json
import logging
import os
import re
import secrets
import shutil
import threading
import time
import unicodedata
from pathlib import Path

import core
from core import ApiError, jdump, now

log = logging.getLogger("songs.navidrome")

BASE_PATH = "/navidrome"
ADMIN_USER = "songs-admin"
SUBSONIC_API = "1.16.1"
CLIENT = "songs"


# --------------------------------------------------------------------------- paths and settings
def home(c) -> Path:
    return c.data / "navidrome"


def music_dir(c) -> Path:
    return home(c) / "music"


def creds_path(c) -> Path:
    return home(c) / "songs-admin.json"


def port(c) -> int:
    return int(os.environ.get("GSONGS_NAVIDROME_PORT") or 4533)


def internal_url(c) -> str:
    return f"http://127.0.0.1:{port(c)}{BASE_PATH}"


def public_url(c) -> str:
    base = c.base_url
    if not base:
        try:
            from flask import request
            base = request.host_url.rstrip("/")
        except RuntimeError:
            base = ""
    return base + BASE_PATH


def env_allows(c) -> bool:
    return core._bool(os.environ.get("GSONGS_NAVIDROME"), True)


def enabled(d, c) -> bool:
    return env_allows(c) and bool(core.get_setting(d, "navidrome_enabled"))


def write_tags_on(d) -> bool:
    return bool(core.get_setting(d, "navidrome_write_tags"))


def child_env(c, extra_env) -> dict:
    nd = home(c)
    env = extra_env({
        "ND_MUSICFOLDER": str(music_dir(c)),
        "ND_DATAFOLDER": str(nd / "data"),
        "ND_CACHEFOLDER": str(nd / "cache"),
        "ND_ADDRESS": "127.0.0.1",
        "ND_PORT": str(port(c)),
        "ND_BASEURL": BASE_PATH,
        # Songs triggers scans after each change; the hourly one is a safety net, the watcher catches the rest.
        "ND_SCANNER_SCHEDULE": "@every 1h",
        "ND_SCANNER_WATCHERWAIT": "10s",
        "ND_ENABLEINSIGHTSCOLLECTOR": "false",
        "ND_ENABLEEXTERNALSERVICES": "true",
        "ND_EXTAUTH_TRUSTEDSOURCES": "127.0.0.1/32",
        "ND_EXTAUTH_USERHEADER": "Remote-User",
        "ND_AUTOCREATEUSERS": "false",
        "ND_DEFAULTTHEME": "Spotify-ish",
        "ND_LOGLEVEL": "info",
        # Songs' own library is the source of truth: don't let Navidrome's UI delete or edit files.
        "ND_ENABLEDOWNLOADS": "true",
        "ND_ENABLESHARING": "false",
    })
    return env


# --------------------------------------------------------------------------- client
class NavidromeError(Exception):
    pass


class Client:
    def __init__(self, c, timeout=15):
        self.c, self.timeout = c, timeout
        self._token = None
        self._token_at = 0.0
        self._lock = threading.Lock()

    @property
    def base(self) -> str:
        return internal_url(self.c)

    def _req(self, method, path, **kw):
        import requests
        kw.setdefault("timeout", self.timeout)
        try:
            return requests.request(method, self.base + path, **kw)
        except requests.RequestException as e:
            raise NavidromeError(f"Navidrome is not answering: {e.__class__.__name__}")

    def ping(self) -> dict | None:
        """The Subsonic ping, which says the server's version. Navidrome logs two warnings for each one (it has no user),
        so health checks use alive() instead."""
        try:
            r = self._req("GET", "/rest/ping", params={"f": "json", "v": SUBSONIC_API, "c": CLIENT}, timeout=4)
            return r.json().get("subsonic-response")
        except (NavidromeError, ValueError):
            return None

    def alive(self) -> bool:
        """Whether Navidrome answers, from its health check at /ping (outside the base path), which it doesn't log.
        Every Songs web process asks every few seconds: /rest/ping wrote ~150,000 warning lines a day to navidrome.log."""
        import requests
        try:
            r = requests.get(f"http://127.0.0.1:{port(self.c)}/ping", timeout=4)
        except requests.RequestException:
            return False
        if r.status_code == 200:
            return True
        return self.ping() is not None        # a Navidrome without /ping

    # admin account ------------------------------------------------------------
    def admin_creds(self) -> dict | None:
        p = creds_path(self.c)
        try:
            return json.loads(p.read_text())
        except (OSError, ValueError):
            return None

    def ensure_admin(self) -> dict:
        """Make Navidrome's first (admin) account on a new install and keep its password in the data folder."""
        cr = self.admin_creds()
        if cr:
            return cr
        pw = secrets.token_urlsafe(24)
        r = self._req("POST", "/auth/createAdmin", json={"username": ADMIN_USER, "password": pw})
        if r.status_code != 200:
            raise NavidromeError("Navidrome already has an admin account that Songs did not make. "
                                 "Remove the folder navidrome/data in Songs' data folder to start Navidrome fresh.")
        cr = {"username": ADMIN_USER, "password": pw}
        p = creds_path(self.c)
        p.parent.mkdir(parents=True, exist_ok=True)
        fd = os.open(p.with_suffix(".tmp"), os.O_WRONLY | os.O_CREAT | os.O_TRUNC, 0o600)
        with os.fdopen(fd, "w") as fh:
            json.dump(cr, fh)
        os.replace(p.with_suffix(".tmp"), p)
        log.info("Navidrome admin account made")
        return cr

    def _login(self) -> str:
        with self._lock:
            if self._token and time.time() - self._token_at < 3600:
                return self._token
            cr = self.admin_creds()
            if not cr:
                raise NavidromeError("Navidrome is not set up yet.")
            r = self._req("POST", "/auth/login", json={"username": cr["username"], "password": cr["password"]})
            if r.status_code != 200:
                raise NavidromeError("Songs could not sign in to Navidrome.")
            self._token, self._token_at = r.json()["token"], time.time()
            return self._token

    def native(self, method, path, **kw):
        for attempt in (0, 1):
            h = {"X-ND-Authorization": "Bearer " + self._login()}
            r = self._req(method, "/api" + path, headers=h, **kw)
            if r.status_code == 401 and attempt == 0:
                self._token = None
                continue
            if r.status_code >= 400:
                raise NavidromeError(f"Navidrome answered {r.status_code} to {method} {path}")
            return r.json() if r.content else {}

    def subsonic(self, endpoint, **params):
        cr = self.admin_creds()
        if not cr:
            raise NavidromeError("Navidrome is not set up yet.")
        salt = secrets.token_hex(6)
        tok = hashlib.md5((cr["password"] + salt).encode()).hexdigest()
        q = {"u": cr["username"], "t": tok, "s": salt, "v": SUBSONIC_API, "c": CLIENT, "f": "json", **params}
        r = self._req("GET", "/rest/" + endpoint, params=q)
        try:
            out = r.json()["subsonic-response"]
        except (ValueError, KeyError):
            raise NavidromeError(f"Navidrome gave an unreadable answer to {endpoint}")
        if out.get("status") != "ok":
            raise NavidromeError((out.get("error") or {}).get("message") or endpoint + " failed")
        return out

    def start_scan(self, full=False):
        return self.subsonic("startScan", **({"fullScan": "true"} if full else {})).get("scanStatus") or {}

    def scan_status(self) -> dict:
        return self.subsonic("getScanStatus").get("scanStatus") or {}

    # users -------------------------------------------------------------------
    def users(self) -> list[dict]:
        return self.native("GET", "/user")

    def create_user(self, username, name, password) -> str:
        r = self.native("POST", "/user", json={"userName": username, "name": name or username, "password": password,
                                                "isAdmin": False})
        return r["id"]

    def set_password(self, nd_id, username, name, password):
        self.native("PUT", f"/user/{nd_id}", json={"id": nd_id, "userName": username, "name": name or username,
                                                   "password": password, "isAdmin": False})

    def delete_user(self, nd_id):
        try:
            self.native("DELETE", f"/user/{nd_id}")
        except NavidromeError as e:
            if "404" not in str(e):
                raise


# --------------------------------------------------------------------------- library mirror
_UNSAFE = re.compile(r'[\x00-\x1f/\\:*?"<>|]+')


def safe_name(s, fallback="Unknown", limit=80) -> str:
    s = unicodedata.normalize("NFC", str(s or "")).strip()
    s = _UNSAFE.sub("_", s).strip(" .")
    if not s or s in (".", ".."):
        s = fallback
    b = s.encode("utf-8")[:limit * 3]
    return b.decode("utf-8", "ignore").strip(" .")[:limit] or fallback


def _desired(d, c) -> dict[int, dict]:
    """What Navidrome's folder should hold: one entry per published song, with the tags Songs wants in its file."""
    rows = d.q("""SELECT t.id, t.title, t.track_no, t.disc_no, t.year, t.genres, t.composer, t.lyrics_text, t.lyrics_lrc,
                         t.cover_id, t.isrc, al.title album, al.cover_id album_cover, al.year album_year, aa.name album_artist
                  FROM tracks t LEFT JOIN albums al ON al.id=t.album_id LEFT JOIN artists aa ON aa.id=al.album_artist_id
                  WHERE t.status='published' AND t.deleted_at IS NULL""")
    if not rows:
        return {}
    ids = [r["id"] for r in rows]
    files, artists = {}, {}
    for i in range(0, len(ids), 500):
        chunk = ids[i:i + 500]
        qm = ",".join("?" * len(chunk))
        for f in d.q(f"SELECT track_id, kind, path FROM track_files WHERE kind IN ('original','main') AND track_id IN ({qm})", chunk):
            # the original (as uploaded, often lossless) is the best copy when Songs also keeps a converted one
            if f["kind"] == "original" or f["track_id"] not in files:
                files[f["track_id"]] = f["path"]
        for a in d.q(f"""SELECT ta.track_id, ar.name FROM track_artists ta JOIN artists ar ON ar.id=ta.artist_id
                          WHERE ta.track_id IN ({qm}) ORDER BY ta.track_id, ta.position""", chunk):
            artists.setdefault(a["track_id"], []).append(a["name"])
    out = {}
    for r in rows:
        rel = files.get(r["id"])
        if not rel:
            continue
        src = core.data_path(c, rel)
        names = artists.get(r["id"]) or []
        artist = names[0] if names else (r["album_artist"] or "Unknown Artist")
        album = r["album"] or r["title"]
        album_artist = r["album_artist"] or artist
        try:
            genres = json.loads(r["genres"] or "[]")
        except ValueError:
            genres = []
        tags = {"title": r["title"], "artist": "; ".join(names) or artist, "artists": names or [artist], "album": album,
                "albumartist": album_artist, "tracknumber": r["track_no"], "discnumber": r["disc_no"],
                "date": r["year"] or r["album_year"], "genre": "; ".join(genres) if genres else None,
                "composer": r["composer"], "isrc": r["isrc"], "lyrics": r["lyrics_lrc"] or r["lyrics_text"]}
        tags = {k: v for k, v in tags.items() if v not in (None, "", [])}
        num = f"{int(r['track_no']):02d} - " if r["track_no"] else ""
        rel_link = Path(safe_name(album_artist, "Unknown Artist")) / safe_name(album, "Unknown Album") / \
            f"{num}{safe_name(r['title'], 'Untitled', 120)} [{r['id']}]{src.suffix.lower()}"
        cover = r["cover_id"] or r["album_cover"]
        tfp = hashlib.sha256(jdump(tags).encode()).hexdigest()[:24]
        fp = hashlib.sha256(f"{rel_link}|{rel}|{tfp}|{cover}".encode()).hexdigest()[:24]
        out[r["id"]] = {"src": src, "rel_src": rel, "link": rel_link, "tags": tags, "tags_fp": tfp, "fp": fp, "cover": cover}
    return out


def _easy(tags: dict) -> dict:
    """Songs' names as mutagen's easy tag names, empty ones left out."""
    easy = {"title": tags.get("title"), "artist": tags.get("artists") or tags.get("artist"),
            "album": tags.get("album"), "albumartist": tags.get("albumartist"),
            "tracknumber": str(tags["tracknumber"]) if tags.get("tracknumber") else None,
            "discnumber": str(tags["discnumber"]) if tags.get("discnumber") else None,
            "date": str(tags["date"]) if tags.get("date") else None, "genre": tags.get("genre"),
            "composer": tags.get("composer"), "isrc": tags.get("isrc")}
    return {k: (v if isinstance(v, list) else [str(v)]) for k, v in easy.items() if v not in (None, "", [])}


# What Navidrome shows a song by; the other tags (genre, composer, ...) don't need a separate copy on their own.
_MATCH_KEYS = ("title", "artist", "album", "albumartist", "tracknumber", "discnumber")


def tags_match(path: Path, tags: dict) -> bool:
    """True when the file already carries Songs' names, so Navidrome can share the stored file as it is."""
    import mutagen
    try:
        f = mutagen.File(str(path), easy=True)
    except Exception:
        return False
    if f is None or f.tags is None:
        return False
    want = _easy(tags)
    for k in _MATCH_KEYS:
        if k not in want:
            continue
        try:
            have = [str(x).strip() for x in (f.get(k) or [])]
        except Exception:
            return False
        exp = [str(x).strip() for x in want[k]]
        if k in ("tracknumber", "discnumber"):
            have, exp = [x.split("/")[0].lstrip("0") for x in have], [x.split("/")[0].lstrip("0") for x in exp]
        if have != exp:
            return False
    return True


def write_tags(src: Path, tags: dict, dest: Path) -> bool:
    """Make Navidrome's own copy of a song at dest with Songs' names in its tags. The stored file (src), which Songs
    streams and phones keep in their cache, is never changed."""
    import mutagen
    dest.parent.mkdir(parents=True, exist_ok=True)
    tmp = dest.with_name(dest.name + ".tagging")
    try:
        shutil.copyfile(src, tmp)
        f = mutagen.File(str(tmp), easy=True)
        if f is None:
            return False
        if f.tags is None:
            try:
                f.add_tags()
            except Exception:
                return False
        for k, v in _easy(tags).items():
            try:
                f[k] = v
            except (KeyError, ValueError, TypeError):
                pass   # this format has no such tag
        f.save()
        if mutagen.File(str(tmp)) is None:
            return False
        os.replace(tmp, dest)
        return True
    except Exception as e:
        log.warning("could not write tags for %s: %s", dest.name, e)
        return False
    finally:
        tmp.unlink(missing_ok=True)


# Navidrome's own tagged copies take space, so Songs leaves this much free and shares the stored file beyond it.
KEEP_FREE = 1024 ** 3


def _room_for(src: Path, folder: Path) -> bool:
    try:
        folder.mkdir(parents=True, exist_ok=True)
        return shutil.disk_usage(folder).free - src.stat().st_size > KEEP_FREE
    except OSError:
        return False


def _link(src: Path, dest: Path):
    dest.parent.mkdir(parents=True, exist_ok=True)
    tmp = dest.with_name(dest.name + ".linking")
    tmp.unlink(missing_ok=True)
    try:
        os.link(src, tmp)
    except OSError:
        try:
            os.symlink(src, tmp)
        except OSError:
            shutil.copy2(src, tmp)
    os.replace(tmp, dest)


def _cover(c, d, image_id, folder: Path):
    dest = folder / "cover.jpg"
    if not image_id:
        return
    r = d.one("SELECT path FROM images WHERE id=?", (image_id,))
    if not r:
        return
    src = core.data_path(c, r["path"]) / "800.jpg"
    if not src.exists():
        return
    try:
        if dest.exists() and dest.stat().st_size == src.stat().st_size:
            return
        _link(src, dest)
    except OSError as e:
        log.debug("cover link failed: %s", e)


def _prune_empty(top: Path, start: Path):
    p = start
    while p != top and top in p.parents:
        try:
            names = [n for n in os.listdir(p) if n != "cover.jpg"]
            if names:
                return
            for n in os.listdir(p):
                (p / n).unlink(missing_ok=True)
            p.rmdir()
        except OSError:
            return
        p = p.parent


def sync_library(gs) -> dict:
    """Bring Navidrome's folder in line with the published songs. Returns counts; changed > 0 means scan again."""
    c, d = gs.cfg, gs.db
    top = music_dir(c)
    top.mkdir(parents=True, exist_ok=True)
    want = _desired(d, c)
    have = {r["track_id"]: dict(r) for r in d.q("SELECT * FROM navidrome_links")}
    tag = write_tags_on(d)
    res = {"linked": 0, "removed": 0, "tagged": 0, "untagged": 0, "errors": 0, "total": len(want)}
    for tid, w in want.items():
        h = have.get(tid)
        dest = top / w["link"]
        if h and h["fingerprint"] == w["fp"] and dest.exists():
            continue
        try:
            if not w["src"].exists():
                res["errors"] += 1
                continue
            if h and h["path"] != str(w["link"]):
                old = top / h["path"]
                old.unlink(missing_ok=True)
                _prune_empty(top, old.parent)
            # Most files already carry the right names and are shared by a hard link (no extra space). Only a song
            # whose names in Songs differ from its file's tags gets a tagged copy of its own in Navidrome's folder.
            if tag and not tags_match(w["src"], w["tags"]):
                if _room_for(w["src"], dest.parent) and write_tags(w["src"], w["tags"], dest):
                    res["tagged"] += 1
                else:
                    res["untagged"] += 1
                    _link(w["src"], dest)
            else:
                _link(w["src"], dest)
            _cover(c, d, w["cover"], dest.parent)
            d.x("""INSERT INTO navidrome_links(track_id,path,file_path,fingerprint,tags_fingerprint,synced_at) VALUES (?,?,?,?,?,?)
                   ON CONFLICT(track_id) DO UPDATE SET path=excluded.path, file_path=excluded.file_path,
                   fingerprint=excluded.fingerprint, tags_fingerprint=excluded.tags_fingerprint, synced_at=excluded.synced_at""",
                (tid, str(w["link"]), w["rel_src"], w["fp"], w["tags_fp"] if tag else (h or {}).get("tags_fingerprint"), now()))
            res["linked"] += 1
        except OSError as e:
            res["errors"] += 1
            log.warning("could not add song %s to Navidrome's folder: %s", tid, e)
    for tid, h in have.items():
        if tid in want:
            continue
        p = top / h["path"]
        p.unlink(missing_ok=True)
        _prune_empty(top, p.parent)
        d.x("DELETE FROM navidrome_links WHERE track_id=?", (tid,))
        res["removed"] += 1
    # anything else in the folder was not put there by Songs
    keep = {str(top / w["link"]) for w in want.values()}
    for p in list(top.rglob("*")):
        if p.is_file() and p.name != "cover.jpg" and str(p) not in keep:
            p.unlink(missing_ok=True)
            _prune_empty(top, p.parent)
    res["changed"] = res["linked"] + res["removed"]
    return res


# --------------------------------------------------------------------------- accounts
def _username_for(d, user, taken=()) -> str:
    """A Navidrome name for a Songs user: the start of their email, with a number added when that name is used by
    another Songs user or already exists in Navidrome (taken: names in lower case)."""
    base = re.sub(r"[^a-z0-9._-]+", "", (user["email"] or "").split("@")[0].lower())[:24] or f"user{user['id']}"
    if base == ADMIN_USER:
        base = "user-" + base
    name, n = base, 1
    while name.lower() in taken or d.one("SELECT 1 FROM navidrome_users WHERE username=? AND user_id!=?", (name, user["id"])):
        n += 1
        name = f"{base}{n}"
    return name


def new_password() -> str:
    alphabet = "abcdefghjkmnpqrstuvwxyz23456789"
    return "-".join("".join(secrets.choice(alphabet) for _ in range(4)) for _ in range(4))


def account(d, user_id):
    return d.one("SELECT * FROM navidrome_users WHERE user_id=?", (user_id,))


def set_app_password(gs, client: Client, user) -> dict:
    """Make the user's Navidrome account if needed and give it a new password. The password is shown once."""
    d = gs.db
    pw = new_password()
    row = account(d, user["id"])
    name = user["display_name"] or user["email"]
    if row:
        try:
            client.set_password(row["nd_id"], row["username"], name, pw)
        except NavidromeError:
            # the account was removed in Navidrome itself: make it again under the same name
            nd_id = client.create_user(row["username"], name, pw)
            d.x("UPDATE navidrome_users SET nd_id=? WHERE user_id=?", (nd_id, user["id"]))
        d.x("UPDATE navidrome_users SET password_set_at=? WHERE user_id=?", (now(), user["id"]))
        username = row["username"]
    else:
        # An account that already exists in Navidrome was not made by Songs for this user (someone made it in
        # Navidrome itself), so Songs never takes it over: it picks a name nobody has.
        taken = {str(u.get("userName") or "").lower() for u in client.users()}
        username = _username_for(d, user, taken)
        nd_id = client.create_user(username, name, pw)
        d.x("INSERT INTO navidrome_users(user_id,nd_id,username,created_at,password_set_at) VALUES (?,?,?,?,?)",
            (user["id"], nd_id, username, now(), now()))
    return {"username": username, "password": pw}


def remove_account(gs, client: Client, user_id) -> bool:
    d = gs.db
    row = account(d, user_id)
    if not row:
        return False
    client.delete_user(row["nd_id"])
    d.x("DELETE FROM navidrome_users WHERE user_id=?", (user_id,))
    return True


def reconcile_accounts(gs, client: Client) -> int:
    """Remove Navidrome accounts whose Songs user is disabled, waiting for approval or gone."""
    d, n = gs.db, 0
    for r in d.q("""SELECT nu.user_id, nu.nd_id FROM navidrome_users nu LEFT JOIN users u ON u.id=nu.user_id
                    WHERE u.id IS NULL OR u.disabled=1 OR u.approved=0"""):
        try:
            client.delete_user(r["nd_id"])
            d.x("DELETE FROM navidrome_users WHERE user_id=?", (r["user_id"],))
            n += 1
        except NavidromeError as e:
            log.warning("could not remove a Navidrome account: %s", e)
    return n


def user_for_header(d, user_id) -> str | None:
    row = account(d, user_id) if user_id else None
    return row["username"] if row else None


def bundled_version() -> str:
    import bundled
    return bundled.NAVIDROME["version"]
