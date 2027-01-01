"""Devices, realtime SSE and player commands."""
from __future__ import annotations

import json
import queue
import zlib

from flask import Blueprint, Response, g, jsonify, request

import core
import player_state as ps
from auth import login_required, is_admin
from core import ApiError, body, now

bp = Blueprint("player", __name__)


def _sse(event, data) -> str:
    return f"event: {event}\ndata: {json.dumps(data, separators=(',', ':'))}\n\n"


def _gzip_stream(chunks):
    """The event stream, compressed. Each event is flushed on its own, so it still arrives at once."""
    z = zlib.compressobj(5, zlib.DEFLATED, 31)
    try:
        for c in chunks:
            yield z.compress(c.encode()) + z.flush(zlib.Z_SYNC_FLUSH)
    finally:
        chunks.close()


@bp.post("/api/devices/register")
@login_required
def register():
    b = body()
    gs = core.gs()
    did = ps.register_device(gs, g.user["id"], b.get("id"), b.get("name"), b.get("type"))
    return jsonify(device_id=did)


@bp.post("/api/devices/<did>/heartbeat")
@login_required
def heartbeat(did):
    b = body()
    return jsonify(ps.heartbeat(core.gs(), g.user["id"], did, core.to_int(b.get("position_ms")),
                                b.get("playing") if "playing" in b else None,
                                core.to_int(b.get("track_id")), core.to_int(b.get("qid")),
                                core.to_int(b.get("control_id")), b.get("rs"), core.to_int(b.get("seq"))))


@bp.post("/api/devices/<did>/leave")
@login_required
def leave(did):
    # sent with fetch keepalive from a closing tab (sync.js sayLeaving): no body, the answer is never read
    return jsonify(ps.leave(core.gs(), g.user["id"], did))


@bp.patch("/api/devices/<did>")
@login_required
def rename(did):
    ps.rename_device(core.gs(), g.user["id"], did, body().get("name"))
    return jsonify(ok=True)


@bp.delete("/api/devices/<did>")
@login_required
def delete(did):
    ps.delete_device(core.gs(), g.user["id"], did)
    return jsonify(ok=True)


@bp.get("/api/devices")
@login_required
def devices():
    gs = core.gs()
    return jsonify(ps.devices_out(gs, g.user["id"], ps.load(gs, g.user["id"]), now()))


@bp.get("/api/player/state")
@login_required
def state():
    return jsonify(ps.get_state(core.gs(), g.user["id"], is_admin()))


@bp.post("/api/player/command")
@login_required
def command():
    b = body()
    cmd = b.get("cmd")
    if not isinstance(cmd, str):
        raise ApiError(422, "bad_command", "cmd required.")
    args = {k: v for k, v in b.items() if k not in ("cmd", "device_id")}
    return jsonify(ps.command(core.gs(), g.user, b.get("device_id"), cmd, args))


@bp.get("/api/realtime")
@login_required
def realtime():
    gs = core.gs()
    uid, admin = g.user["id"], is_admin()
    did = request.args.get("device_id")
    dev = gs.db.one("SELECT id FROM devices WHERE id=? AND user_id=?", (did, uid)) if did else None
    if not dev:
        raise ApiError(404, "unknown_device", "Register the device first (POST /api/devices/register).")
    gs.db.x("UPDATE devices SET last_seen=? WHERE id=?", (now(), did))
    sub = gs.hub.subscribe(uid, did)
    st = ps.get_state(gs, uid, admin)
    devs = st["devices"]

    def gen():
        try:
            yield "retry: 3000\n\n"
            yield _sse("state", st)
            yield _sse("devices", devs)
            while not sub.closed:
                try:
                    ev, data = sub.q.get(timeout=10)
                except queue.Empty:
                    yield _sse("ping", {"ts": now()})
                    continue
                yield _sse(ev, data)
        finally:
            gs.hub.unsubscribe(sub)

    headers = {"Cache-Control": "no-cache, no-transform", "X-Accel-Buffering": "no", "Vary": "Accept-Encoding"}
    if "gzip" in request.accept_encodings:
        return Response(_gzip_stream(gen()), mimetype="text/event-stream", headers={**headers, "Content-Encoding": "gzip"})
    return Response(gen(), mimetype="text/event-stream", headers=headers)
