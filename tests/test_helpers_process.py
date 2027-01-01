"""Navidrome and Downtify run under one helpers process, so a gunicorn worker that ends never stops them."""
from __future__ import annotations

import json
import os
import subprocess
import sys
import time

import addons
import bundled


def test_a_web_process_starts_the_helpers_process_only_when_none_runs(app, monkeypatch):
    gs = app.extensions["gs"]
    started = []

    class P:
        pid = 4242

        def wait(self):
            return 0
    monkeypatch.setattr(subprocess, "Popen", lambda argv, **kw: started.append((argv, kw)) or P())
    web = addons.Addons(gs)
    assert web._lock_free()
    web._spawn_helpers()
    argv, kw = started[0]
    assert argv[1:3] == ["-m", "helpers_main"] and kw["start_new_session"] is True
    assert json.loads(argv[argv.index("--config") + 1])["DATA"] == str(gs.cfg.data)
    web._spawn_helpers()
    assert len(started) == 1                       # not again straight away
    holder = addons.Addons(gs)
    assert holder._take_lock()                     # a helpers process is running
    assert not web._lock_free()
    os.close(holder._lock_fd)


def test_only_one_helpers_process_runs_and_it_stops_with_songs(app, monkeypatch):
    gs = app.extensions["gs"]
    first = addons.Addons(gs)
    assert first._take_lock()
    second = addons.Addons(gs)
    assert second.run_helpers() == 1              # another one runs
    os.close(first._lock_fd)
    h = addons.Addons(gs)
    for name in ("_nd_loop", "_dt_loop"):
        monkeypatch.setattr(h, name, lambda: None)
    gone = subprocess.Popen([sys.executable, "-c", "pass"])
    gone.wait()                                    # the process it watches has ended
    t0 = time.time()
    assert h.run_helpers(gone.pid) == 0 and time.time() - t0 < 10
    st = json.loads((bundled.root(gs.cfg) / "status.json").read_text())
    assert st["running"] is False and st["pid"] == os.getpid()


def test_every_web_process_shows_the_helpers_state(app):
    gs = app.extensions["gs"]
    h = addons.Addons(gs)
    h.dt.state, h.dt.detail, h.dt.progress = "installing", "Installing Downtify 3.16.1", 0.4
    h.last_sync = 123.0
    h.write_status()
    web = addons.Addons(gs)
    # Nothing answers: without this the probes reach whatever Navidrome or Downtify runs on this machine's default ports
    # (a live Songs on the same server), and the helpers look "running" after they stopped.
    web.nd_client.alive = lambda: False
    web.dt_client.health = lambda: None
    web._follow()
    assert web.dt.state == "installing" and web.dt.progress == 0.4 and web.dt.detail.startswith("Installing")
    assert web.last_sync == 123.0
    h.stop_flag.set()
    h.write_status()                               # the helpers process stopped
    web._follow()
    assert web.dt.state == "starting"


def test_asks_from_web_processes_reach_the_helpers_process(app):
    gs = app.extensions["gs"]
    web, h = addons.Addons(gs), addons.Addons(gs)
    web.request("navidrome-sync")
    web.request("downtify-restart")
    seen = []
    h._do = seen.append
    h._take_requests("")
    assert sorted(seen) == ["downtify-restart", "navidrome-sync"]
    h._take_requests("")
    assert len(seen) == 2


def test_a_job_another_worker_is_running_is_left_alone_at_start(app, db):
    gs = app.extensions["gs"]
    t = time.time()
    live = db.x("INSERT INTO upload_jobs(kind,state,payload,created_at,updated_at,heartbeat_at) VALUES "
                "('lookup','running','{}',?,?,?)", (t, t, t)).lastrowid
    dead = db.x("INSERT INTO upload_jobs(kind,state,payload,created_at,updated_at,heartbeat_at) VALUES "
                "('lookup','running','{}',?,?,?)", (t - 3600, t - 3600, t - 3600)).lastrowid
    gs.jobs.recover_stalled(force=True)
    assert db.one("SELECT state FROM upload_jobs WHERE id=?", (live,))["state"] == "running"
    assert db.one("SELECT state FROM upload_jobs WHERE id=?", (dead,))["state"] == "queued"
