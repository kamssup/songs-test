"""Runs Navidrome and Downtify as parts of Songs: installs them on first start, starts them with Songs, stops them
with Songs, restarts them if they stop, and keeps Navidrome's library and accounts in step with Songs.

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
        self.sync_now = threading.Event()
        self.last_sync = None
        self.last_sync_result = None
        self._threads = []

    # ------------------------------------------------------------------ lifecycle
    def start(self):
        for name, fn in (("navidrome", self._nd_loop), ("downtify", self._dt_loop)):
            t = threading.Thread(target=self._guard, args=(name, fn), name=f"gs-addon-{name}", daemon=True)
            t.start()
            self._threads.append(t)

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
            if part.child and not part.child.running and part.child.restarts:
                return False
            if check():
                return True
            time.sleep(1)
        return False

    # ------------------------------------------------------------------ Navidrome
    def _nd_loop(self):
        c, d = self.gs.cfg, self.gs.db
        part = self.nd
        last_sync = last_reconcile = 0.0
        while not self.stop_flag.is_set():
            if not navidrome.enabled(d, c):
                if part.child:
                    part.child.stop()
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
                if part.child and not part.child.running:
                    part.set("starting", "Navidrome stopped; starting it again")
                    if self._wait_ready(lambda: self.nd_client.ping() is not None, part, 60):
                        part.set("running")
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
                                        log_path=nd / "navidrome.log")
        part.set("starting", "Starting Navidrome")
        part.child.start()
        if not self._wait_ready(lambda: self.nd_client.ping() is not None, part, 120):
            raise navidrome.NavidromeError("Navidrome did not start. Its log is in Admin > Navidrome.")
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
                if part.child:
                    part.child.stop()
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
            waiting = d.one("SELECT COUNT(*) n FROM downtify_imports WHERE status IN ('queued','downloading')")["n"]
            if waiting:
                try:
                    downtify.watch_once(self.gs, self.dt_client)
                    if part.error:
                        part.set("running")
                except downtify.DowntifyError as e:
                    part.error = str(e)
            if part.child and not part.child.running and part.state == "running":
                part.set("starting", "Downtify stopped; starting it again")
                if self._wait_ready(lambda: self.dt_client.health() is not None, part, 90):
                    part.set("running")
            if self._wait(WATCH_INTERVAL if waiting else 15, self.dt_kick):
                return

    def _dt_start(self):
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
                                        env=env, cwd=str(home), log_path=home / "downtify.log")
        part.set("starting", "Starting Downtify")
        part.child.start()
        if not self._wait_ready(lambda: self.dt_client.health() is not None, part, 120):
            raise downtify.DowntifyError("Downtify did not start. Its log is in Admin > Add songs.")
        self.dt_client.bootstrap()
        part.ready = True
        part.set("running")


def get(gs) -> Addons | None:
    return getattr(gs, "addons", None)
