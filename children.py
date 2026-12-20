"""Helper processes that live and die with Songs.

A Child starts a program, writes its output to a log in the data folder, restarts it if it stops (waiting longer
after each crash), and stops it when Songs stops. On Linux the kernel also stops it if Songs itself is killed, so a
helper is never left running on its own.
"""
from __future__ import annotations

import atexit
import ctypes
import logging
import os
import signal
import subprocess
import sys
import threading
import time
from pathlib import Path

log = logging.getLogger("songs.children")

LOG_MAX = 5 * 1024 * 1024
_all: list["Child"] = []
_all_lock = threading.Lock()


def _die_with_parent():
    """Runs in the child before exec: ask Linux to send SIGTERM when Songs exits, however it exits."""
    try:
        libc = ctypes.CDLL("libc.so.6", use_errno=True)
        libc.prctl(1, signal.SIGTERM)   # PR_SET_PDEATHSIG
    except Exception:
        pass


def _rotate(path: Path):
    try:
        if path.exists() and path.stat().st_size > LOG_MAX:
            os.replace(path, path.with_suffix(path.suffix + ".1"))
    except OSError:
        pass


class Child:
    def __init__(self, name, argv, env=None, cwd=None, log_path: Path | None = None):
        self.name, self.argv, self.env, self.cwd = name, [str(a) for a in argv], env, cwd
        self.log_path = log_path
        self.proc: subprocess.Popen | None = None
        self.started_at = None
        self.restarts = 0
        self.last_exit = None
        self.wanted = False
        self._lock = threading.Lock()
        self._thread = None
        self._stop = threading.Event()
        with _all_lock:
            _all.append(self)

    # ------------------------------------------------------------------ state
    @property
    def running(self) -> bool:
        p = self.proc
        return bool(p and p.poll() is None)

    def info(self) -> dict:
        return {"running": self.running, "pid": self.proc.pid if self.running else None, "started_at": self.started_at,
                "restarts": self.restarts, "last_exit": self.last_exit}

    def log_tail(self, lines=40) -> list[str]:
        if not self.log_path or not self.log_path.exists():
            return []
        with open(self.log_path, "rb") as fh:
            fh.seek(0, 2)
            fh.seek(max(0, fh.tell() - 16384))
            return fh.read().decode("utf-8", "replace").splitlines()[-lines:]

    # ------------------------------------------------------------------ control
    def _spawn(self):
        out = subprocess.DEVNULL
        if self.log_path:
            self.log_path.parent.mkdir(parents=True, exist_ok=True)
            _rotate(self.log_path)
            out = open(self.log_path, "ab", buffering=0)
        try:
            self.proc = subprocess.Popen(self.argv, env=self.env, cwd=self.cwd, stdin=subprocess.DEVNULL, stdout=out,
                                         stderr=subprocess.STDOUT, close_fds=True,
                                         preexec_fn=_die_with_parent if sys.platform.startswith("linux") else None)
        finally:
            if out is not subprocess.DEVNULL:
                out.close()
        self.started_at = time.time()
        log.info("%s started (pid %s)", self.name, self.proc.pid)

    def start(self):
        """Start and keep running until stop(). Safe to call again."""
        with self._lock:
            self.wanted = True
            if self._thread and self._thread.is_alive():
                return
            self._stop.clear()
            self._thread = threading.Thread(target=self._watch, name=f"gs-child-{self.name}", daemon=True)
            self._thread.start()

    def _watch(self):
        delay = 5
        while not self._stop.is_set():
            try:
                self._spawn()
            except OSError as e:
                self.last_exit = f"could not start: {e}"
                log.error("%s could not start: %s", self.name, e)
                if self._stop.wait(60):
                    return
                continue
            t0 = time.time()
            while not self._stop.is_set():
                if self.proc.poll() is not None:
                    break
                self._stop.wait(1.0)
            if self._stop.is_set():
                return
            code = self.proc.returncode
            self.last_exit = f"stopped with code {code}"
            self.restarts += 1
            delay = 5 if time.time() - t0 > 300 else min(delay * 2, 300)
            log.warning("%s stopped (code %s); starting it again in %d s", self.name, code, delay)
            if self._stop.wait(delay):
                return

    def stop(self, timeout=10):
        with self._lock:
            self.wanted = False
            self._stop.set()
            p = self.proc
        if p and p.poll() is None:
            try:
                p.terminate()
                p.wait(timeout)
            except subprocess.TimeoutExpired:
                p.kill()
                p.wait(5)
            except OSError:
                pass
            log.info("%s stopped", self.name)
        if self._thread and self._thread is not threading.current_thread():
            self._thread.join(timeout + 2)

    def restart(self):
        self.stop()
        self.start()


def stop_all():
    with _all_lock:
        kids = list(_all)
    for k in kids:
        try:
            k.stop()
        except Exception:
            log.exception("stopping %s failed", k.name)


atexit.register(stop_all)
