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
from core import ApiError, jdump, jload, now

log = logging.getLogger("songs.downtify")

DEFAULT_ADMIN = ("admin", "downtify")
SETTINGS = {"format": "original", "generate_m3u": False, "download_cover_art": True, "download_cover_art_artist": False,
            "download_cover_art_playlists": False, "download_lyrics": True, "lyrics_lrc_beside": True,
            "organize_by_artist": True, "organize_by_album": True}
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


def add_songs(gs, client: Client, songs: list[dict], rights: dict | None, user_id) -> list[int]:
    d = gs.db
    songs = [clean_song(s) for s in songs][:MAX_BATCH]
    if not songs:
        raise ApiError(422, "no_songs", "Pick at least one song.")
    res = client.download_batch(songs)
    keys = [str(k) for k in (res.get("job_ids") or [])]
    ids = []
    t = now()
    with d.tx():
        for i, s in enumerate(songs):
            v = song_view(s)
            key = keys[i] if i < len(keys) else v["id"]
            cur = d.x("""INSERT INTO downtify_imports(job_key,song,title,artist,cover_url,status,rights,user_id,created_at,updated_at)
                         VALUES (?,?,?,?,?,?,?,?,?,?)""",
                      (key, jdump(s), v["title"][:300], ", ".join(v["artists"])[:300], v["cover_url"][:1000], "queued",
                       jdump(rights) if rights else None, user_id, t, t))
            ids.append(cur.lastrowid)
    return ids


def retry(gs, client: Client, iid) -> None:
    d = gs.db
    r = d.one("SELECT * FROM downtify_imports WHERE id=?", (iid,))
    if not r:
        raise ApiError(404, "not_found", "Not found.")
    if r["status"] != "failed":
        raise ApiError(409, "not_failed", "Only songs that failed can be tried again.")
    res = client.download_batch([jload(r["song"], {})])
    keys = res.get("job_ids") or [r["job_key"]]
    d.x("UPDATE downtify_imports SET status='queued', job_key=?, message=NULL, progress=NULL, updated_at=? WHERE id=?",
        (str(keys[0]), now(), iid))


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


def watch_once(gs, client: Client) -> int:
    """Follow Downtify's queue for every song Songs is waiting on. Returns how many rows changed."""
    d, c = gs.db, gs.cfg
    rows = d.q("SELECT * FROM downtify_imports WHERE status IN ('queued','downloading')")
    if not rows:
        return 0
    jobs = {}
    for j in client.queue():
        song = j.get("song") or {}
        key = str(song.get("song_id") or song.get("url") or "")
        if key:
            jobs[key] = j
    n = 0
    for r in rows:
        j = jobs.get(r["job_key"])
        if j is None:
            # Downtify forgot the job (restarted with it unfinished, or it was cleared). Give it a while, then stop.
            if now() - r["updated_at"] > 1800:
                d.x("UPDATE downtify_imports SET status='failed', message=?, updated_at=? WHERE id=?",
                    ("Downtify lost track of this download. Try again.", now(), r["id"]))
                n += 1
            continue
        st = j.get("status")
        if st in ("queued", "downloading"):
            prog = j.get("progress")
            try:
                prog = max(0.0, min(1.0, float(prog) / 100.0)) if prog is not None else None
            except (TypeError, ValueError):
                prog = None
            if st != r["status"] or prog != r["progress"]:
                d.x("UPDATE downtify_imports SET status=?, progress=?, message=?, updated_at=? WHERE id=?",
                    (st, prog, str(j.get("message") or "")[:300] or None, now(), r["id"]))
                n += 1
        elif st == "error":
            d.x("UPDATE downtify_imports SET status='failed', message=?, updated_at=? WHERE id=?",
                (str(j.get("message") or "Downtify could not download this song.")[:500], now(), r["id"]))
            n += 1
        elif st == "done":
            fn = j.get("filename")
            p = _resolve_file(c, fn)
            if not p:
                d.x("UPDATE downtify_imports SET status='failed', message=?, filename=?, updated_at=? WHERE id=?",
                    ("Downtify finished but its file was not found.", str(fn or "")[:500], now(), r["id"]))
                n += 1
                continue
            d.x("UPDATE downtify_imports SET status='importing', filename=?, progress=1, updated_at=? WHERE id=?",
                (str(fn)[:500], now(), r["id"]))
            try:
                tid = import_file(gs, r, p)
                d.x("UPDATE downtify_imports SET status='done', track_id=?, message=NULL, updated_at=? WHERE id=?",
                    (tid, now(), r["id"]))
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
