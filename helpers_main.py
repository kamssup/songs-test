"""The Songs helpers process: runs Navidrome and Downtify for every Songs web process.

A Songs web process starts it (see addons.py); you never need to start it by hand. It stops with the Songs server.

    python -m helpers_main --watch <pid> [--config '{"DATA": "/path"}']
"""
from __future__ import annotations

import argparse
import json
import logging
import signal
import sys


def main(argv=None) -> int:
    ap = argparse.ArgumentParser(description=__doc__)
    ap.add_argument("--watch", type=int, default=0, help="stop when this process ends")
    ap.add_argument("--config", default="{}", help="Songs settings as JSON (the web process's overrides)")
    a = ap.parse_args(argv)

    import core
    import player_state
    import workers
    import addons

    cfg = core.Config({**json.loads(a.config or "{}"), "TESTING": False})
    cfg.ensure_dirs()
    logging.basicConfig(level=logging.INFO, format="%(asctime)s %(levelname)s %(name)s: %(message)s")
    gs = core.GS(cfg)
    core.migrate(gs.db)
    gs.hub = player_state.Hub()
    gs.jobs = workers.JobQueue(gs, 0)        # it only queues new songs; the web processes do the work
    ad = addons.Addons(gs)
    gs.addons = ad

    def stop(*_):
        ad.stop_flag.set()
    signal.signal(signal.SIGTERM, stop)
    signal.signal(signal.SIGINT, stop)
    signal.signal(signal.SIGHUP, signal.SIG_IGN)     # a closed terminal is no reason to stop downloads
    return ad.run_helpers(a.watch or None)


if __name__ == "__main__":
    sys.exit(main())
