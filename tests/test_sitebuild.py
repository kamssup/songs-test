"""Songs builds its own website (sitebuild.py): only when the sources change, once across processes, with the
server's Node or a pinned downloaded one, and a failed build never replaces the last good one."""
from __future__ import annotations

import io
import json
import os
import shutil
import stat
import sys
import tarfile
import textwrap
import time
from pathlib import Path

import pytest

import bundled
import core
import sitebuild


@pytest.fixture()
def src(tmp_path, monkeypatch):
    """A small copy of the website sources, used as the code folder."""
    root = tmp_path / "code"
    (root / "frontend" / "src").mkdir(parents=True)
    (root / "frontend" / "index.html").write_text("<html></html>")
    (root / "frontend" / "src" / "main.jsx").write_text("console.log(1)")
    (root / "scripts").mkdir()
    (root / "scripts" / "gen-icons.mjs").write_text("// icons")
    (root / "package.json").write_text("{}")
    (root / "package-lock.json").write_text('{"lockfileVersion": 3}')
    (root / "vite.config.js").write_text("export default {}")
    monkeypatch.setattr(core, "ROOT", root)
    monkeypatch.delenv("GSONGS_DIST", raising=False)
    return root


def _script(path: Path, body: str):
    path.write_text(f"#!{sys.executable}\n" + textwrap.dedent(body))
    path.chmod(path.stat().st_mode | stat.S_IXUSR | stat.S_IXGRP | stat.S_IXOTH)


@pytest.fixture()
def fake_node(tmp_path, monkeypatch):
    """A stand-in for node and npm: `npm ci` makes node_modules/vite, `vite build --outDir X` writes a tiny site.
    The file FAIL makes the build fail."""
    bindir = tmp_path / "fakebin"
    bindir.mkdir()
    calls = bindir / "calls.log"
    _script(bindir / "node", f"""
        import os, sys
        from pathlib import Path
        a = sys.argv[1:]
        open({str(calls)!r}, "a").write(" ".join(a) + "\\n")
        if a == ["--version"]:
            print("v22.3.0"); sys.exit(0)
        if a and a[0].endswith("vite.js"):
            if Path({str(bindir / 'FAIL')!r}).exists():
                print("boom: syntax error in main.jsx"); sys.exit(1)
            out = Path(a[a.index("--outDir") + 1]); out.mkdir(parents=True, exist_ok=True)
            (out / "index.html").write_text("<html>built " + Path("frontend/src/main.jsx").read_text() + "</html>")
            (out / "sw.js").write_text("//sw")
        sys.exit(0)
    """)
    _script(bindir / "npm", f"""
        import sys
        from pathlib import Path
        open({str(calls)!r}, "a").write("npm " + " ".join(sys.argv[1:]) + "\\n")
        Path("node_modules/vite/bin").mkdir(parents=True, exist_ok=True)
    """)
    monkeypatch.setenv("GSONGS_NODE", str(bindir / "node"))
    monkeypatch.setenv("PATH", str(bindir) + os.pathsep + os.environ.get("PATH", ""))
    return bindir


@pytest.fixture()
def cfg(tmp_path):
    c = core.Config({"DATA": str(tmp_path / "data"), "TESTING": True})
    c.ensure_dirs()
    return c


def test_source_hash_follows_the_sources_only(src):
    h = sitebuild.source_hash()
    (src / "frontend" / "node_modules").mkdir()
    (src / "frontend" / "node_modules" / "x.js").write_text("ignored")
    (src / "frontend" / "public" / "icons").mkdir(parents=True)
    (src / "frontend" / "public" / "icons" / "icon-192.png").write_bytes(b"made by the build")
    assert sitebuild.source_hash() == h
    (src / "frontend" / "src" / "main.jsx").write_text("console.log(2)")
    assert sitebuild.source_hash() != h


def test_builds_once_then_only_when_the_sources_change(src, cfg, fake_node):
    assert sitebuild.build_if_needed(cfg) == "built"
    live = sitebuild.live_dist(cfg)
    assert live == cfg.data / "site" / "builds" / sitebuild.source_hash()
    assert "console.log(1)" in (live / "index.html").read_text()
    st = sitebuild.status(cfg)
    assert st["state"] == "ready" and st["up_to_date"] and st["serving"] == "build" and "22.3.0" in st["node"]
    calls = (fake_node / "calls.log").read_text()
    assert calls.count("npm ci") == 1

    assert sitebuild.build_if_needed(cfg) == "up_to_date"        # a restart with no change builds nothing
    (src / "frontend" / "src" / "main.jsx").write_text("console.log(2)")
    assert not sitebuild.status(cfg)["up_to_date"]
    assert sitebuild.build_if_needed(cfg) == "built"
    assert "console.log(2)" in (sitebuild.live_dist(cfg) / "index.html").read_text()
    # packages are installed again only when package-lock.json changes
    assert (fake_node / "calls.log").read_text().count("npm ci") == 1
    (src / "package-lock.json").write_text('{"lockfileVersion": 3, "x": 1}')
    assert sitebuild.build_if_needed(cfg) == "built"
    assert (fake_node / "calls.log").read_text().count("npm ci") == 2
    # only the newest two builds are kept
    assert len([d for d in (cfg.data / "site" / "builds").iterdir() if not d.name.startswith(".")]) == 2


def test_a_failed_build_keeps_the_last_good_one(src, cfg, fake_node):
    assert sitebuild.build_if_needed(cfg) == "built"
    good = sitebuild.live_dist(cfg)
    (src / "frontend" / "src" / "main.jsx").write_text("broken(")
    (fake_node / "FAIL").touch()
    assert sitebuild.build_if_needed(cfg) == "failed"
    assert sitebuild.live_dist(cfg) == good
    st = sitebuild.status(cfg)
    assert st["state"] == "failed" and "vite build failed" in st["error"] and "boom" in st["log"]
    assert not st["up_to_date"]
    # going back to the last good sources shows the site as up to date again
    (src / "frontend" / "src" / "main.jsx").write_text("console.log(1)")
    assert sitebuild.status(cfg)["state"] == "ready" and sitebuild.status(cfg)["error"] is None
    (src / "frontend" / "src" / "main.jsx").write_text("broken(")
    # the same sources are not tried again straight away, but Rebuild (force) does, and a fix builds at once
    assert sitebuild.build_if_needed(cfg) == "waiting"
    (fake_node / "FAIL").unlink()
    assert sitebuild.build_if_needed(cfg, force=True) == "built"
    assert sitebuild.status(cfg)["state"] == "ready"


def test_only_one_process_builds(src, cfg, fake_node):
    fd = sitebuild._lock(cfg)
    try:
        assert sitebuild.build_if_needed(cfg) == "busy"
    finally:
        sitebuild._unlock(fd)
    assert sitebuild.build_if_needed(cfg) == "built"


def test_downloads_node_when_the_server_has_none(src, cfg, fake_node, monkeypatch):
    monkeypatch.delenv("GSONGS_NODE")
    monkeypatch.setenv("PATH", "/nonexistent")
    got = []

    def install(c, report=None):
        d = c.data / "bundled" / "node-test"
        (d / "bin").mkdir(parents=True)
        (d / "lib" / "node_modules" / "npm" / "bin").mkdir(parents=True)
        shutil.copy(fake_node / "node", d / "bin" / "node")
        shutil.copy(fake_node / "npm", d / "lib" / "node_modules" / "npm" / "bin" / "npm-cli.js")
        got.append(d)
        return d
    monkeypatch.setattr(bundled, "install_node", install)
    n = sitebuild.find_node(cfg)
    assert got and "downloaded by Songs" in n["label"] and n["npm"][0] == n["node"]


def test_an_old_server_node_is_not_used(cfg, fake_node, monkeypatch):
    _script(fake_node / "node", 'import sys\nprint("v18.19.0")\n')
    monkeypatch.setattr(bundled, "install_node", lambda c, report=None: (_ for _ in ()).throw(bundled.InstallError("no net")))
    with pytest.raises(bundled.InstallError):
        sitebuild.find_node(cfg)


def test_node_archive_is_checked_and_unpacked_safely(tmp_path, monkeypatch):
    def tgz(entries):
        buf = io.BytesIO()
        with tarfile.open(fileobj=buf, mode="w:gz") as tf:
            for name, data, kind in entries:
                ti = tarfile.TarInfo(name)
                if kind == "sym":
                    ti.type, ti.linkname = tarfile.SYMTYPE, data
                    tf.addfile(ti)
                else:
                    ti.size, ti.mode = len(data), 0o755
                    tf.addfile(ti, io.BytesIO(data))
        return buf.getvalue()

    good = tgz([("node-v1/bin/node", b"#!/bin/sh\necho v24.24.0\n", "file"),
                ("node-v1/lib/node_modules/npm/bin/npm-cli.js", b"//", "file"),
                ("node-v1/bin/npm", "../lib/node_modules/npm/bin/npm-cli.js", "sym")])
    out = tmp_path / "ok"
    out.mkdir()
    bundled._safe_extract(good, out)
    assert (out / "bin" / "node").is_file() and (out / "bin" / "npm").is_symlink()

    for bad in (tgz([("node-v1/../../evil", b"x", "file")]), tgz([("node-v1/bin/x", "/etc/passwd", "sym")])):
        d = tmp_path / f"bad{len(list(tmp_path.iterdir()))}"
        d.mkdir()
        with pytest.raises(bundled.InstallError):
            bundled._safe_extract(bad, d)

    # a download whose checksum differs from the pinned one is refused
    class R:
        status_code = 200
        headers = {"Content-Length": "3"}

        def __enter__(self):
            return self

        def __exit__(self, *a):
            return False

        def iter_content(self, n):
            yield b"abc"
    import requests
    monkeypatch.setattr(requests, "get", lambda *a, **k: R())
    with pytest.raises(bundled.InstallError, match="checksum"):
        bundled._download("https://nodejs.org/x.tar.gz", "0" * 64)


def test_pinned_node_covers_every_processor_songs_supports():
    for arch in ("amd64", "arm64", "armv7"):
        assert arch in bundled.NODE["arch"] and len(bundled.NODE["sha256"][arch]) == 64
        assert int(bundled.NODE["versions"][arch].split(".")[0]) >= sitebuild.MIN_NODE


def test_site_shows_a_getting_ready_page_until_the_first_build(src, tmp_path, monkeypatch):
    from conftest import build_app
    a = build_app(tmp_path / "run")
    try:
        c = a.test_client()
        r = c.get("/")
        assert r.status_code == 200 and b"getting its website ready" in r.data and r.headers["Retry-After"] == "5"
        assert r.headers["Cache-Control"] == "no-store" and r.headers["X-Songs-Site"] == "building"
        h = c.get("/api/health")
        assert h.status_code == 200 and h.get_json()["site"] == "building"
        # a developer's own `npm run build` in the code folder is served when there is no build
        (src / "dist").mkdir()
        (src / "dist" / "index.html").write_text("<html>dev</html>")
        assert b"dev" in c.get("/library").data
        # the server's own build wins once it exists
        gs = a.extensions["gs"]
        b = gs.cfg.data / "site" / "builds" / "abc"
        b.mkdir(parents=True)
        (b / "index.html").write_text("<html>server build</html>")
        (b / "sw.js").write_text("//sw")
        sitebuild._write_json(gs.cfg.data / "site" / "current.json", {"hash": "abc", "at": time.time()})
        assert b"server build" in c.get("/").data
        assert c.get("/sw.js").status_code == 200
    finally:
        a.extensions["gs"].db.close_all()


def test_admin_sees_the_build_and_can_rebuild(src, tmp_path, monkeypatch):
    from conftest import build_app, new_client
    a = build_app(tmp_path / "run")
    gs = a.extensions["gs"]
    gs.cfg.addons = True              # as on a server, where the helpers process builds the site
    try:
        admin = new_client(a, "boss@example.com", role="admin")
        r = admin.get("/api/admin/site")
        assert r.status_code == 200
        d = r.get_json()
        assert d["state"] == "waiting" and d["enabled"] is True and d["up_to_date"] is False
        assert admin.post("/api/admin/site/rebuild").status_code == 200
        assert (gs.cfg.data / "site" / "rebuild").exists()
        user = new_client(a, "fan@example.com")
        assert user.get("/api/admin/site").status_code == 403
    finally:
        gs.db.close_all()


def test_helpers_process_runs_the_site_build(app):
    import addons
    names = [n for n, _ in addons.Addons(app.extensions["gs"])._loops()]
    assert "site" in names
