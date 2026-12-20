"""Runs Navidrome and Downtify as parts of Songs: installs them on first start, starts them with Songs, stops them
with Songs, restarts them if they stop, and keeps Navidrome's library and accounts in step with Songs.

They run under one small helpers process (python -m helpers_main) that a Songs web process starts in its own
session. So with several gunicorn workers, a worker that exits, times out or is recycled never stops a download:
the helpers process carries on, and the next worker uses it. Only one helpers process runs (a lock in the data
folder). It ends with the Songs server: under systemd with the service, otherwise when the process it watches (the
gunicorn master, or the single Songs process) ends. Every web process reads its state from bundled/status.json, its
logs from the helpers' log files and the song queue from the database, so all of them show the same thing; asks such
as Restart or Sync go to it as files in bundled/requests/.

The same process also builds the website when its sources change (sitebuild.py).

Admin > Settings turns each part on or off while Songs runs; GSONGS_NAVIDROME=0 or GSONGS_DOWNTIFY=0 turns one off
for good. Nothing here blocks Songs from starting: installs run in the background and the Admin pages show progress.
"""
from __future__ import annotations

import logging
import os
import shutil
import threading
import time
from pathlib import Path

import bundled
import children
import core
import downtify
import navidrome

log = logging.getLogger("songs.addons")

SYNC_INTERVAL = 60.0          # Navidrome library check
RECONCILE_INTERVAL = 600.0    # Navidrome accounts check
WATCH_INTERVAL = 4.0          # Downtify queue check while songs are waiting


class Part:
    """One helper's state as the Admin pages show it."""

    def __init__(self, name):
        self.name = name
        self.state = "off"         # off | installing | starting | running | failed
        self.detail = ""
        self.error = ""
        self.progress = None
        self.child: children.Child | None = None
        self.ready = False

    def set(self, state, detail="", error=""):
        if state != self.state or detail != self.detail:
            log.info("%s: %s%s", self.name, state, f" ({detail})" if detail else "")
        self.state, self.detail, self.error = state, detail, error
        if state != "installing":
            self.progress = None

    def view(self) -> dict:
        out = {"state": self.state, "detail": self.detail, "error": self.error, "progress": self.progress,
               "ready": self.ready}
        if self.child:
            out["process"] = self.child.info()
        elif getattr(self, "remote", None):
            out["process"] = self.remote
        return out


class Addons:
    def __init__(self, gs):
        self.gs = gs
        self.nd = Part("navidrome")
        self.dt = Part("downtify")
        self.nd_client = navidrome.Client(gs.cfg)
        self.dt_client = downtify.Client(gs.cfg)
        self.stop_flag = threading.Event()
        self.nd_kick = threading.Event()
        self.dt_kick = threading.Event()
        self._status_lock = threading.Lock()
        self._status_final = False
        self.sync_now = threading.Event()
        self.last_sync = None
        self.last_sync_result = None
        self._threads = []
        self.leader = False
        self._dt_lock = threading.RLock()    # one Downtify start, setup or reset at a time
        self._dt_resetting = False
        self.dt_client.recover = self._dt_recover
        self._req_lock = threading.Lock()
        self._spawned = None                 # the helpers process this web process started, if any
        self._last_spawn = 0.0

    # ------------------------------------------------------------------ lifecycle
    def start(self, inline=None):
        """In a web process: make sure the helpers process runs, and follow its state.

        inline=True (or GSONGS_HELPERS_INLINE=1) runs the helpers inside this process instead, as before."""
        self.leader = False
        if inline is None:
            inline = core._bool(os.environ.get("GSONGS_HELPERS_INLINE"), False)
        t = threading.Thread(target=self._lead if inline else self._web, name="gs-addon-lock", daemon=True)
        t.start()
        self._threads.append(t)

    # ------------------------------------------------------------------ web processes
    def _web(self):
        while not self.stop_flag.is_set():
            try:
                if self._lock_free():
                    self._spawn_helpers()
            except Exception:
                log.exception("could not start the Songs helpers process")
            self._follow()
            if self.stop_flag.wait(3):
                return

    def _lock_free(self) -> bool:
        import fcntl
        p = bundled.root(self.gs.cfg) / "helpers.lock"
        p.parent.mkdir(parents=True, exist_ok=True)
        fd = os.open(p, os.O_RDWR | os.O_CREAT, 0o600)
        try:
            fcntl.flock(fd, fcntl.LOCK_EX | fcntl.LOCK_NB)
        except OSError:
            return False
        else:
            fcntl.flock(fd, fcntl.LOCK_UN)
            return True
        finally:
            os.close(fd)

    def _spawn_helpers(self):
        """Start the helpers process in its own session, so it outlives this web process."""
        import json
        import subprocess
        import sys
        if time.time() - self._last_spawn < 15:
            return               # one just started and may still be taking the lock
        self._last_spawn = time.time()
        ppid = os.getppid()
        watch = ppid if "gunicorn" in children.cmdline(ppid) else os.getpid()
        argv = [sys.executable, "-m", "helpers_main", "--watch", str(watch),
                "--config", json.dumps(self.gs.cfg.overrides)]
        self._spawned = subprocess.Popen(argv, cwd=str(core.ROOT), stdin=subprocess.DEVNULL, close_fds=True,
                                         start_new_session=True)
        log.info("started the Songs helpers process (pid %s, ends with process %s)", self._spawned.pid, watch)
        threading.Thread(target=self._spawned.wait, name="gs-helpers-reap", daemon=True).start()

    # ------------------------------------------------------------------ the helpers process
    def run_helpers(self, watch_pid: int | None = None) -> int:
        """Body of the helpers process. Returns when Songs stops, or at once when another helpers process runs."""
        if not self._take_lock():
            log.info("another Songs helpers process is running; this one exits")
            return 1
        self.leader = True
        log.info("Songs helpers process runs Navidrome and Downtify (pid %s)", os.getpid())
        for name, fn in self._loops():
            t = threading.Thread(target=self._guard, args=(name, fn), name=f"gs-addon-{name}", daemon=True)
            t.start()
            self._threads.append(t)
        while not self.stop_flag.wait(2):
            if watch_pid and not children.alive(watch_pid):
                log.info("process %s ended, so the Songs helpers stop", watch_pid)
                break
        self.stop()
        self.write_status(final=True)
        return 0

    def _loops(self):
        loops = [("navidrome", self._nd_loop), ("downtify", self._dt_loop), ("requests", self._requests_loop),
                 ("status", self._status_loop)]
        import sitebuild
        if sitebuild.enabled(self.gs.cfg):
            loops.append(("site", lambda: sitebuild.loop(self.gs.cfg, self.stop_flag)))
        return loops

    def _requests_loop(self):
        while not self.stop_flag.wait(1):
            self._take_requests("")

    def _status_loop(self):
        while not self.stop_flag.is_set():
            self.write_status()
            self.stop_flag.wait(2)

    def write_status(self, final=False):
        """Publish this helpers process's state for the web workers. final=True is the last word, written once Songs
        is stopping: no write from the status loop can come after it and say running again."""
        import json
        with self._status_lock:
            if self._status_final:
                return
            p = bundled.root(self.gs.cfg) / "status.json"
            data = {"pid": os.getpid(), "at": time.time(), "running": not final and not self.stop_flag.is_set(),
                    "navidrome": self.nd.view(), "downtify": self.dt.view(),
                    "last_sync": self.last_sync, "last_sync_result": self.last_sync_result}
            tmp = p.with_name(f"status.{os.getpid()}.tmp")
            try:
                p.parent.mkdir(parents=True, exist_ok=True)
                tmp.write_text(json.dumps(data, default=str))
                os.replace(tmp, p)
            except OSError as e:
                log.debug("could not write the helpers' status: %s", e)
            if final:
                self._status_final = True

    def read_status(self) -> dict | None:
        import json
        try:
            data = json.loads((bundled.root(self.gs.cfg) / "status.json").read_text())
        except (OSError, ValueError):
            return None
        if not data.get("running") or time.time() - float(data.get("at") or 0) > 15 or not children.alive(int(data.get("pid") or 0)):
            return None
        return data

    def _take_lock(self) -> bool:
        import fcntl
        p = bundled.root(self.gs.cfg) / "helpers.lock"
        p.parent.mkdir(parents=True, exist_ok=True)
        fd = os.open(p, os.O_RDWR | os.O_CREAT, 0o600)
        try:
            fcntl.flock(fd, fcntl.LOCK_EX | fcntl.LOCK_NB)
        except OSError:
            os.close(fd)
            return False
        os.ftruncate(fd, 0)
        os.write(fd, f"{os.getpid()}\n".encode())
        self._lock_fd = fd      # held for as long as this process lives; the kernel lets go when it ends
        return True

    def _lead(self):
        follower_said = False
        while not self.stop_flag.is_set():
            try:
                got = self._take_lock()
            except Exception:
                log.exception("could not take the helpers lock; running the helpers from this process")
                got = True
            if got:
                self.leader = True
                log.info("this Songs process runs Navidrome and Downtify (pid %s)", os.getpid())
                for name, fn in self._loops():
                    t = threading.Thread(target=self._guard, args=(name, fn), name=f"gs-addon-{name}", daemon=True)
                    t.start()
                    self._threads.append(t)
                return
            if not follower_said:
                log.warning("another Songs process runs Navidrome and Downtify; this one (pid %s) only uses them. "
                            "Run a single Songs process if you can.", os.getpid())
                follower_said = True
            self._follow()
            if self.stop_flag.wait(10):
                return

    # ------------------------------------------------------------------ asks from any Songs process
    def request(self, what: str):
        """Restart or sync a helper. Works from any Songs process: the one that runs the helpers picks it up."""
        if self.leader:
            self._do(what)
            return
        d = bundled.root(self.gs.cfg) / "requests"
        d.mkdir(parents=True, exist_ok=True)
        (d / what).touch()

    def _take_requests(self, prefix: str):
        d = bundled.root(self.gs.cfg) / "requests"
        if not d.is_dir():
            return
        with self._req_lock:
            for f in d.glob(f"{prefix}-*" if prefix else "*"):
                try:
                    f.unlink()
                except FileNotFoundError:
                    continue         # another thread took it
                self._do(f.name)

    def _do(self, what: str):
        if what == "navidrome-sync":
            self.sync_now.set()
            self.nd_kick.set()
        elif what == "downtify-setup":
            threading.Thread(target=self._dt_setup_safe, name="gs-downtify-setup", daemon=True).start()
        elif what in ("navidrome-restart", "downtify-restart"):
            part = self.nd if what.startswith("navidrome") else self.dt
            if part.child:
                threading.Thread(target=part.child.restart, args=("Restart was pressed in Admin",), daemon=True).start()
            part.ready = False if part.state == "failed" else part.ready
            (self.nd_kick if part is self.nd else self.dt_kick).set()

    def _follow(self):
        """In a process that doesn't run the helpers: show the state the helpers process reports, checked by asking
        each helper whether it answers."""
        c, d = self.gs.cfg, self.gs.db
        st = self.read_status() or {}
        self.last_sync, self.last_sync_result = st.get("last_sync"), st.get("last_sync_result")
        for part, on, probe in ((self.nd, navidrome.enabled(d, c), lambda: self.nd_client.ping() is not None),
                                (self.dt, downtify.enabled(d, c), lambda: self.dt_client.health() is not None)):
            if not on:
                part.ready = False
                part.set("off")
                continue
            ok = False
            try:
                ok = probe()
            except Exception:
                ok = False
            v = st.get(part.name) or {}
            part.ready = ok
            part.remote = v.get("process")
            if v and v.get("state") in ("installing", "failed") or (v and not ok):
                part.state, part.detail, part.error, part.progress = (v.get("state", "starting"), v.get("detail", ""),
                                                                      v.get("error", ""), v.get("progress"))
            else:
                part.set("running" if ok else "starting", "" if ok else "Songs is starting it")

    def stop(self):
        self.stop_flag.set()
        self.nd_kick.set()
        self.dt_kick.set()
        for p in (self.nd, self.dt):
            if p.child:
                p.child.stop()

    def _guard(self, name, fn):
        while not self.stop_flag.is_set():
            try:
                fn()
                return
            except Exception:
                log.exception("%s manager failed; starting it again in 30 s", name)
                if self.stop_flag.wait(30):
                    return

    def _wait(self, seconds, ev: threading.Event) -> bool:
        """Sleep until the time passes, Songs stops, or someone kicks. True means Songs is stopping."""
        ev.wait(seconds)
        ev.clear()
        return self.stop_flag.is_set()

    def _wait_ready(self, check, part: Part, timeout=120) -> bool:
        t0 = time.time()
        while time.time() - t0 < timeout and not self.stop_flag.is_set():
            if part.child and part.child.error:
                return False      # its port is taken, or it gave up after crashing at start
            if part.child and not part.child.running and part.child.restarts:
                return False
            if check():
                return True
            time.sleep(1)
        return False

    def _check_child(self, part: Part, label: str):
        """After start: notice when the helper stopped, and hand a stuck one back to the start step (which backs off)."""
        ch = part.child
        if not ch:
            return
        if ch.running:
            if part.state == "starting":
                part.set("running")
            return
        if ch.error:
            part.ready = False
            part.set("failed", error=ch.error)
        elif part.state == "running":
            part.set("starting", f"{label} stopped; Songs is starting it again")

    # ------------------------------------------------------------------ Navidrome
    def _nd_loop(self):
        c, d = self.gs.cfg, self.gs.db
        part = self.nd
        last_sync = last_reconcile = 0.0
        while not self.stop_flag.is_set():
            if not navidrome.enabled(d, c):
                if part.child and part.child.wanted:
                    part.child.stop(reason="Navidrome was turned off")
                part.ready = False
                part.set("off", "" if navidrome.env_allows(c) else "Turned off by GSONGS_NAVIDROME on the server.")
                if self._wait(30, self.nd_kick):
                    return
                continue
            if not part.ready:
                try:
                    self._nd_start()
                except (bundled.InstallError, navidrome.NavidromeError) as e:
                    part.set("failed", error=str(e))
                    if self._wait(300, self.nd_kick):
                        return
                    continue
            self._take_requests("navidrome")
            t = time.time()
            try:
                if self.sync_now.is_set() or t - last_sync >= SYNC_INTERVAL:
                    full = self.sync_now.is_set()
                    self.sync_now.clear()
                    self.run_sync(full_scan=full)
                    last_sync = t
                if t - last_reconcile >= RECONCILE_INTERVAL:
                    navidrome.reconcile_accounts(self.gs, self.nd_client)
                    last_reconcile = t
                self._check_child(part, "Navidrome")
            except navidrome.NavidromeError as e:
                part.set("failed" if not (part.child and part.child.running) else "running", error=str(e))
            if self._wait(10, self.nd_kick):
                return

    def _nd_start(self):
        c, part = self.gs.cfg, self.nd
        if not bundled.is_installed(c, "navidrome"):
            part.set("installing", f"Downloading Navidrome {bundled.NAVIDROME['version']}")

            def rep(f):
                part.progress = round(f, 3)
            bundled.install_binary(c, "navidrome", rep)
        nd = navidrome.home(c)
        for sub in ("music", "data", "cache"):
            (nd / sub).mkdir(parents=True, exist_ok=True)
        if not part.child:
            part.child = children.Child("navidrome", [bundled.binary_path(c, "navidrome")],
                                        env=navidrome.child_env(c, lambda e: bundled.helper_env(c, e)), cwd=str(nd),
                                        log_path=nd / "navidrome.log", pid_file=nd / "navidrome.pid",
                                        port=navidrome.port(c), marker=str(bundled.root(c) / "navidrome-"))
        part.set("starting", "Starting Navidrome")
        part.child.start()
        if not self._wait_ready(lambda: part.child.running and self.nd_client.ping() is not None, part, 120):
            raise navidrome.NavidromeError(part.child.error or "Navidrome did not start. Its log is in Admin > Navidrome.")
        self.nd_client.ensure_admin()
        part.ready = True
        part.set("running")
        self.sync_now.set()

    def run_sync(self, full_scan=False) -> dict:
        res = navidrome.sync_library(self.gs)
        self.last_sync, self.last_sync_result = time.time(), res
        if res["changed"] or full_scan:
            try:
                self.nd_client.start_scan(full=full_scan)
            except navidrome.NavidromeError as e:
                log.warning("Navidrome scan did not start: %s", e)
        if res["changed"]:
            log.info("Navidrome library: %d added or changed, %d removed, %d tagged", res["linked"], res["removed"], res["tagged"])
        return res

    # ------------------------------------------------------------------ Downtify
    def _dt_loop(self):
        c, d = self.gs.cfg, self.gs.db
        part = self.dt
        while not self.stop_flag.is_set():
            if not downtify.enabled(d, c):
                if part.child and part.child.wanted:
                    part.child.stop(reason="Downtify was turned off")
                part.ready = False
                part.set("off", "" if downtify.env_allows(c) else "Turned off by GSONGS_DOWNTIFY on the server.")
                if self._wait(30, self.dt_kick):
                    return
                continue
            if not part.ready:
                try:
                    self._dt_start()
                except (bundled.InstallError, downtify.DowntifyError) as e:
                    part.set("failed", error=str(e))
                    if self._wait(300, self.dt_kick):
                        return
                    continue
            self._take_requests("downtify")
            waiting = d.one("SELECT COUNT(*) n FROM downtify_imports WHERE status IN ('queued','downloading')")["n"]
            if not waiting:
                self._update_ytdlp()
            if waiting:
                try:
                    downtify.watch_once(self.gs, self.dt_client)
                    if part.error:
                        part.set("running")
                except downtify.DowntifyError as e:
                    part.error = str(e)
            self._check_child(part, "Downtify")
            if self._wait(WATCH_INTERVAL if waiting else 15, self.dt_kick):
                return

    # Downtify only answers Songs with the token Songs saved when it set Downtify up. If Downtify refuses it (seen
    # after several Songs processes each set Downtify up at once), Songs signs in again with its saved password and
    # gets a new token. If that password no longer works either, Songs resets Downtify's own account database
    # (data/downtify/data, kept as data-before-reset-<time>) and sets Downtify up from scratch. Songs' library,
    # its list of added songs and Downtify's downloads folder are not touched.
    def _dt_recover(self, refused: str) -> bool:
        """Called by the client when Downtify refused the token `refused`. True once a new token is saved."""
        if not self.leader:
            # Any Songs process can sign in again with the saved password; only resetting needs the one running it.
            t = self.dt_client.token()
            if t and t != refused:
                return True
            if (self.dt_client.creds() or {}).get("password"):
                try:
                    self.dt_client.bootstrap(force=True, first_setup=False)
                    return True
                except downtify.SignInLost:
                    pass
            self.request("downtify-setup")
            deadline = time.monotonic() + 20
            while time.monotonic() < deadline and not self.stop_flag.is_set():
                time.sleep(1)
                t = self.dt_client.token()
                if t and t != refused:
                    return True
            raise downtify.DowntifyError("Songs is setting Downtify up again. Try again in a minute.")
        if self._dt_resetting:
            raise downtify.DowntifyError("Songs is setting Downtify up again. Try again in a minute.")
        with self._dt_lock:
            t = self.dt_client.token()
            if t and t != refused:
                return True          # another request already got a new token
            try:
                self.dt_client.bootstrap(force=True)
                return True
            except downtify.SignInLost:
                pass
        self._dt_resetting = True
        threading.Thread(target=self._dt_setup_safe, name="gs-downtify-setup", daemon=True).start()
        raise downtify.DowntifyError("Songs is setting Downtify up again. Try again in a minute.")

    def _dt_setup_safe(self):
        try:
            self.dt_setup()
        except (bundled.InstallError, downtify.DowntifyError, OSError) as e:
            log.error("Setting Downtify up again failed: %s", e)
            self.dt.ready = False
            self.dt.set("failed", error=f"Setting Downtify up again failed: {e}")

    def dt_setup(self):
        """Sign Songs in to Downtify again, and reset Downtify's own account when the saved password stopped working."""
        with self._dt_lock:
            self._dt_resetting = True
            try:
                try:
                    self.dt_client.bootstrap(force=True)
                    if self.dt_client.token_works():
                        log.info("Songs signed in to Downtify again")
                        return
                except downtify.SignInLost:
                    pass
                self._dt_reset()
            finally:
                self._dt_resetting = False

    def _dt_reset(self):
        c, part = self.gs.cfg, self.dt
        log.warning("Songs cannot sign in to Downtify any more; resetting Downtify's own account "
                    "(the library, added songs and downloads stay)")
        part.ready = False
        part.set("starting", "Setting Downtify up again")
        was_running = bool(part.child and part.child.wanted)
        if part.child:
            part.child.stop(reason="setting Downtify up again, because Songs could no longer sign in to it")
        home = downtify.home(c)
        data = home / "data"
        for old in home.glob("data-before-reset-*"):
            shutil.rmtree(old, ignore_errors=True)
        if data.exists():
            data.rename(home / f"data-before-reset-{int(time.time())}")
        downtify.creds_path(c).unlink(missing_ok=True)
        data.mkdir(parents=True, exist_ok=True)
        if not (part.child and was_running):
            self.dt_kick.set()       # the Downtify loop starts it and sets it up
            return
        part.child.start()
        t0 = time.time()
        while self.dt_client.health() is None:
            if part.child.error or time.time() - t0 > 120 or self.stop_flag.is_set():
                raise downtify.DowntifyError(part.child.error or "Downtify did not start again. Its log is in Admin > Add songs.")
            time.sleep(1)
        self.dt_client.bootstrap()
        part.ready = True
        part.set("running")
        log.info("Downtify is set up for Songs again")

    def _update_ytdlp(self):
        """At most once a day, while nothing downloads: newer yt-dlp from PyPI, then restart Downtify to use it."""
        c, part = self.gs.cfg, self.dt
        if not core._bool(os.environ.get("GSONGS_YTDLP_UPDATE"), True):
            return
        try:
            if any(j.get("status") in ("queued", "downloading") for j in self.dt_client.queue()):
                return       # Downtify is still working on songs Songs no longer lists (cleared ones, say)
        except downtify.DowntifyError:
            return
        try:
            new = bundled.update_ytdlp(c)
        except bundled.InstallError as e:
            log.warning("yt-dlp was not updated: %s", e)
            return
        if new and part.child:
            log.info("Restarting Downtify to use yt-dlp %s", new)
            part.child.restart(f"yt-dlp was updated to {new}")

    def _dt_start(self):
        with self._dt_lock:
            self._dt_start_locked()

    def _dt_start_locked(self):
        c, part = self.gs.cfg, self.dt
        ffmpeg = c.ffmpeg or shutil.which("ffmpeg")
        if not ffmpeg:
            raise downtify.DowntifyError("Downtify needs ffmpeg to save songs. Install it with: sudo apt install ffmpeg")
        if not bundled.downtify_installed(c):
            part.set("installing", f"Installing Downtify {bundled.DOWNTIFY['version']} (a few minutes, only once)")
            bundled.install_downtify(c, lambda msg: part.set("installing", msg))
        deno_dir = None
        try:
            if not bundled.is_installed(c, "deno"):
                part.set("installing", f"Downloading Deno {bundled.DENO['version']}")
            deno_dir = bundled.install_binary(c, "deno").parent
        except bundled.InstallError as e:
            log.warning("Deno is not available (%s); YouTube downloads may fail", e)
        home = downtify.home(c)
        for sub in ("downloads", "data"):
            (home / sub).mkdir(parents=True, exist_ok=True)
        if not part.child:
            base = bundled.downtify_dir(c)
            env = downtify.child_env(c, base / "gui", deno_dir, lambda e: bundled.helper_env(c, e))
            env["PATH"] = str(Path(ffmpeg).parent) + os.pathsep + env.get("PATH", "")
            part.child = children.Child("downtify", [bundled.downtify_python(c), base / "src" / "main.py", "web",
                                                     "--host", "127.0.0.1", "--log-level", "info"],
                                        env=env, cwd=str(home), log_path=home / "downtify.log", pid_file=home / "downtify.pid",
                                        port=downtify.port(c), marker=str(base / "src" / "main.py"))
        part.set("starting", "Starting Downtify")
        part.child.start()
        if not self._wait_ready(lambda: part.child.running and self.dt_client.health() is not None, part, 120):
            raise downtify.DowntifyError(part.child.error or "Downtify did not start. Its log is in Admin > Add songs.")
        self.dt_client.bootstrap()
        if not self.dt_client.token_works():
            log.warning("Downtify refused Songs' saved token; setting Downtify up again")
            self.dt_setup()
        try:
            # Songs' download settings, again on every start, so an earlier install gets newer ones too
            self.dt_client.update_settings(downtify.SETTINGS)
        except downtify.DowntifyError as e:
            log.info("Downtify settings were not applied: %s", e)
        part.ready = True
        part.set("running")


def get(gs) -> Addons | None:
    return getattr(gs, "addons", None)
