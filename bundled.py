"""Programs Songs fetches and runs for itself: Navidrome, Downtify with the tools it needs (Deno, uv), and Node to
build the website when the server has no Node of its own (see sitebuild.py).

Every download is pinned to one version and checked against a SHA-256 written here before anything is unpacked, so
a changed or tampered file is refused. Everything lands under GSONGS_DATA/bundled and is fetched only once.
Downtify is source code, not a binary: it is cloned at a pinned commit (the commit id is checked) and installed into
its own virtual environment with uv, which also brings a suitable Python when the system one is too old or too new.
"""
from __future__ import annotations

import hashlib
import io
import logging
import os
import platform
import re
import shutil
import subprocess
import tarfile
import tempfile
import threading
import time
import zipfile
from pathlib import Path

log = logging.getLogger("songs.bundled")

GITHUB = "https://github.com"

NAVIDROME = {
    "version": "0.65.0",
    "url": GITHUB + "/navidrome/navidrome/releases/download/v{version}/navidrome_{version}_linux_{arch}.tar.gz",
    "arch": {"amd64": "amd64", "arm64": "arm64", "armv7": "armv7"},
    "sha256": {
        "amd64": "27a0509daa301c42a8e2b72acbec5152ac549b53f34f882eb48354c68ee7a3e8",
        "arm64": "3f2a9348b882eff50c8317cbcf297793700e8a98a1a0d8b31473453c3db19dbb",
        "armv7": "f226274d74f8cbf0d2aae6ae79329b4761ca49719d7edcb42bfd3779a933d01a",
    },
    "member": "navidrome",
    "format": "tar",
}

# yt-dlp needs a JavaScript runtime to read YouTube; Downtify's own image ships Deno for that.
DENO = {
    "version": "2.9.9",
    "url": GITHUB + "/denoland/deno/releases/download/v{version}/deno-{arch}.zip",
    "arch": {"amd64": "x86_64-unknown-linux-gnu", "arm64": "aarch64-unknown-linux-gnu"},
    "sha256": {
        "amd64": "96d071a7efe3104f3aab665ea4cfd7be8268a9b0e1ecdb4648b0108da91dd909",
        "arm64": "038787cef2029b4c8260abfea17bbfd7b7af2d62e023d4d629d0006848c36df1",
    },
    "member": "deno",
    "format": "zip",
}

UV = {
    "version": "0.14.0",
    "url": GITHUB + "/astral-sh/uv/releases/download/{version}/uv-{arch}.tar.gz",
    "arch": {"amd64": "x86_64-unknown-linux-gnu", "arm64": "aarch64-unknown-linux-gnu", "armv7": "armv7-unknown-linux-gnueabihf"},
    "sha256": {
        "amd64": "5ef099434875a9c9178db4c6d058b829f9b0619aaf9258ee38dec848acc216b9",
        "arm64": "8c02faed8eca1fba99194a9ee56c4795ff78d894bb28559cc2898257d7a88fef",
        "armv7": "56c065bfae8b4eec057c17cca41e83d8bd6838de9974646b038178de4e1dcca1",
    },
    "member": "uv",
    "format": "tar",
}

DOWNTIFY = {
    "version": "3.16.1",
    "repo": GITHUB + "/henriquesebastiao/downtify",
    "tag": "3.16.1",
    "commit": "703d1ea2cd3d92e35e560062267a4580105de8e5",
    "python": ">=3.11,<3.15",
}

# Node builds the website (sitebuild.py) when the server has no Node 20 or newer. Node 24 has no 32-bit ARM build,
# so that processor gets Node 22. The SHA-256 values are from nodejs.org's SHASUMS256.txt for each release.
NODE = {
    "url": "https://nodejs.org/dist/v{version}/node-v{version}-linux-{arch}.tar.gz",
    "arch": {"amd64": "x64", "arm64": "arm64", "armv7": "armv7l"},
    "versions": {"amd64": "24.24.0", "arm64": "24.24.0", "armv7": "22.21.1"},
    "sha256": {
        "amd64": "dde10a3a9dc4b3a942ecd0aef322dd9ed3ad869eebe7988cfba8101efd6ea937",
        "arm64": "b6f6681e3560e4d61ffbcd6686e25640624276f4b6b28015647bbeee0fb9a5a8",
        "armv7": "40d3d09aee556abc297dd782864fcc6b9e60acd438ff0660ba9ddcd569c00920",
    },
}

SPECS = {"navidrome": NAVIDROME, "deno": DENO, "uv": UV}
MAX_DOWNLOAD = 300 * 1024 * 1024
_locks: dict[str, threading.Lock] = {}
_locks_guard = threading.Lock()


class InstallError(Exception):
    """A step failed in a way the admin can act on. The message says what to do."""


def _lock(name) -> threading.Lock:
    with _locks_guard:
        return _locks.setdefault(name, threading.Lock())


def machine_arch() -> str | None:
    m = platform.machine().lower()
    if m in ("x86_64", "amd64"):
        return "amd64"
    if m in ("aarch64", "arm64"):
        return "arm64"
    if m.startswith("armv7") or m == "armv8l":
        return "armv7"
    return None


def root(c) -> Path:
    return c.data / "bundled"


def _home(c) -> Path:
    """A private home for the helpers: under systemd the service user's real home is read-only."""
    p = root(c) / "home"
    p.mkdir(parents=True, exist_ok=True)
    return p


def helper_env(c, extra: dict | None = None) -> dict:
    """Environment for every helper process: proxy settings kept, home and caches moved into the data folder."""
    env = {k: v for k, v in os.environ.items() if not k.startswith("GSONGS_")}
    home = _home(c)
    env.update(HOME=str(home), XDG_CACHE_HOME=str(home / ".cache"), XDG_CONFIG_HOME=str(home / ".config"),
               XDG_DATA_HOME=str(home / ".local" / "share"), PIP_DISABLE_PIP_VERSION_CHECK="1",
               UV_CACHE_DIR=str(root(c) / "uv-cache"), UV_PYTHON_INSTALL_DIR=str(root(c) / "python"),
               DENO_DIR=str(home / ".deno"), PYTHONDONTWRITEBYTECODE="1")
    env.update(extra or {})
    return env


def binary_path(c, name) -> Path:
    spec = SPECS[name]
    return root(c) / f"{name}-{spec['version']}" / spec["member"]


def is_installed(c, name) -> bool:
    p = binary_path(c, name)
    return p.is_file() and os.access(p, os.X_OK)


def _download(url, expected, report=None) -> bytes:
    import requests
    h = hashlib.sha256()
    buf = io.BytesIO()
    with requests.get(url, stream=True, timeout=(15, 120), headers={"User-Agent": "Songs"}) as r:
        if r.status_code != 200:
            raise InstallError(f"Download failed with HTTP {r.status_code}: {url}")
        total = int(r.headers.get("Content-Length") or 0)
        for chunk in r.iter_content(1 << 16):
            buf.write(chunk)
            h.update(chunk)
            if buf.tell() > MAX_DOWNLOAD:
                raise InstallError("Download is larger than expected; stopped.")
            if report and total:
                report(buf.tell() / total)
    got = h.hexdigest()
    if got != expected:
        raise InstallError(f"The downloaded file's checksum does not match the pinned one, so it was not used. ({url})")
    return buf.getvalue()


def _extract_member(data: bytes, fmt: str, member: str) -> bytes:
    """Read one file out of the archive by its base name; nothing else is written to disk."""
    if fmt == "tar":
        with tarfile.open(fileobj=io.BytesIO(data), mode="r:gz") as tf:
            for m in tf.getmembers():
                if m.isfile() and Path(m.name).name == member:
                    return tf.extractfile(m).read()
    else:
        with zipfile.ZipFile(io.BytesIO(data)) as zf:
            for n in zf.namelist():
                if Path(n).name == member and not n.endswith("/"):
                    return zf.read(n)
    raise InstallError(f"'{member}' was not found in the downloaded archive.")


def install_binary(c, name, report=None) -> Path:
    """Fetch a pinned program once. Returns the path of the executable."""
    spec = SPECS[name]
    with _lock(name):
        dest = binary_path(c, name)
        if is_installed(c, name):
            return dest
        arch = machine_arch()
        if arch not in spec["arch"]:
            raise InstallError(f"{name} has no build for this processor ({platform.machine()}).")
        url = spec["url"].format(version=spec["version"], arch=spec["arch"][arch])
        log.info("downloading %s %s for %s", name, spec["version"], arch)
        data = _download(url, spec["sha256"][arch], report)
        blob = _extract_member(data, spec["format"], spec["member"])
        dest.parent.mkdir(parents=True, exist_ok=True)
        tmp = dest.with_name(dest.name + ".part")
        tmp.write_bytes(blob)
        tmp.chmod(0o755)
        os.replace(tmp, dest)
        log.info("%s %s installed at %s", name, spec["version"], dest)
        return dest


# --------------------------------------------------------------------------- Downtify
def downtify_dir(c) -> Path:
    return root(c) / f"downtify-{DOWNTIFY['version']}"


def downtify_python(c) -> Path:
    return downtify_dir(c) / "venv" / "bin" / "python"


def downtify_installed(c) -> bool:
    d = downtify_dir(c)
    marker = d / ".installed"
    return marker.is_file() and marker.read_text().strip() == DOWNTIFY["commit"] and downtify_python(c).exists()


def _run(argv, env, cwd=None, timeout=1800, what=""):
    try:
        r = subprocess.run(argv, env=env, cwd=cwd, capture_output=True, text=True, timeout=timeout)
    except FileNotFoundError:
        raise InstallError(f"{argv[0]} is not installed on the server.")
    except subprocess.TimeoutExpired:
        raise InstallError(f"{what or argv[0]} took too long and was stopped.")
    if r.returncode != 0:
        tail = (r.stderr or r.stdout or "").strip().splitlines()[-6:]
        raise InstallError(f"{what or argv[0]} failed: " + " | ".join(tail)[:600])
    return r.stdout


def install_downtify(c, report=None) -> Path:
    """Clone Downtify at the pinned commit and install it with uv. Returns the venv's python."""
    with _lock("downtify"):
        if downtify_installed(c):
            return downtify_python(c)
        if not shutil.which("git"):
            raise InstallError("git is needed to fetch Downtify. Install it with: sudo apt install git")
        uv = install_binary(c, "uv")
        env = helper_env(c)
        base = downtify_dir(c)
        root(c).mkdir(parents=True, exist_ok=True)
        work = Path(tempfile.mkdtemp(prefix="downtify-", dir=root(c)))
        try:
            src = work / "src"
            if report:
                report("Fetching Downtify")
            _run(["git", "clone", "--quiet", "--depth", "1", "--branch", DOWNTIFY["tag"], DOWNTIFY["repo"], str(src)],
                 env, timeout=600, what="Fetching Downtify")
            head = _run(["git", "-C", str(src), "rev-parse", "HEAD"], env, what="Checking Downtify").strip()
            if head != DOWNTIFY["commit"]:
                raise InstallError("Downtify's code is not the pinned version, so it was not installed.")
            shutil.rmtree(src / ".git", ignore_errors=True)
            if report:
                report("Setting up Python for Downtify")
            _run([str(uv), "venv", "--quiet", "--python", DOWNTIFY["python"], str(work / "venv")], env, cwd=work,
                 timeout=900, what="Setting up Python")
            if report:
                report("Installing Downtify's packages")
            _run([str(uv), "pip", "install", "--quiet", "--python", str(work / "venv" / "bin" / "python"),
                  "-r", str(src / "requirements.txt")], env, cwd=work, timeout=1800, what="Installing Downtify's packages")
            gui = work / "gui"
            gui.mkdir()
            (gui / "index.html").write_text("<!doctype html><title>Downtify</title><p>Downtify runs inside Songs. "
                                            "Add songs from Songs: Admin, Add songs.</p>")
            if base.exists():
                shutil.rmtree(base)
            # The venv records its own path, so it has to be made where it stays: move, then repair if needed.
            os.replace(work, base)
            if not _venv_ok(base):
                _run([str(uv), "venv", "--quiet", "--allow-existing", "--python", DOWNTIFY["python"], str(base / "venv")],
                     env, cwd=base, timeout=900, what="Setting up Python")
                _run([str(uv), "pip", "install", "--quiet", "--python", str(base / "venv" / "bin" / "python"),
                      "-r", str(base / "src" / "requirements.txt")], env, cwd=base, timeout=1800,
                     what="Installing Downtify's packages")
                if not _venv_ok(base):
                    raise InstallError("Downtify's Python packages did not install properly. Songs tries again later.")
            # Marked installed only now that it runs, so a failed install is tried again rather than kept.
            (base / ".installed").write_text(DOWNTIFY["commit"])
            # the venv holds its own copies (hard links) of the packages, so the download cache is no longer needed
            shutil.rmtree(root(c) / "uv-cache", ignore_errors=True)
            log.info("Downtify %s installed at %s", DOWNTIFY["version"], base)
            return downtify_python(c)
        finally:
            if work.exists():
                shutil.rmtree(work, ignore_errors=True)


def _venv_ok(base: Path) -> bool:
    py = base / "venv" / "bin" / "python"
    try:
        r = subprocess.run([str(py), "-c", "import fastapi, yt_dlp, mutagen"], capture_output=True, timeout=120)
        return r.returncode == 0
    except Exception:
        return False


# --------------------------------------------------------------------------- keeping yt-dlp current
# YouTube changes often and yt-dlp follows with new releases every few weeks; an old one starts failing downloads.
# Songs checks PyPI at most once a day and upgrades yt-dlp inside Downtify's environment when a newer one is out.
# GSONGS_YTDLP_UPDATE=0 turns this off.
YTDLP_CHECK_EVERY = 24 * 3600


def ytdlp_version(c) -> str | None:
    for p in (downtify_dir(c) / "venv" / "lib").glob("python*/site-packages/yt_dlp-*.dist-info"):
        return p.name[len("yt_dlp-"):-len(".dist-info")]
    return None


def _version_key(v: str):
    return tuple(int(x) if x.isdigit() else 0 for x in re.split(r"[.\-]", v or "0"))


def latest_ytdlp(timeout=15) -> str | None:
    import requests
    try:
        r = requests.get("https://pypi.org/pypi/yt-dlp/json", timeout=timeout)
        return str(r.json()["info"]["version"]) if r.status_code == 200 else None
    except (requests.RequestException, ValueError, KeyError):
        return None


def update_ytdlp(c, force=False) -> str | None:
    """Upgrade yt-dlp in Downtify's environment if PyPI has a newer release. Returns the new version, or None."""
    if not downtify_installed(c):
        return None
    stamp = root(c) / "ytdlp-check"
    if not force:
        try:
            if time.time() - stamp.stat().st_mtime < YTDLP_CHECK_EVERY:
                return None
        except OSError:
            pass
    stamp.parent.mkdir(parents=True, exist_ok=True)
    stamp.touch()
    have, latest = ytdlp_version(c), latest_ytdlp()
    if not latest or (have and _version_key(latest) <= _version_key(have)):
        return None
    with _lock("downtify"):
        uv = install_binary(c, "uv")
        _run([str(uv), "pip", "install", "--quiet", "--python", str(downtify_python(c)), f"yt-dlp=={latest}"],
             helper_env(c), cwd=downtify_dir(c), timeout=900, what="Updating yt-dlp")
        shutil.rmtree(root(c) / "uv-cache", ignore_errors=True)
    log.info("yt-dlp updated from %s to %s", have, latest)
    return latest



# --------------------------------------------------------------------------- Node
def node_dir(c) -> Path | None:
    arch = machine_arch()
    if arch not in NODE["arch"]:
        return None
    return root(c) / f"node-{NODE['versions'][arch]}"


def node_installed(c) -> bool:
    d = node_dir(c)
    return bool(d) and (d / "bin" / "node").is_file() and (d / "lib" / "node_modules" / "npm" / "bin" / "npm-cli.js").is_file()


def _safe_extract(data: bytes, dest: Path):
    """Unpack a .tar.gz into dest, dropping its top folder. Paths that would leave dest, devices and links that point
    outside dest are refused."""
    dest = dest.resolve()
    with tarfile.open(fileobj=io.BytesIO(data), mode="r:gz") as tf:
        for m in tf.getmembers():
            parts = Path(m.name).parts[1:]
            if not parts:
                continue
            rel = Path(*parts)
            target = (dest / rel).resolve()
            if rel.is_absolute() or ".." in rel.parts or (target != dest and dest not in target.parents):
                raise InstallError("The Node archive has a file outside its folder, so it was not used.")
            if m.isdir():
                target.mkdir(parents=True, exist_ok=True)
            elif m.issym():
                link = (target.parent / m.linkname).resolve()
                if dest not in link.parents:
                    raise InstallError("The Node archive has a link outside its folder, so it was not used.")
                target.parent.mkdir(parents=True, exist_ok=True)
                if target.is_symlink() or target.exists():
                    target.unlink()
                os.symlink(m.linkname, target)
            elif m.isfile():
                target.parent.mkdir(parents=True, exist_ok=True)
                with tf.extractfile(m) as src, open(target, "wb") as out:
                    shutil.copyfileobj(src, out)
                os.chmod(target, (m.mode & 0o755) | 0o600)
            # hard links, devices and fifos are not needed and are skipped


def install_node(c, report=None) -> Path:
    """Fetch the pinned Node once into the data folder. Returns the folder that holds bin/node."""
    with _lock("node"):
        dest = node_dir(c)
        if dest is None:
            raise InstallError(f"Node has no build for this processor ({platform.machine()}). Install Node 20 or newer.")
        if node_installed(c):
            return dest
        arch = machine_arch()
        version = NODE["versions"][arch]
        url = NODE["url"].format(version=version, arch=NODE["arch"][arch])
        log.info("downloading Node %s for %s", version, arch)
        data = _download(url, NODE["sha256"][arch], report)
        tmp = dest.with_name(dest.name + ".part")
        shutil.rmtree(tmp, ignore_errors=True)
        tmp.mkdir(parents=True)
        _safe_extract(data, tmp)
        if not (tmp / "bin" / "node").is_file():
            shutil.rmtree(tmp, ignore_errors=True)
            raise InstallError("The Node archive did not contain bin/node.")
        shutil.rmtree(dest, ignore_errors=True)
        os.replace(tmp, dest)
        log.info("Node %s installed at %s", version, dest)
        return dest
