"""Chromecast: links that play one song without a login, and stop working when they should."""
from __future__ import annotations

import pytest

import core
from conftest import find_ffmpeg


def links(c, *ids):
    r = c.post("/api/cast/links", json={"track_ids": list(ids)})
    assert r.status_code == 200, r.get_json()
    return r.get_json()


def test_needs_a_login_and_the_csrf_header(app, client, user_client, seeded):
    tid = seeded.a
    assert client.post("/api/cast/links", json={"track_ids": [tid]}).status_code == 401
    assert user_client.open("/api/cast/links", method="POST", json={"track_ids": [tid]}, csrf=False).status_code == 403
    for bad in ({}, {"track_ids": []}, {"track_ids": "1"}, {"track_ids": list(range(1, 40))}):
        assert user_client.post("/api/cast/links", json=bad).status_code == 422


def test_a_chromecast_plays_the_link_without_a_cookie(app, user_client, seeded):
    tid = seeded.a
    link = links(user_client, tid)["links"][str(tid)]
    assert link["type"] == "audio/mpeg"
    chromecast = app.test_client()
    r = chromecast.get(link["url"], headers={"Range": "bytes=0-99"})
    assert r.status_code == 206 and len(r.data) == 100 and r.headers["Content-Range"].startswith("bytes 0-99/")
    assert r.headers["Access-Control-Allow-Origin"] == "*" and r.mimetype == "audio/mpeg"
    whole = chromecast.get(link["url"])
    assert whole.data == user_client.get(f"/api/tracks/{tid}/stream").data
    # the ordinary route stays closed to it
    assert chromecast.get(f"/api/tracks/{tid}/stream").status_code == 401


def test_a_link_opens_only_its_own_song(app, user_client, seeded):
    tid = seeded.a
    url = links(user_client, tid)["links"][str(tid)]["url"]
    c = app.test_client()
    assert c.get(url.replace(f"/track/{tid}?", f"/track/{seeded.b}?")).status_code == 403
    assert c.get(url.replace("/track/", "/cover/")).status_code == 403
    e = url.split("&e=")[1].split("&")[0]
    assert c.get(url.replace(f"&e={e}", f"&e={int(e) + 9999}")).status_code == 403
    assert c.get(url[:-1] + ("0" if url[-1] != "0" else "1")).status_code == 403
    assert c.get(f"/api/cast/track/{tid}").status_code == 403
    assert c.get(f"/api/cast/track/{tid}?s=x&e=y&k=%C3%A9").status_code == 403


def test_a_link_stops_with_time_and_with_the_session(app, db, user_client, user_id, seeded, monkeypatch):
    import routes.cast as cast
    tid = seeded.a
    c = app.test_client()
    url = links(user_client, tid)["links"][str(tid)]["url"]
    assert c.get(url).status_code == 200
    real = core.now()
    monkeypatch.setattr(cast, "now", lambda: real + cast.CAST_TTL + 5)
    assert c.get(url).status_code == 403
    monkeypatch.undo()
    db.x("UPDATE users SET disabled=1 WHERE id=?", (user_id,))
    assert c.get(url).status_code == 403
    db.x("UPDATE users SET disabled=0 WHERE id=?", (user_id,))
    assert c.get(url).status_code == 200
    assert user_client.post("/api/auth/logout").status_code == 200
    assert c.get(url).status_code == 403


def test_songs_a_listener_cannot_see_get_no_link(app, db, user_client, seeded):
    tid, draft = seeded.a, seeded.draft
    r = links(user_client, tid, draft, 99999)
    assert list(r["links"]) == [str(tid)] and r["refused"] == {str(draft): "missing", "99999": "missing"}
    url = r["links"][str(tid)]["url"]
    db.x("UPDATE tracks SET status='draft' WHERE id=?", (tid,))   # taken down while it is casting
    assert app.test_client().get(url).status_code == 404


def test_a_format_chromecast_cannot_play_is_converted(app, db, user_client, seeded):
    if not find_ffmpeg():
        pytest.skip("needs ffmpeg")
    tid = seeded.a
    # as an Apple Lossless upload would be stored
    db.x("UPDATE track_files SET codec='alac', mime='audio/mp4' WHERE track_id=? AND kind='main'", (tid,))
    r = links(user_client, tid)
    assert r["links"][str(tid)]["type"] in ("audio/ogg", "audio/mp4")
    got = app.test_client().get(r["links"][str(tid)]["url"])
    assert got.status_code == 200 and got.headers["X-Songs-Copy"] != "main"


def test_without_ffmpeg_such_a_song_is_refused(app, db, user_client, seeded):
    tid = seeded.a
    db.x("UPDATE track_files SET codec='alac', mime='audio/mp4' WHERE track_id=? AND kind='main'", (tid,))
    app.extensions["gs"].cfg.ffmpeg = None
    r = links(user_client, tid)
    assert r["links"] == {} and r["refused"] == {str(tid): "format"}


def test_the_page_may_load_googles_cast_script_and_nothing_else_from_there(client):
    csp = client.get("/api/health").headers["Content-Security-Policy"]
    sources = next(p for p in csp.split("; ") if p.startswith("script-src ")).split()[1:]
    assert sources[0] == "'self'" and len(sources) == 4
    for s in sources[1:]:   # whole folders of the Cast script, never all of gstatic.com
        assert s.startswith("www.gstatic.com/") and s.endswith("/") and s.count("/") > 1
