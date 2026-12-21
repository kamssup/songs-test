"""Job status polling (/api/jobs/<id>).

Listeners could once send songs for review here (/api/contribute*). That was removed in 1.7.4: only admins add
songs now (routes/admin.py and routes/uploads.py). Review of submissions made before then stays in routes/admin.py."""
from __future__ import annotations

from flask import current_app, Blueprint, g, jsonify

import workers
from auth import is_admin, login_required
from core import ApiError, db, jload

bp = Blueprint("contribute", __name__)

@bp.get("/api/jobs/<int:jid>")
@login_required
def job(jid):
    d = db()
    r = d.one("SELECT * FROM upload_jobs WHERE id=?", (jid,))
    if not r or (r["user_id"] != g.user["id"] and not is_admin()):
        raise ApiError(404, "not_found", "Job not found.")
    out = workers.job_out(r, getattr(current_app.extensions["gs"], "jobs", None))
    p = jload(r["payload"], {})
    out["filename"] = p.get("filename")
    sub = d.one("SELECT id,status,note FROM submissions WHERE job_id=?", (jid,))
    if sub:
        out["submission"] = {"id": sub["id"], "status": sub["status"], "note": sub["note"]}
    return jsonify(out)
