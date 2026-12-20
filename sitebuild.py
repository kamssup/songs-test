"""Songs builds its own website from the sources in frontend/, so no built copy is kept in git.

Why: a built copy in git made every two changes that touched the website clash, and a merged copy never matched the
merged sources. Now the server builds the site itself:

- When it builds: whenever the website sources differ from the last good build (checked at start and every
  CHECK_INTERVAL seconds), or when an admin presses Rebuild. The sources are hashed (SITE_FILES below), so a
  restart with no website change builds nothing.
- Where it runs: in the Songs helpers process (addons.py), which outlives gunicorn workers, under its own lock
  (site/build.lock), so with several workers the site is built once.
- Node: the server's own Node 20 or newer if it has one; otherwise Songs downloads a pinned Node release once into
  its data folder and checks it against a pinned SHA-256 (bundled.install_node), the same way it gets Navidrome.
- Safety: the build runs in its own copy of the sources (site/work). A finished build goes to site/builds/<hash>
  and only then becomes the live one (site/current.json), so a failed build never replaces the last good one. The
  newest two builds are kept.
- The Admin dashboard shows the state, the Node used and the end of the build log, with a Rebuild button.

Which copy the website is served from (live_dist): GSONGS_DIST if set, else the live build, else a dist/ folder in
the code folder (a developer's `npm run build`, or the browser tests), else a short "getting ready" page.

    python sitebuild.py        build now, in the foreground (prints the log)
"""
from __future__ import annotations

import hashlib
import json
import logging
import os
import re
import shutil
import subprocess
import sys
import threading
import time
from pathlib import Path

import core

log = logging.getLogger("songs.site")

CHECK_INTERVAL = 30.0
RETRY_AFTER = 15 * 60.0           # a failed build of the same sources is tried again after this long
NPM_TIMEOUT = 20 * 60
BUILD_TIMEOUT = 15 * 60
MIN_NODE = 20
KEEP_BUILDS = 2
LOG_TAIL = 4000

# What the website is built from, relative to the code folder.
SITE_DIRS = ("frontend",)
SITE_FILES = ("package.json", "package-lock.json", "vite.config.js", "scripts/gen-icons.mjs", "release.json")
SKIP_DIRS = {"node_modules", "dist", ".vite", "__pycache__"}


# --------------------------------------------------------------------------- paths
def site_root(c) -> Path:
    return c.data / "site"


def _p(c, name) -> Path:
    return site_root(c) / name


def _write_json(path: Path, data: dict):
    path.parent.mkdir(parents=True, exist_ok=True)
    tmp = path.with_name(path.name + f".{os.getpid()}.{threading.get_ident()}.tmp")
    tmp.write_text(json.dumps(data, default=str))
    os.replace(tmp, path)


def _read_json(path: Path) -> dict:
    try:
        return json.loads(path.read_text())
    except (OSError, ValueError):
        return {}


# --------------------------------------------------------------------------- sources
def _source_files(src: Path):
    for d in SITE_DIRS:
        base = src / d
        if not base.is_dir():
            continue
        for dirpath, dirnames, filenames in os.walk(base):
            dirnames[:] = sorted(n for n in dirnames if n not in SKIP_DIRS)
            for n in sorted(filenames):
                yield Path(dirpath) / n
    for f in SITE_FILES:
        if (src / f).is_file():
            yield src / f


def source_hash(src: Path | None = None) -> str:
    """One hash of every website source file (names and contents)."""
    src = src or core.ROOT
    h = hashlib.sha256()
    for f in _source_files(src):
        rel = f.relative_to(src).as_posix()
        if rel.startswith("frontend/public/icons/"):
            continue                       # gen-icons.mjs writes these during the build
        h.update(rel.encode() + b"\0")
        h.update(hashlib.sha256(f.read_bytes()).digest())
    return h.hexdigest()[:16]


def has_sources(src: Path | None = None) -> bool:
    src = src or core.ROOT
    return (src / "frontend" / "index.html").is_file() and (src / "package-lock.json").is_file()


# --------------------------------------------------------------------------- the live copy
_cache = {"key": None, "dist": None}
_cache_lock = threading.Lock()


def current(c) -> dict:
    return _read_json(_p(c, "current.json"))


def live_dist(c) -> Path | None:
    """The folder the website is served from right now (see the module notes), or None when there is none yet."""
    env = os.environ.get("GSONGS_DIST")
    if env:
        return Path(env)
    cur = _p(c, "current.json")
    try:
        key = cur.stat().st_mtime_ns
    except OSError:
        key = None
    with _cache_lock:
        if key is not None and _cache["key"] == key and _cache["dist"] and (_cache["dist"] / "index.html").is_file():
            return _cache["dist"]
    if key is not None:
        info = _read_json(cur)
        d = _p(c, "builds") / str(info.get("hash") or "")
        if info.get("hash") and (d / "index.html").is_file():
            with _cache_lock:
                _cache.update(key=key, dist=d)
            return d
    repo = core.ROOT / "dist"
    if (repo / "index.html").is_file():
        return repo
    return None


def status(c) -> dict:
    """What the Admin page shows."""
    st = _read_json(_p(c, "status.json"))
    cur = current(c)
    src = source_hash() if has_sources() else None
    try:
        tail = _p(c, "build.log").read_text(errors="replace")[-LOG_TAIL:]
    except OSError:
        tail = ""
    state = st.get("state") or ("ready" if cur.get("hash") else "waiting")
    # a build that stopped with its process (the server was restarted mid-build) is not still running
    if state == "building" and time.time() - float(st.get("heartbeat") or 0) > 120:
        state = "stopped"
    up_to_date = bool(src and cur.get("hash") == src)
    error = st.get("error")
    if state in ("failed", "stopped") and up_to_date:
        state, error = "ready", None       # the sources went back to the last good build
    return {"state": state, "step": st.get("step"), "error": error, "node": st.get("node") or cur.get("node"),
            "started_at": st.get("started_at"), "finished_at": st.get("finished_at"),
            "built_hash": cur.get("hash"), "built_at": cur.get("at"), "source_hash": src,
            "up_to_date": up_to_date,
            "serving": _serving(c),
            "log": tail}


def _serving(c) -> str:
    d = live_dist(c)
    if d is None:
        return "none"
    if os.environ.get("GSONGS_DIST"):
        return "custom"
    return "build" if site_root(c) in d.parents else "code_folder"


def request_rebuild(c):
    p = _p(c, "rebuild")
    p.parent.mkdir(parents=True, exist_ok=True)
    p.touch()


# --------------------------------------------------------------------------- Node
def _version_of(node: str) -> tuple[int, str] | None:
    try:
        out = subprocess.run([node, "--version"], capture_output=True, text=True, timeout=20).stdout.strip()
    except (OSError, subprocess.SubprocessError):
        return None
    m = re.match(r"v(\d+)\.", out)
    return (int(m.group(1)), out) if m else None


def find_node(c, report=None) -> dict:
    """Node and npm to build with: the server's own Node 20+ with its npm, or the pinned copy Songs downloads."""
    import bundled
    sys_node = os.environ.get("GSONGS_NODE") or shutil.which("node")
    if sys_node:
        v = _version_of(sys_node)
        npm = shutil.which("npm", path=str(Path(sys_node).resolve().parent) + os.pathsep + os.environ.get("PATH", ""))
        if v and v[0] >= MIN_NODE and npm:
            return {"node": sys_node, "npm": [npm], "bin": str(Path(sys_node).resolve().parent),
                    "label": f"{v[1]} (this server's own)"}
    d = bundled.install_node(c, report)
    node = str(d / "bin" / "node")
    v = _version_of(node)
    if not v:
        raise bundled.InstallError("The downloaded Node does not run on this server.")
    return {"node": node, "npm": [node, str(d / "lib" / "node_modules" / "npm" / "bin" / "npm-cli.js")],
            "bin": str(d / "bin"), "label": f"{v[1]} (downloaded by Songs)"}


# --------------------------------------------------------------------------- building
class BuildError(Exception):
    pass


def _lock(c):
    """Take site/build.lock without waiting. Returns the open file (keep it to hold the lock) or None."""
    import fcntl
    p = _p(c, "build.lock")
    p.parent.mkdir(parents=True, exist_ok=True)
    fd = os.open(p, os.O_RDWR | os.O_CREAT, 0o600)
    try:
        fcntl.flock(fd, fcntl.LOCK_EX | fcntl.LOCK_NB)
    except OSError:
        os.close(fd)
        return None
    return fd


def _unlock(fd):
    import fcntl
    try:
        fcntl.flock(fd, fcntl.LOCK_UN)
    finally:
        os.close(fd)


def _copy_sources(src: Path, work: Path):
    work.mkdir(parents=True, exist_ok=True)
    for d in SITE_DIRS + ("scripts",):
        shutil.rmtree(work / d, ignore_errors=True)
    for f in _source_files(src):
        rel = f.relative_to(src)
        (work / rel).parent.mkdir(parents=True, exist_ok=True)
        shutil.copy2(f, work / rel)


class Builder:
    def __init__(self, c, src: Path | None = None, echo=False):
        self.c, self.src, self.echo = c, src or core.ROOT, echo
        self._st = {}
        self._st_lock = threading.Lock()

    def _status(self, **kw):
        with self._st_lock:
            self._st.update(kw, heartbeat=time.time())
            _write_json(_p(self.c, "status.json"), self._st)

    def _log(self, text):
        with open(_p(self.c, "build.log"), "a", encoding="utf-8", errors="replace") as f:
            f.write(text)
        if self.echo:
            sys.stdout.write(text)
            sys.stdout.flush()

    def _run(self, argv, cwd, env, timeout, what):
        self._log(f"\n$ {what}\n")
        p = subprocess.Popen(argv, cwd=str(cwd), env=env, stdin=subprocess.DEVNULL, stdout=subprocess.PIPE,
                             stderr=subprocess.STDOUT, text=True, errors="replace",
                             preexec_fn=lambda: os.nice(10))
        timer = threading.Timer(timeout, p.kill)
        timer.start()
        started = time.time()
        try:
            for line in p.stdout:
                self._log(line)
            rc = p.wait()
        finally:
            timer.cancel()
        if time.time() - started >= timeout:
            raise BuildError(f"{what} took longer than {timeout // 60} minutes and was stopped.")
        if rc != 0:
            raise BuildError(f"{what} failed (exit code {rc}). The end of the build log says why.")

    def build(self, want: str) -> str:
        """Build the sources whose hash is `want`. Returns the hash of the new live build."""
        done = threading.Event()

        def beat():
            while not done.wait(15):
                self._status()
        threading.Thread(target=beat, name="gs-site-beat", daemon=True).start()
        try:
            return self._build(want)
        finally:
            done.set()

    def _build(self, want: str) -> str:
        import bundled
        c = self.c
        root = site_root(c)
        _p(c, "build.log").write_text(f"Building the website ({want}) at {time.strftime('%Y-%m-%d %H:%M:%S')}\n")
        self._status(state="building", step="Getting Node ready", hash=want, error=None,
                     started_at=time.time(), finished_at=None)
        try:
            node = find_node(c, report=lambda f: self._status(step=f"Downloading Node ({int(f * 100)}%)"))
        except bundled.InstallError as e:
            raise BuildError(str(e)) from e
        self._status(node=node["label"])
        self._log(f"Node {node['label']}\n")
        env = bundled.helper_env(c, {
            "PATH": node["bin"] + os.pathsep + os.environ.get("PATH", "/usr/bin:/bin"),
            "npm_config_update_notifier": "false", "npm_config_fund": "false", "npm_config_audit": "false",
            "npm_config_cache": str(root / "npm-cache"), "PLAYWRIGHT_SKIP_BROWSER_DOWNLOAD": "1",
            "CI": "1", "NO_COLOR": "1", "FORCE_COLOR": "0"})
        env.pop("NODE_ENV", None)          # vite builds for production; npm ci gets --include=dev below
        work = root / "work"
        self._status(step="Copying the website sources")
        _copy_sources(self.src, work)
        lock_hash = hashlib.sha256((work / "package-lock.json").read_bytes()).hexdigest()
        stamp = work / "node_modules" / ".songs-lock-hash"
        if not (stamp.is_file() and stamp.read_text().strip() == lock_hash and (work / "node_modules" / "vite").is_dir()):
            self._status(step="Installing the website's packages")
            self._run(node["npm"] + ["ci", "--include=dev", "--no-audit", "--no-fund", "--loglevel=error"], work, env, NPM_TIMEOUT,
                      "npm ci")
            stamp.write_text(lock_hash)
        self._status(step="Building the website")
        out = root / "builds" / f".{want}.part"
        shutil.rmtree(out, ignore_errors=True)
        self._run([node["node"], "scripts/gen-icons.mjs"], work, env, BUILD_TIMEOUT, "node scripts/gen-icons.mjs")
        self._run([node["node"], "node_modules/vite/bin/vite.js", "build", "--outDir", str(out), "--emptyOutDir"],
                  work, env, BUILD_TIMEOUT, "vite build")
        if not (out / "index.html").is_file() or not (out / "sw.js").is_file():
            raise BuildError("The build finished but the website files are missing.")
        final = root / "builds" / want
        shutil.rmtree(final, ignore_errors=True)
        os.replace(out, final)
        _write_json(_p(c, "current.json"), {"hash": want, "at": time.time(), "node": node["label"]})
        self._prune(want)
        self._status(state="ready", step=None, finished_at=time.time())
        self._log("\nThe new website is live.\n")
        log.info("website built (%s) with Node %s", want, node["label"])
        return want

    def _prune(self, keep: str):
        builds = _p(self.c, "builds")
        dirs = sorted((d for d in builds.iterdir() if d.is_dir() and not d.name.startswith(".")),
                      key=lambda d: d.stat().st_mtime, reverse=True)
        kept = {keep}
        for d in dirs:
            if d.name in kept:
                continue
            if len(kept) < KEEP_BUILDS:
                kept.add(d.name)
                continue
            shutil.rmtree(d, ignore_errors=True)

    def fail(self, err: Exception):
        msg = str(err) or err.__class__.__name__
        self._log(f"\nThe build failed: {msg}\nThe website keeps showing the last good build.\n")
        self._status(state="failed", step=None, error=msg, finished_at=time.time())
        log.warning("website build failed: %s", msg)


def build_if_needed(c, force=False, echo=False) -> str:
    """Build when the sources changed (or force). Returns "built", "up_to_date", "busy", "waiting", "failed" or
    "no_sources". Safe to call from any process: only the one holding the lock builds."""
    if not has_sources():
        return "no_sources"
    want = source_hash()
    cur = current(c).get("hash")
    if cur == want and not force and (_p(c, "builds") / want / "index.html").is_file():
        return "up_to_date"
    st = _read_json(_p(c, "status.json"))
    if (not force and st.get("state") == "failed" and st.get("hash") == want
            and time.time() - float(st.get("finished_at") or 0) < RETRY_AFTER):
        return "waiting"
    fd = _lock(c)
    if fd is None:
        return "busy"
    b = Builder(c, echo=echo)
    try:
        b.build(want)
        return "built"
    except Exception as e:          # noqa: BLE001 - every failure is shown on the Admin page
        b.fail(e)
        return "failed"
    finally:
        _unlock(fd)


def loop(c, stop: threading.Event):
    """Body of the helpers' site thread."""
    while not stop.is_set():
        force = False
        req = _p(c, "rebuild")
        if req.exists():
            try:
                req.unlink()
                force = True
            except FileNotFoundError:
                pass
        try:
            build_if_needed(c, force=force)
        except Exception:
            log.exception("website build check failed")
        stop.wait(CHECK_INTERVAL)


def enabled(c) -> bool:
    return core._bool(os.environ.get("GSONGS_SITE_BUILD"), True) and not os.environ.get("GSONGS_DIST")


if __name__ == "__main__":
    logging.basicConfig(level=logging.INFO, format="%(asctime)s %(levelname)s %(name)s: %(message)s")
    cfg = core.Config()
    cfg.ensure_dirs()
    r = build_if_needed(cfg, force="--force" in sys.argv, echo=True)
    print(f"\n{r}")
    sys.exit(0 if r in ("built", "up_to_date") else 1)
