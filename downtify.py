"""Downtify inside Songs: find songs by name or link and add them to the library from Admin > Add songs.

Songs runs Downtify as a helper process on 127.0.0.1 (never reachable from outside) and talks to its REST API with a
device token. On the first start Songs signs in with Downtify's default admin account, gives it a random password,
gets a token and sets Downtify up to keep the source audio as it is (no re-encoding, which suits a small server).

Each song asked for is a row in downtify_imports. A watcher follows Downtify's queue; when a file is ready it goes
through Songs' normal upload pipeline (tags, cover, duplicates, rights) and the file moves into Songs' library.
"""
from __future__ import annotations

import json
import logging
import os
import secrets
import threading
import time
from pathlib import Path

import core
import dtmatch
from core import ApiError, jdump, jload, now

log = logging.getLogger("songs.downtify")

DEFAULT_ADMIN = ("admin", "downtify")
SETTINGS = {"format": "original", "generate_m3u": False, "download_cover_art": True, "download_cover_art_artist": False,
            "download_cover_art_playlists": False, "download_lyrics": True, "lyrics_lrc_beside": True,
            "organize_by_artist": True, "organize_by_album": True,
            # two at a time: fewer requests at once means YouTube's bot check comes less often
            "max_parallel_downloads": 2}
MAX_BATCH = 200


def home(c) -> Path:
    return c.data / "downtify"


def downloads_dir(c) -> Path:
    return home(c) / "downloads"


def creds_path(c) -> Path:
    return home(c) / "songs-credentials.json"


def port(c) -> int:
    return int(os.environ.get("GSONGS_DOWNTIFY_PORT") or 8766)


def base_url(c) -> str:
    return f"http://127.0.0.1:{port(c)}"


def env_allows(c) -> bool:
    return core._bool(os.environ.get("GSONGS_DOWNTIFY"), True)


def enabled(d, c) -> bool:
    return env_allows(c) and bool(core.get_setting(d, "downtify_enabled"))


def child_env(c, gui_dir: Path, deno_dir: Path | None, extra_env) -> dict:
    env = extra_env({
        "DOWNLOAD_DIR": str(downloads_dir(c)),
        "DATABASE_DIR": str(home(c) / "data"),
        "WEB_GUI_LOCATION": str(gui_dir),
        "DOWNTIFY_PORT": str(port(c)),
        "DOWNTIFY_DISCOVERY": "false",
        "DOWNTIFY_LOG_LEVEL": "info",
        "PYTHONUNBUFFERED": "1",
    })
    if deno_dir:
        env["PATH"] = str(deno_dir) + os.pathsep + env.get("PATH", "")
    return env


class DowntifyError(Exception):
    pass


class SignInLost(DowntifyError):
    """Neither the saved password nor Downtify's default one works, so only resetting Downtify's account helps."""


class TokenRefused(DowntifyError):
    pass


REFUSED_MSG = ("Downtify keeps refusing Songs' sign-in. Use Set up Downtify again at the bottom of Admin > Add songs.")


_ADMIN_LOCK = threading.Lock()


class Client:
    def __init__(self, c, timeout=30):
        self.c, self.timeout = c, timeout
        # Set by the add-ons manager: called with the token Downtify refused; returns True once a new one is saved.
        self.recover = None

    def token(self) -> str:
        return str((self.creds() or {}).get("token") or "")

    def _req(self, method, path, token=True, _retry=True, **kw):
        import requests
        kw.setdefault("timeout", self.timeout)
        h = dict(kw.pop("headers", {}) or {})
        used = ""
        if token:
            used = self.token()
            if not used:
                if _retry and self.recover and self.recover(""):
                    return self._req(method, path, token, False, headers=h, **kw)
                raise DowntifyError("Downtify is not set up yet. Songs is setting it up; try again in a minute.")
            h["Authorization"] = "Bearer " + used
        try:
            r = requests.request(method, base_url(self.c) + path, headers=h, **kw)
        except requests.RequestException as e:
            raise DowntifyError(f"Downtify is not answering ({e.__class__.__name__}).")
        if r.status_code == 401 and token:
            # Downtify no longer knows Songs' token: sign in again by itself and try once more, no step for the admin.
            if _retry and self.recover:
                log.warning("Downtify refused Songs' token; setting Downtify up again")
                if self.recover(used):
                    h.pop("Authorization", None)
                    return self._req(method, path, token, False, headers=h, **kw)
            raise TokenRefused(REFUSED_MSG)
        if r.status_code >= 400:
            try:
                detail = r.json().get("detail")
            except ValueError:
                detail = None
            raise DowntifyError(str(detail or f"Downtify answered {r.status_code}."))
        return r

    def health(self) -> dict | None:
        try:
            return self._req("GET", "/api/health", token=False, timeout=4).json()
        except (DowntifyError, ValueError):
            return None

    def creds(self) -> dict | None:
        try:
            return json.loads(creds_path(self.c).read_text())
        except (OSError, ValueError):
            return None

    def _save_creds(self, cr):
        p = creds_path(self.c)
        p.parent.mkdir(parents=True, exist_ok=True)
        fd = os.open(p.with_suffix(".tmp"), os.O_WRONLY | os.O_CREAT | os.O_TRUNC, 0o600)
        with os.fdopen(fd, "w") as fh:
            json.dump(cr, fh)
        os.replace(p.with_suffix(".tmp"), p)

    def bootstrap(self, force=False, first_setup=True) -> dict:
        """First run: secure Downtify's admin account, get a device token and apply Songs' download settings.

        first_setup=False only signs in again with the saved password (for Songs processes that don't run Downtify,
        so two processes never both change Downtify's default password)."""
        import requests
        cr = self.creds()
        if cr and cr.get("token") and not force:
            return cr
        origin = base_url(self.c)
        s = requests.Session()
        pw = (cr or {}).get("password")
        user, default_pw = DEFAULT_ADMIN
        logged = False
        for candidate in [p for p in (pw, default_pw if first_setup else None) if p]:
            try:
                r = s.post(origin + "/api/auth/login", json={"username": user, "password": candidate}, timeout=self.timeout)
            except requests.RequestException as e:
                raise DowntifyError(f"Downtify is not answering ({e.__class__.__name__}).")
            if r.status_code == 200:
                logged, pw = True, candidate
                break
            if r.status_code != 401:
                # Busy, rate limited or broken: not a wrong password, so never a reason to reset Downtify's account.
                raise DowntifyError(f"Downtify did not let Songs sign in (it answered {r.status_code}).")
        if not logged:
            raise SignInLost("Songs could not sign in to Downtify with its saved password.")
        hdr = {"Origin": origin, "Referer": origin + "/"}
        if pw == default_pw:
            new = secrets.token_urlsafe(24)
            r = s.put(origin + "/api/me/password", json={"current_password": pw, "new_password": new}, headers=hdr,
                      timeout=self.timeout)
            if r.status_code != 200:
                raise DowntifyError("Songs could not change Downtify's default password.")
            pw = new
            self._save_creds({"username": user, "password": pw, "token": (cr or {}).get("token", "")})
        r = s.post(origin + "/api/auth/token", json={"username": user, "password": pw, "device_name": "Songs",
                                                     "platform": "server"}, timeout=self.timeout)
        if r.status_code != 200:
            raise DowntifyError("Downtify did not give Songs a token.")
        token = r.json()["token"]
        r = s.post(origin + "/api/settings/update", json=SETTINGS, headers=hdr, timeout=self.timeout)
        if r.status_code >= 400:
            log.warning("Downtify settings were not applied: %s", r.text[:200])
        cr = {"username": user, "password": pw, "token": token}
        self._save_creds(cr)
        log.info("Downtify is set up for Songs")
        return cr

    def token_works(self) -> bool:
        """True when Downtify accepts the saved token (asks once, without setting anything up again)."""
        if not self.token():
            return False
        try:
            self._req("GET", "/api/queue", _retry=False, timeout=10)
            return True
        except TokenRefused:
            return False

    # API -----------------------------------------------------------------------
    def search(self, q) -> list[dict]:
        return self._req("GET", "/api/songs/search", params={"query": q}, timeout=60).json() or []

    def resolve(self, url) -> dict:
        return self._req("GET", "/api/url/resolve", params={"url": url}, timeout=90).json()

    def download_batch(self, songs: list[dict]) -> dict:
        return self._req("POST", "/api/download/batch", json={"songs": songs, "generate_m3u": False}, timeout=60).json()

    def queue(self) -> list[dict]:
        return self._req("GET", "/api/queue", timeout=20).json() or []

    # Downtify keeps settings, the queue's pause and YouTube cookies for a signed-in admin browser, never a device
    # token, so these sign in with Songs' saved password, as bootstrap does.
    def _admin(self, method, path, _again=True, **kw):
        import requests
        origin = base_url(self.c)
        kw.setdefault("timeout", self.timeout)
        h = {"Origin": origin, "Referer": origin + "/", **(kw.pop("headers", {}) or {})}
        with _ADMIN_LOCK:
            s = getattr(self, "_session", None)
            if s is None:
                cr = self.creds() or {}
                if not cr.get("password"):
                    raise DowntifyError("Downtify is not set up yet. Songs is setting it up; try again in a minute.")
                s = requests.Session()
                try:
                    r = s.post(origin + "/api/auth/login", json={"username": cr.get("username") or DEFAULT_ADMIN[0],
                                                                  "password": cr["password"]}, timeout=self.timeout)
                except requests.RequestException as e:
                    raise DowntifyError(f"Downtify is not answering ({e.__class__.__name__}).")
                if r.status_code != 200:
                    raise DowntifyError(f"Downtify did not let Songs sign in (it answered {r.status_code}).")
                self._session = s
        try:
            r = s.request(method, origin + path, headers=h, **kw)
        except requests.RequestException as e:
            raise DowntifyError(f"Downtify is not answering ({e.__class__.__name__}).")
        if r.status_code == 401 and _again:
            self._session = None  # the sign-in ran out: sign in once more
            return self._admin(method, path, False, headers=h, **kw)
        if r.status_code >= 400:
            try:
                detail = r.json().get("detail")
            except ValueError:
                detail = None
            raise DowntifyError(str(detail or f"Downtify answered {r.status_code}."))
        return r

    def settings(self) -> dict:
        return self._admin("GET", "/api/settings", timeout=20).json() or {}

    def update_settings(self, values: dict) -> dict:
        return self._admin("POST", "/api/settings/update", json=values, timeout=30).json() or {}

    def pause(self, on: bool):
        self._admin("POST", "/api/queue/pause" if on else "/api/queue/resume", timeout=20)

    def cookies(self) -> dict:
        return self._admin("GET", "/api/cookies", timeout=20).json() or {}

    def upload_cookies(self, data: bytes) -> dict:
        return self._admin("POST", "/api/cookies", data=data, headers={"Content-Type": "text/plain"},
                           timeout=60).json()

    def check_cookies(self) -> dict:
        return self._admin("POST", "/api/cookies/check", timeout=60).json()

    def delete_cookies(self) -> dict:
        return self._admin("DELETE", "/api/cookies", timeout=20).json()


# --------------------------------------------------------------------------- song rows
def song_view(s: dict) -> dict:
    """The few fields Songs shows from Downtify's song object."""
    artists = s.get("artists") or []
    if isinstance(artists, str):
        artists = [artists]
    dur = s.get("duration") or 0
    try:
        dur_ms = int(float(dur) * 1000) if float(dur) < 100000 else int(dur)
    except (TypeError, ValueError):
        dur_ms = 0
    return {"id": str(s.get("song_id") or s.get("url") or ""), "title": str(s.get("name") or s.get("title") or ""),
            "artists": [str(a) for a in artists][:10], "album": str(s.get("album_name") or ""),
            "cover_url": str(s.get("cover_url") or ""), "duration_ms": dur_ms, "explicit": bool(s.get("explicit")),
            "year": str(s.get("year") or ""), "source": str(s.get("source") or "")}


def clean_song(s) -> dict:
    """Downtify's song objects go back to it as they came; only drop what could be huge or odd."""
    if not isinstance(s, dict) or not (s.get("song_id") or s.get("url")):
        raise ApiError(422, "bad_song", "Each song needs the song_id or url that search gave it.")
    out = {}
    for k, v in s.items():
        if not isinstance(k, str) or len(k) > 64:
            continue
        if isinstance(v, (str, int, float, bool)) or v is None:
            out[k] = v[:2000] if isinstance(v, str) else v
        elif isinstance(v, (list, dict)) and len(json.dumps(v)) < 8000:
            out[k] = v
    return out


ALREADY_HERE = "Already in your library."


def add_songs(gs, client: Client, songs: list[dict], rights: dict | None, user_id, info: dict | None = None) -> list[int]:
    """Queue songs for download. Songs already in the library are listed as done and never downloaded again."""
    d = gs.db
    songs = [clean_song(s) for s in songs][:MAX_BATCH]
    if not songs:
        raise ApiError(422, "no_songs", "Pick at least one song.")
    index = dtmatch.library_index(d)
    # a song in several playlists comes more than once: take it once, and not again while it is on its way
    coming = [jload(r["song"], {}) for r in d.q("SELECT song FROM downtify_imports "
                                                  "WHERE status IN ('queued','downloading','importing')")]
    unique = []
    for s in songs:
        if any(dtmatch.same_song(s, x) for x in coming + unique):
            continue
        unique.append(s)
    if info is not None:
        info["already_coming"] = len(songs) - len(unique)
    songs = unique
    if not songs:
        return []
    have = {i: dtmatch.in_library(d, s, index) for i, s in enumerate(songs)}
    fetch = [s for i, s in enumerate(songs) if not have[i]]
    keys = []
    if fetch:
        res = client.download_batch(fetch)
        keys = [str(k) for k in (res.get("job_ids") or [])]
    ids = []
    t = now()
    k = 0
    with d.tx():
        for i, s in enumerate(songs):
            v = song_view(s)
            if have[i]:
                key, status, tid, msg = v["id"], "done", have[i], ALREADY_HERE
            else:
                # Downtify names a job by the song's song_id (or url): the same key watch_once looks for. Taking it
                # from the song itself keeps each row on its own job even if Downtify's list is shorter or reordered.
                key = str(s.get("song_id") or s.get("url") or (keys[k] if k < len(keys) else v["id"]))
                k += 1
                status, tid, msg = "queued", None, None
            cur = d.x("""INSERT INTO downtify_imports(job_key,song,title,artist,cover_url,status,track_id,message,rights,
                                                      user_id,created_at,updated_at)
                         VALUES (?,?,?,?,?,?,?,?,?,?,?,?)""",
                      (key, jdump(s), v["title"][:300], ", ".join(v["artists"])[:300], v["cover_url"][:1000], status,
                       tid, msg, jdump(rights) if rights else None, user_id, t, t))
            ids.append(cur.lastrowid)
    return ids


def retry(gs, client: Client, iid) -> None:
    d = gs.db
    r = d.one("SELECT * FROM downtify_imports WHERE id=?", (iid,))
    if not r:
        raise ApiError(404, "not_found", "Not found.")
    if r["status"] != "failed":
        raise ApiError(409, "not_failed", "Only songs that failed can be tried again.")
    song = jload(r["song"], {})
    tid = dtmatch.in_library(d, song)
    if tid:
        d.x("UPDATE downtify_imports SET status='done', track_id=?, message=?, updated_at=? WHERE id=?",
            (tid, ALREADY_HERE, now(), iid))
        return
    res = client.download_batch([song])
    keys = res.get("job_ids") or [r["job_key"]]
    # a song Songs had to search for again is searched again, from the start
    d.x("""UPDATE downtify_imports SET status='queued', job_key=?, message=NULL, progress=NULL, search_step=0,
           youtube_id=NULL, resent=0, updated_at=? WHERE id=?""", (str(keys[0]), now(), iid))


# --------------------------------------------------------------------------- searching again
NO_MATCH_RE = __import__("re").compile(r"could not find (?:a youtube|an audio) match|no (?:youtube|audio) match", 2)
NOT_FOUND_MSG = ("Not found on YouTube Music or YouTube, also with simpler searches. Paste a YouTube link to this "
                 "song in Find to add it.")


def youtube_search(c, query: str, limit=8) -> list[dict]:
    """Plain YouTube search with the yt-dlp inside Downtify (no API key). [] when it can't search."""
    import subprocess
    import bundled
    py = bundled.downtify_python(c)
    if not py.exists():
        return []
    try:
        r = subprocess.run([str(py), "-m", "yt_dlp", "--flat-playlist", "--dump-single-json", "--no-warnings",
                            "--ignore-config", f"ytsearch{int(limit)}:{query}"],
                           env=bundled.helper_env(c), capture_output=True, text=True, timeout=60)
        data = json.loads(r.stdout or "{}") if r.returncode == 0 else {}
    except (OSError, ValueError, subprocess.TimeoutExpired):
        return []
    out = []
    for e in data.get("entries") or []:
        if isinstance(e, dict) and e.get("id"):
            out.append({"id": str(e["id"]), "title": str(e.get("title") or ""), "artists": [],
                        "channel": str(e.get("channel") or e.get("uploader") or ""), "album": "",
                        "duration": e.get("duration") or 0})
    return out


def find_again(c, client: Client, song: dict) -> tuple[str, str] | None:
    """Search YouTube Music, then YouTube, with simpler words. (video id, where) or None."""
    qs = dtmatch.queries(song)
    for q in qs:
        try:
            rows = client.search(q)
        except DowntifyError as e:
            log.info("YouTube Music search for %r failed: %s", q, e)
            rows = []
        cands = [{"id": str(x.get("song_id") or ""), "title": str(x.get("name") or ""),
                  "artists": [str(a) for a in (x.get("artists") or [])], "album": str(x.get("album_name") or ""),
                  "channel": "", "duration": x.get("duration") or 0}
                 for x in rows if isinstance(x, dict) and x.get("source", "youtube") == "youtube"]
        hit = dtmatch.best(song, cands)
        if hit:
            log.info("Found %r on YouTube Music with %r: %s", song.get("name"), q, hit["id"])
            return hit["id"], "YouTube Music"
    for q in qs[:3]:
        hit = dtmatch.best(song, youtube_search(c, q), plain_youtube=True)
        if hit:
            log.info("Found %r on YouTube with %r: %s", song.get("name"), q, hit["id"])
            return hit["id"], "YouTube"
    return None


_searching: set[int] = set()
_search_lock = threading.Lock()


def search_again(gs, client: Client, iid: int):
    """Look for a song Downtify could not match, and hand Downtify the video if found. Runs in its own thread."""
    d, c = gs.db, gs.cfg
    try:
        r = d.one("SELECT * FROM downtify_imports WHERE id=?", (iid,))
        if not r:
            return
        song = jload(r["song"], {})
        found = None
        try:
            found = find_again(c, client, song)
        except Exception:
            log.exception("Searching again for %r failed", song.get("name"))
        if not found:
            d.x("UPDATE downtify_imports SET status='failed', search_step=2, message=?, progress=NULL, updated_at=? "
                "WHERE id=?", (NOT_FOUND_MSG, now(), iid))
            return
        vid, where = found
        try:
            res = client.download_batch([{**song, "youtube_id": vid}])
        except DowntifyError as e:
            d.x("UPDATE downtify_imports SET status='failed', search_step=2, youtube_id=?, message=?, updated_at=? "
                "WHERE id=?", (vid, str(e)[:500], now(), iid))
            return
        key = str((res.get("job_ids") or [r["job_key"]])[0])
        d.x("""UPDATE downtify_imports SET status='queued', job_key=?, search_step=2, youtube_id=?, progress=NULL,
               message=?, updated_at=? WHERE id=?""", (key, vid, f"Found on {where} with a simpler search.", now(), iid))
    finally:
        with _search_lock:
            _searching.discard(iid)


def _start_search(gs, client, iid):
    with _search_lock:
        if iid in _searching:
            return
        _searching.add(iid)
    threading.Thread(target=search_again, args=(gs, client, iid), name=f"gs-dt-search-{iid}", daemon=True).start()


def imports_out(d, limit=200) -> list[dict]:
    out = []
    for r in d.q("SELECT * FROM downtify_imports ORDER BY id DESC LIMIT ?", (limit,)):
        out.append({"id": r["id"], "title": r["title"], "artist": r["artist"], "cover_url": r["cover_url"],
                    "status": r["status"], "progress": r["progress"], "message": r["message"], "track_id": r["track_id"],
                    "created_at": r["created_at"], "updated_at": r["updated_at"]})
    return out


# --------------------------------------------------------------------------- watcher
def _resolve_file(c, filename) -> Path | None:
    if not filename:
        return None
    root = downloads_dir(c).resolve()
    p = (root / str(filename)).resolve()
    if root not in p.parents or not p.is_file():
        return None
    return p


def _lyrics_beside(p: Path) -> str | None:
    lrc = p.with_suffix(".lrc")
    try:
        if lrc.is_file() and lrc.stat().st_size < 512 * 1024:
            return lrc.read_text("utf-8", "replace")
    except OSError:
        pass
    return None


def import_file(gs, row, path: Path) -> int:
    """Send a downloaded file through Songs' normal upload pipeline. The file moves into the library."""
    import workers
    rights = jload(row["rights"], None)
    meta = {}
    lrc = _lyrics_beside(path)
    if lrc:
        meta["lyrics_lrc"] = lrc
    confirmed = bool(rights and rights.get("confirmed"))
    try:
        tid, _ = workers.submit_file(gs, row["user_id"], path, path.name, meta=meta, rights=rights,
                                     after="draft", autopublish=confirmed, source_note="Downtify")
    finally:
        if lrc:
            path.with_suffix(".lrc").unlink(missing_ok=True)
    return tid


RESEND_AFTER = 30         # seconds a song may be missing from Downtify's queue before Songs hands it back
MAX_RESENDS = 3


# --------------------------------------------------------------------------- YouTube's bot check
# YouTube sometimes answers "Sign in to confirm you're not a bot" to a server that downloads a lot. More tries only
# make it last longer, so Songs pauses Downtify, waits (20 minutes, then 40, 80... up to 3 hours), then gives the
# songs back to Downtify. A download that works again ends the waiting. Signed-in cookies (Add songs > YouTube
# sign-in) or SoundCloud as a second source avoid most of it.
BOT_RE = __import__("re").compile(r"confirm you.re not a bot|sign in to confirm", 2)
BOT_WAITS = (20 * 60, 40 * 60, 80 * 60, 160 * 60, 180 * 60)


def _wait_path(c) -> Path:
    return home(c) / "youtube-wait.json"


def youtube_wait(c) -> dict:
    """{"until": time, "level": n} while Songs waits out YouTube's bot check, else {}."""
    try:
        w = json.loads(_wait_path(c).read_text())
    except (OSError, ValueError):
        return {}
    return w if isinstance(w, dict) else {}


def _set_wait(c, w: dict):
    p = _wait_path(c)
    p.parent.mkdir(parents=True, exist_ok=True)
    tmp = p.with_suffix(".tmp")
    tmp.write_text(json.dumps(w))
    os.replace(tmp, p)


def _bot_wait_starts(c, client: Client) -> dict:
    w = youtube_wait(c)
    if w.get("until", 0) > now():
        return w                         # already waiting: the other songs that failed together join it
    level = min(int(w.get("level") or 0), len(BOT_WAITS) - 1)
    t = now()
    w = {"until": t + BOT_WAITS[level], "level": level + 1, "since": t}
    _set_wait(c, w)
    try:
        client.pause(True)
    except DowntifyError as e:
        log.info("Could not pause Downtify: %s", e)
    log.warning("YouTube asked for a bot check; Songs pauses Downtify for %d minutes", BOT_WAITS[level] // 60)
    return w


def _bot_wait_over(gs, client: Client):
    """After the wait: give the held songs back to Downtify and let it carry on."""
    d, c = gs.db, gs.cfg
    w = youtube_wait(c)
    w["until"] = 0
    _set_wait(c, w)                      # level stays, so a check that comes back waits longer
    try:
        client.pause(False)
    except DowntifyError as e:
        log.info("Could not resume Downtify: %s", e)
    for r in d.q("SELECT * FROM downtify_imports WHERE status='queued' AND message LIKE ?", (BOT_HOLD + "%",)):
        song = jload(r["song"], {})
        if r["youtube_id"]:
            song["youtube_id"] = r["youtube_id"]
        try:
            res = client.download_batch([song])
        except DowntifyError as e:
            log.info("Could not give %r back to Downtify: %s", r["title"], e)
            continue
        key = str((res.get("job_ids") or [r["job_key"]])[0])
        d.x("UPDATE downtify_imports SET job_key=?, message=?, updated_at=? WHERE id=?",
            (key, "Trying again after YouTube's bot check.", now(), r["id"]))
    log.info("YouTube wait over; Downtify carries on")


BOT_HOLD = "YouTube asked this server to prove it isn't a bot"


def _hold_msg(until: float) -> str:
    return f"{BOT_HOLD}. Songs tries again at {time.strftime('%H:%M', time.localtime(until))}."


def watch_once(gs, client: Client) -> int:
    """Follow Downtify's queue for every song Songs is waiting on. Returns how many rows changed."""
    d, c = gs.db, gs.cfg
    w = youtube_wait(c)
    if w.get("until") and w["until"] <= now():
        _bot_wait_over(gs, client)
    rows = d.q("SELECT * FROM downtify_imports WHERE status IN ('queued','downloading')")
    if not rows:
        return 0
    waiting = youtube_wait(c).get("until", 0) > now()
    jobs = {}
    for j in client.queue():
        song = j.get("song") or {}
        key = str(song.get("song_id") or song.get("url") or "")
        if key:
            jobs[key] = j
    n = 0
    for r in rows:
        if r["id"] in _searching:
            continue
        if waiting and (r["message"] or "").startswith(BOT_HOLD):
            continue                         # held until the wait is over
        if r["search_step"] == 1:
            _start_search(gs, client, r["id"])     # Songs stopped while it was searching again
            continue
        j = jobs.get(r["job_key"])
        if j is None:
            # Downtify forgot the job: it restarted (or Songs did) with the song unfinished. Hand it back, a few times.
            if now() - r["updated_at"] < RESEND_AFTER:
                continue
            if r["resent"] >= MAX_RESENDS:
                d.x("UPDATE downtify_imports SET status='failed', message=?, updated_at=? WHERE id=?",
                    ("Downtify lost track of this download. Try again.", now(), r["id"]))
                n += 1
                continue
            song = jload(r["song"], {})
            if r["youtube_id"]:
                song["youtube_id"] = r["youtube_id"]
            try:
                res = client.download_batch([song])
            except DowntifyError as e:
                log.info("Could not give %r back to Downtify yet: %s", r["title"], e)
                continue
            key = str((res.get("job_ids") or [r["job_key"]])[0])
            d.x("""UPDATE downtify_imports SET status='queued', job_key=?, progress=NULL, resent=resent+1, message=?,
                   updated_at=? WHERE id=?""", (key, "Downtify restarted, so this starts again.", now(), r["id"]))
            log.info("Downtify had forgotten %r; queued it again", r["title"])
            n += 1
            continue
        st = j.get("status")
        if st in ("queued", "downloading"):
            prog = j.get("progress")
            try:
                prog = max(0.0, min(1.0, float(prog) / 100.0)) if prog is not None else None
            except (TypeError, ValueError):
                prog = None
            jmsg = str(j.get("message") or "")[:300] or None
            if st == "queued" and not jmsg and j.get("position"):
                # Downtify downloads a few songs at a time; the rest wait their turn
                jmsg = f"Number {int(j['position'])} in line"
            if st != r["status"] or prog != r["progress"] or jmsg != r["message"]:
                d.x("UPDATE downtify_imports SET status=?, progress=?, message=?, updated_at=? WHERE id=?",
                    (st, prog, jmsg, now(), r["id"]))
                n += 1
        elif st == "error":
            msg = str(j.get("message") or "Downtify could not download this song.")
            if BOT_RE.search(msg):
                wt = _bot_wait_starts(c, client)
                waiting = True
                d.x("UPDATE downtify_imports SET status='queued', progress=NULL, message=?, updated_at=? WHERE id=?",
                    (_hold_msg(wt["until"]), now(), r["id"]))
                n += 1
                continue
            if NO_MATCH_RE.search(msg) and r["search_step"] == 0 and not r["youtube_id"]:
                d.x("UPDATE downtify_imports SET status='downloading', search_step=1, progress=NULL, message=?, "
                    "updated_at=? WHERE id=?", ("Searching again with simpler words", now(), r["id"]))
                _start_search(gs, client, r["id"])
            else:
                if NO_MATCH_RE.search(msg):
                    msg = NOT_FOUND_MSG
                d.x("UPDATE downtify_imports SET status='failed', message=?, updated_at=? WHERE id=?",
                    (msg[:500], now(), r["id"]))
            n += 1
        elif st == "done":
            fn = j.get("filename")
            p = _resolve_file(c, fn)
            if not p:
                d.x("UPDATE downtify_imports SET status='failed', message=?, filename=?, updated_at=? WHERE id=?",
                    ("Downtify finished but its file was not found.", str(fn or "")[:500], now(), r["id"]))
                n += 1
                continue
            have = dtmatch.in_library(d, jload(r["song"], {}))
            if have:
                # the same song arrived another way while this one downloaded (another playlist, another edition)
                p.unlink(missing_ok=True)
                d.x("UPDATE downtify_imports SET status='done', track_id=?, message=?, filename=?, updated_at=? WHERE id=?",
                    (have, ALREADY_HERE, str(fn)[:500], now(), r["id"]))
                n += 1
                continue
            d.x("UPDATE downtify_imports SET status='importing', filename=?, progress=1, updated_at=? WHERE id=?",
                (str(fn)[:500], now(), r["id"]))
            try:
                tid = import_file(gs, r, p)
                d.x("UPDATE downtify_imports SET status='done', track_id=?, message=NULL, updated_at=? WHERE id=?",
                    (tid, now(), r["id"]))
                if youtube_wait(c).get("level"):
                    _set_wait(c, {})         # YouTube lets downloads through again
            except ApiError as e:
                if e.code == "duplicate":
                    p.unlink(missing_ok=True)
                    d.x("UPDATE downtify_imports SET status='done', track_id=?, message=?, updated_at=? WHERE id=?",
                        (e.extra.get("track_id"), "Already in your library.", now(), r["id"]))
                else:
                    d.x("UPDATE downtify_imports SET status='failed', message=?, updated_at=? WHERE id=?",
                        (e.message[:500], now(), r["id"]))
            n += 1
    return n


def import_leftovers(gs, user_id, rights=None) -> dict:
    """Add everything in Downtify's download folder that isn't in the library yet (for example downloads that Downtify
    finished while Songs was stopped)."""
    import workers
    c = gs.cfg
    root = downloads_dir(c)
    queued, dup, errors = 0, 0, []
    if not root.is_dir():
        return {"queued": 0, "skipped_duplicates": 0, "errors": []}
    confirmed = bool(rights and rights.get("confirmed"))
    for f in sorted(root.rglob("*")):
        if f.is_symlink() or not f.is_file() or f.suffix.lower() not in workers.ALLOWED_EXT:
            continue
        try:
            workers.submit_file(gs, user_id, f, f.name, rights=rights, after="draft", autopublish=confirmed,
                                source_note="Downtify")
            queued += 1
        except ApiError as e:
            if e.code == "duplicate":
                f.unlink(missing_ok=True)
                dup += 1
            else:
                errors.append({"file": str(f.relative_to(root)), "error": e.message})
    return {"queued": queued, "skipped_duplicates": dup, "errors": errors}


def bundled_version() -> str:
    import bundled
    return bundled.DOWNTIFY["version"]
