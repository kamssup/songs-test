"""Helper processes that live and die with Songs.

A Child starts a program in its own process group, writes its output to a log in the data folder, restarts it if it
stops (waiting longer after each crash, and giving up after several quick crashes in a row), and stops the whole
group when Songs stops. On Linux the kernel also stops it if Songs itself is killed.

Before each start it clears what an earlier Songs may have left behind: a helper recorded in its pid file, or any of
Songs' own helpers still holding the port. A port held by some other program is reported, not touched.
"""
from __future__ import annotations

import atexit
import ctypes
import logging
import os
import signal
import socket
import subprocess
import sys
import threading
import time
from pathlib import Path

log = logging.getLogger("songs.children")

LOG_MAX = 5 * 1024 * 1024
QUICK_EXIT_S = 30          # a run shorter than this counts as a crash at start
MAX_QUICK_EXITS = 5        # after this many in a row, stop trying until restart()
_all: list["Child"] = []
_all_lock = threading.Lock()


class PortBusy(Exception):
    """The helper's port is held by a program that isn't one of Songs' helpers."""


def _child_setup():
    """Runs in the child before exec: its own process group, and SIGTERM from Linux when Songs exits however it exits."""
    try:
        os.setsid()
    except OSError:
        pass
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


# --------------------------------------------------------------------------- processes and ports (Linux /proc)
def alive(pid: int) -> bool:
    try:
        os.kill(pid, 0)
    except ProcessLookupError:
        return False
    except PermissionError:
        return True
    try:   # a zombie is not alive
        with open(f"/proc/{pid}/stat") as fh:
            return fh.read().rsplit(")", 1)[1].split()[0] != "Z"
    except (OSError, IndexError):
        return True


def cmdline(pid: int) -> str:
    try:
        with open(f"/proc/{pid}/cmdline", "rb") as fh:
            return fh.read().replace(b"\0", b" ").decode("utf-8", "replace").strip()
    except OSError:
        return ""


def port_in_use(port: int, host="127.0.0.1") -> bool:
    s = socket.socket(socket.AF_INET, socket.SOCK_STREAM)
    s.settimeout(1)
    try:
        return s.connect_ex((host, port)) == 0
    finally:
        s.close()


def port_owners(port: int) -> list[int]:
    """Pids of processes listening on a TCP port, as far as this user can see."""
    inodes = set()
    for table in ("/proc/net/tcp", "/proc/net/tcp6"):
        try:
            with open(table) as fh:
                next(fh, None)
                for line in fh:
                    parts = line.split()
                    if len(parts) > 9 and parts[3] == "0A" and int(parts[1].rsplit(":", 1)[1], 16) == port:
                        inodes.add(parts[9])
        except (OSError, ValueError, IndexError):
            continue
    if not inodes:
        return []
    want = {f"socket:[{i}]" for i in inodes}
    pids = []
    for d in os.listdir("/proc"):
        if not d.isdigit():
            continue
        try:
            for fd in os.listdir(f"/proc/{d}/fd"):
                try:
                    if os.readlink(f"/proc/{d}/fd/{fd}") in want:
                        pids.append(int(d))
                        break
                except OSError:
                    continue
        except OSError:
            continue
    return pids


def kill_tree(pid: int, timeout=10):
    """SIGTERM the process's group (or only the process, if it shares Songs' group), then SIGKILL what is left."""
    try:
        pgid = os.getpgid(pid)
    except ProcessLookupError:
        return
    own = pgid == os.getpgid(0)

    def send(sig):
        try:
            if own:
                os.kill(pid, sig)       # never signal Songs' own group
            else:
                os.killpg(pgid, sig)
        except ProcessLookupError:
            pass
        except PermissionError:
            log.warning("not allowed to stop process %s", pid)
    send(signal.SIGTERM)
    end = time.time() + timeout
    while time.time() < end and alive(pid):
        time.sleep(0.2)
    if alive(pid):
        send(signal.SIGKILL)
        end = time.time() + 5
        while time.time() < end and alive(pid):
            time.sleep(0.1)


class Child:
    def __init__(self, name, argv, env=None, cwd=None, log_path: Path | None = None, pid_file: Path | None = None,
                 port: int | None = None, marker: str | None = None, port_env: str | None = None):
        """marker: text in the command line of this helper's processes (its path in Songs' bundled folder), so a
        leftover copy can be told apart from somebody else's program."""
        self.name, self.argv, self.env, self.cwd = name, [str(a) for a in argv], env, cwd
        self.log_path, self.pid_file, self.port = log_path, pid_file, port
        self.port_env = port_env or f"GSONGS_{name.upper()}_PORT"
        self.marker = str(marker or self.argv[0])
        self.proc: subprocess.Popen | None = None
        self.started_at = None
        self.restarts = 0
        self.last_exit = None
        self.error = None            # why it is not running and Songs stopped trying, for the Admin page
        self.wanted = False
        self._quick = 0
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

    @property
    def gave_up(self) -> bool:
        return bool(self.error) and not (self._thread and self._thread.is_alive())

    def info(self) -> dict:
        return {"running": self.running, "pid": self.proc.pid if self.running else None, "started_at": self.started_at,
                "restarts": self.restarts, "last_exit": self.last_exit, "error": self.error}

    def log_tail(self, lines=40) -> list[str]:
        return log_tail(self.log_path, lines)

    # ------------------------------------------------------------------ leftovers
    def _ours(self, pid: int) -> bool:
        return bool(self.marker) and self.marker in cmdline(pid)

    def clear_leftovers(self):
        """Stop a copy of this helper that an earlier Songs left running. Raises PortBusy if another program has the port."""
        if self.pid_file and self.pid_file.exists():
            try:
                pid = int(self.pid_file.read_text().split()[0])
            except (OSError, ValueError, IndexError):
                pid = 0
            if pid and pid != os.getpid() and alive(pid) and self._ours(pid):
                log.warning("%s: stopping a copy left running from before (pid %s)", self.name, pid)
                kill_tree(pid)
            self.pid_file.unlink(missing_ok=True)
        if not self.port or not port_in_use(self.port):
            return
        owners = [p for p in port_owners(self.port) if p != os.getpid()]
        others = []
        for pid in owners:
            if self._ours(pid):
                log.warning("%s: stopping an old copy that still holds port %s (pid %s)", self.name, self.port, pid)
                kill_tree(pid)
            else:
                others.append(pid)
        end = time.time() + 10
        while time.time() < end and port_in_use(self.port):
            if others:
                break
            time.sleep(0.3)
        if port_in_use(self.port):
            who = ", ".join(f"process {p} ({cmdline(p)[:80] or 'unknown'})" for p in others) or "a program Songs can't see"
            raise PortBusy(f"Port {self.port} is already used by {who}. Stop that program, or set {self.port_env} to a "
                           "free port, then restart Songs.")

    # ------------------------------------------------------------------ control
    def _spawn(self):
        out = subprocess.DEVNULL
        if self.log_path:
            self.log_path.parent.mkdir(parents=True, exist_ok=True)
            _rotate(self.log_path)
            out = open(self.log_path, "ab", buffering=0)
        linux = sys.platform.startswith("linux")
        try:
            self.proc = subprocess.Popen(self.argv, env=self.env, cwd=self.cwd, stdin=subprocess.DEVNULL, stdout=out,
                                         stderr=subprocess.STDOUT, close_fds=True,
                                         preexec_fn=_child_setup if linux else None, start_new_session=not linux)
        finally:
            if out is not subprocess.DEVNULL:
                out.close()
        self.started_at = time.time()
        if self.pid_file:
            try:
                self.pid_file.parent.mkdir(parents=True, exist_ok=True)
                self.pid_file.write_text(f"{self.proc.pid}\n")
            except OSError:
                pass
        log.info("%s started (pid %s)", self.name, self.proc.pid)
        self.note(f"Songs started {self.name} (process {self.proc.pid})")

    def note(self, text: str):
        """A line in the helper's own log, so its log in Admin says when and why Songs started or stopped it."""
        if not self.log_path:
            return
        try:
            self.log_path.parent.mkdir(parents=True, exist_ok=True)
            with open(self.log_path, "a", encoding="utf-8") as fh:
                fh.write(f"{time.strftime('%Y-%m-%d %H:%M:%S')} | SONGS    | {text}\n")
        except OSError:
            pass

    def start(self):
        """Start and keep running until stop(). Safe to call again; after Songs gave up, it tries afresh."""
        with self._lock:
            self.wanted = True
            if self._thread and self._thread.is_alive():
                return
            self.error = None
            self._quick = 0
            self._stop.clear()
            self._thread = threading.Thread(target=self._watch, name=f"gs-child-{self.name}", daemon=True)
            self._thread.start()

    def _watch(self):
        delay = 5
        if self.pid_file and self.pid_file.exists() and not self.restarts:
            # Songs removes the file when it stops the helper itself, so its run ended along with the Songs
            # process that ran it (a restart of Songs, or that process being stopped)
            self.note(f"{self.name}'s last run ended with the Songs process that ran it")
        while not self._stop.is_set():
            try:
                self.clear_leftovers()
                self._spawn()
            except PortBusy as e:
                self.error = self.last_exit = str(e)
                log.error("%s: %s", self.name, e)
                if self._stop.wait(300):
                    return
                continue
            except OSError as e:
                self.error = self.last_exit = f"could not start: {e}"
                log.error("%s could not start: %s", self.name, e)
                if self._stop.wait(60):
                    return
                continue
            self.error = None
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
            try:   # anything it started in its group goes too, so nothing holds the port for the next try
                os.killpg(self.proc.pid, signal.SIGKILL)
            except (ProcessLookupError, PermissionError, OSError):
                pass
            if time.time() - t0 < QUICK_EXIT_S:
                self._quick += 1
                if self._quick >= MAX_QUICK_EXITS:
                    self.error = (f"It stopped {self._quick} times in a row right after starting, so Songs stopped "
                                  "trying. The log below shows why; Restart tries again.")
                    log.error("%s: %s", self.name, self.error)
                    return
                delay = min(5 * 2 ** (self._quick - 1), 300)
            else:
                self._quick, delay = 0, 5
            log.warning("%s stopped (code %s); starting it again in %d s", self.name, code, delay)
            self.note(f"{self.name} stopped by itself (code {code}); Songs starts it again in {delay} s")
            if self._stop.wait(delay):
                return

    def stop(self, timeout=10, reason="Songs is stopping"):
        with self._lock:
            self.wanted = False
            self._stop.set()
            p = self.proc
        if p and p.poll() is None:
            kill_tree(p.pid, timeout)
            try:
                p.wait(2)
            except subprocess.TimeoutExpired:
                pass
            log.info("%s stopped: %s", self.name, reason)
            self.note(f"Songs stopped {self.name}: {reason}")
        if self.pid_file:
            self.pid_file.unlink(missing_ok=True)
        if self._thread and self._thread is not threading.current_thread():
            self._thread.join(timeout + 2)

    def restart(self, reason="restarted"):
        self.stop(reason=reason)
        self.start()


def log_tail(path, lines=40) -> list[str]:
    """The last lines of a helper's log file. Any Songs process can read it, not only the one running the helper."""
    try:
        with open(path, "rb") as fh:
            fh.seek(0, 2)
            fh.seek(max(0, fh.tell() - 16384))
            return fh.read().decode("utf-8", "replace").splitlines()[-lines:]
    except (OSError, TypeError):
        return []


def stop_all():
    with _all_lock:
        kids = list(_all)
    for k in kids:
        try:
            k.stop()
        except Exception:
            log.exception("stopping %s failed", k.name)


atexit.register(stop_all)
