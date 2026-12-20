"""Recheck songs: find songs that are in the library more than once and keep one copy."""
from __future__ import annotations

import json
import time

import core
import dedupe


def song(db, title, artists, dur=200000, status="published", **kw):
    t = time.time()
    cols = {"title": title, "status": status, "duration_ms": dur, "created_at": t, "updated_at": t, **kw}
    tid = db.x(f"INSERT INTO tracks({','.join(cols)}) VALUES ({','.join('?' * len(cols))})", tuple(cols.values())).lastrowid
    core.set_track_artists(db, tid, artists)
    return tid


def test_finds_copies_and_keeps_the_best(app, db):
    a = song(db, 'Yaarai Nambi - From "Bama Vijayam"', ["T. M. Soundararajan"], bitrate=128000)
    b = song(db, "Yaarai Nambi", ["T. M. Soundararajan", "P. Susheela"], dur=201500, bitrate=320000)
    c = song(db, "Yaarai Nambi", ["T. M. Soundararajan"], dur=260000)                 # another recording
    d = song(db, "Yaarai Nambi", ["Someone Else"])                                       # another artist
    e = song(db, "Different", ["X"], file_hash="h1")
    f = song(db, "Different (copy)", ["Y"], file_hash="h1", status="draft")
    g = song(db, "Kalyaana Maalai", ["SPB"], isrc="INA1")
    h = song(db, "Kalyana Malai", ["Other"], isrc="ina1", dur=300000)
    groups = {gr["keep"]: gr for gr in dedupe.find_groups(db)}
    assert set(groups) == {b, e, g}
    assert groups[b]["remove"] == [a] and groups[e]["remove"] == [f] and groups[g]["remove"] == [h]
    assert groups[b]["songs"][0]["keep"] and groups[b]["songs"][1]["reason"] == "same title and artist"
    assert groups[e]["songs"][1]["reason"] == "same file" and groups[g]["songs"][1]["reason"] == "same ISRC"
    assert c not in groups and d not in groups


def test_likes_playlists_plays_and_queue_move_to_the_kept_copy(app, admin_client, admin_id, user_id, db):
    keep = song(db, "Thendral Vandhu", ["Ilaiyaraaja", "S. Janaki"], bitrate=320000)
    gone = song(db, "Thendral Vanthu", ["S. Janaki"], bitrate=128000, cover_id=None, year=1985,
                lyrics_lrc="[00:01.00]la", isrc="INX9")
    t = time.time()
    db.x("INSERT INTO likes(user_id,track_id,ts) VALUES (?,?,?)", (user_id, gone, t))
    db.x("INSERT INTO likes(user_id,track_id,ts) VALUES (?,?,?)", (admin_id, gone, t))
    db.x("INSERT INTO likes(user_id,track_id,ts) VALUES (?,?,?)", (admin_id, keep, t))
    pl = db.x("INSERT INTO playlists(user_id,name,created_at,updated_at) VALUES (?,?,?,?)", (user_id, "Mix", t, t)).lastrowid
    db.x("INSERT INTO playlist_tracks(playlist_id,track_id,position,added_at) VALUES (?,?,1,?)", (pl, keep, t))
    db.x("INSERT INTO playlist_tracks(playlist_id,track_id,position,added_at) VALUES (?,?,2,?)", (pl, gone, t))
    pl2 = db.x("INSERT INTO playlists(user_id,name,created_at,updated_at) VALUES (?,?,?,?)", (user_id, "Old", t, t)).lastrowid
    db.x("INSERT INTO playlist_tracks(playlist_id,track_id,position,added_at) VALUES (?,?,1,?)", (pl2, gone, t))
    db.x("INSERT INTO play_history(user_id,track_id,ms_played,ts) VALUES (?,?,?,?)", (user_id, gone, 1000, t))
    db.x("INSERT INTO queue_state(user_id,items,next_qid) VALUES (?,?,3)",
         (user_id, json.dumps([{"qid": 1, "track_id": gone, "source": "queue"}, {"qid": 2, "track_id": keep, "source": "queue"}])))

    r = admin_client.get("/api/admin/recheck").get_json()
    assert r["total_groups"] == 1 and r["total_remove"] == 1 and r["groups"][0]["keep"] == keep
    r = admin_client.post("/api/admin/recheck", json={"groups": [{"keep": keep, "remove": [gone]}]}).get_json()
    assert r == {"removed": 1, "skipped": 0}

    assert db.one("SELECT deleted_at FROM tracks WHERE id=?", (gone,))["deleted_at"]
    assert {r["user_id"] for r in db.q("SELECT user_id FROM likes WHERE track_id=?", (keep,))} == {user_id, admin_id}
    assert not db.q("SELECT 1 FROM likes WHERE track_id=?", (gone,))
    assert [r["track_id"] for r in db.q("SELECT track_id FROM playlist_tracks WHERE playlist_id=? ORDER BY position", (pl,))] == [keep]
    assert [r["track_id"] for r in db.q("SELECT track_id FROM playlist_tracks WHERE playlist_id=?", (pl2,))] == [keep]
    assert db.one("SELECT track_id FROM play_history")["track_id"] == keep
    q = json.loads(db.one("SELECT items FROM queue_state WHERE user_id=?", (user_id,))["items"])
    assert [i["track_id"] for i in q] == [keep, keep]
    k = db.one("SELECT * FROM tracks WHERE id=?", (keep,))
    assert k["year"] == 1985 and k["isrc"] == "INX9" and k["has_lyrics"] == 1      # details only the copy had
    assert db.one("SELECT action FROM audit_log WHERE action='track.duplicate_removed'")
    assert admin_client.get("/api/admin/recheck").get_json()["total_groups"] == 0


def test_only_what_the_fresh_check_still_finds_is_removed(app, admin_client, admin_id, db):
    a = song(db, "Same", ["A"], file_hash="x")
    b = song(db, "Same", ["A"], file_hash="x", status="draft")
    other = song(db, "Not a copy", ["Z"])
    r = admin_client.post("/api/admin/recheck", json={"groups": [{"keep": a, "remove": [b, other]}]}).get_json()
    assert r == {"removed": 1, "skipped": 1}
    assert db.one("SELECT deleted_at FROM tracks WHERE id=?", (other,))["deleted_at"] is None
    assert admin_client.post("/api/admin/recheck", json={"groups": []}).status_code == 422


def test_admin_only(app, user_client):
    assert user_client.get("/api/admin/recheck").status_code == 403
    assert user_client.post("/api/admin/recheck", json={"groups": [{"keep": 1, "remove": [2]}]}).status_code == 403
