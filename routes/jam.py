"""Jam (listen together) and the waveform seek bar."""
from __future__ import annotations

from flask import Blueprint, g, jsonify

import core
import jam
import waveform
from auth import login_required, is_admin
from core import ApiError, body

bp = Blueprint("jam", __name__)


@bp.get("/api/jam")
@login_required
def current():
    return jsonify(jam.info(core.gs(), g.user["id"]))


@bp.post("/api/jam")
@login_required
def start():
    b = body()
    return jsonify(jam.start(core.gs(), g.user, b.get("device_id")))


@bp.post("/api/jam/join")
@login_required
def join():
    b = body()
    return jsonify(jam.join(core.gs(), g.user, b.get("device_id"), b.get("code")))


@bp.post("/api/jam/leave")
@login_required
def leave():
    return jsonify(jam.leave(core.gs(), g.user["id"]))


@bp.post("/api/jam/control")
@login_required
def control():
    return jsonify(jam.set_control(core.gs(), g.user["id"], body().get("control")))


@bp.get("/api/tracks/<int:tid>/waveform")
@login_required
def track_waveform(tid):
    gs = core.gs()
    if not core.track_visible(gs.db, tid, is_admin()):
        raise ApiError(404, "not_found", "Track not found.")
    bars = waveform.get(gs, tid)
    if not bars:
        raise ApiError(404, "no_waveform", "No waveform for this song (the server needs ffmpeg).")
    resp = jsonify(track_id=tid, bars=bars)
    resp.headers["Cache-Control"] = "private, max-age=604800"
    return resp
