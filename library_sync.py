"""Live library sync between a listener's devices (website tabs and phones).

After a change that other devices show (a like, a playlist, settings, the profile), the server sends a "library"
event on the realtime stream (/api/realtime) to every device of that listener, so the website and the app update at
once instead of on the next reload. A change to the catalogue itself (songs published, edited or removed by an
admin) goes to every listener.

The event's data is small: {"kind": "likes"|"playlists"|"settings"|"profile"|"catalog", "ts": ...}, plus
"track_id" and "liked" for a like, and "device_id" (the device that made the change, when it said so in the
X-Device-Id header) so that device can skip work it already did.
"""
from __future__ import annotations

import re

from flask import g, request

import core
from core import now

WRITE = {"POST", "PUT", "PATCH", "DELETE"}

# (pattern, kind). The first match wins.
_RULES = [
    (re.compile(r"^/api/(v1/)?tracks/(\d+)/like$"), "likes"),
    (re.compile(r"^/api/(v1/)?playlists(/.*)?$"), "playlists"),
    (re.compile(r"^/api/settings$"), "settings"),
    (re.compile(r"^/api/me(/avatar|/navidrome(/.*)?)?$"), "profile"),
]
# Changes to the catalogue, which every listener sees.
_CATALOG = re.compile(r"^/api/(admin/(tracks|albums|artists|uploads|genres|lyrics)(/.*)?|v1/tracks(/.*)?|uploads/.*|contribute(/.*)?)$")


def event_for(method: str, path: str) -> tuple[str, dict] | None:
    """The kind and extra data of the sync event a successful request makes, or None."""
    if method not in WRITE:
        return None
    for rx, kind in _RULES:
        m = rx.match(path)
        if not m:
            continue
        data: dict = {}
        if kind == "likes":
            data = {"track_id": int(m.group(2)), "liked": method == "POST"}
        return kind, data
    if _CATALOG.match(path):
        return "catalog", {}
    return None


def after_request(resp):
    """Flask after_request hook: publishes the sync event of a successful change."""
    try:
        if resp.status_code >= 400 or not request.path.startswith("/api/"):
            return resp
        ev = event_for(request.method, request.path)
        if not ev:
            return resp
        user = getattr(g, "user", None)
        if not user:
            return resp
        kind, data = ev
        gs = core.gs()
        hub = getattr(gs, "hub", None)
        if hub is None:
            return resp
        payload = {"kind": kind, "ts": now(), **data}
        dev = (request.headers.get("X-Device-Id") or "").strip()[:64]
        if dev:
            payload["device_id"] = dev
        if kind == "catalog":
            hub.broadcast("library", payload)
        else:
            hub.publish(user["id"], "library", payload)
            # a change to a collaborative playlist reaches its owner and everyone who joined it
            for u in set(getattr(g, "sync_users", set())) - {user["id"]}:     # set by the playlist routes
                hub.publish(u, "library", payload)
            m = re.match(r"^/api/(?:v1/)?playlists/(\d+)(/|$)", request.path) if kind == "playlists" and not getattr(g, "sync_users", None) else None
            if m:
                pid = int(m.group(1))
                others = {r["user_id"] for r in gs.db.q("SELECT user_id FROM playlist_members WHERE playlist_id=?", (pid,))}
                own = gs.db.one("SELECT user_id FROM playlists WHERE id=? AND collaborative=1", (pid,))
                if own:
                    others.add(own["user_id"])
                    for u in others - {user["id"]}:
                        hub.publish(u, "library", payload)
    except Exception:   # sync is a convenience: never fail the request for it
        pass
    return resp
