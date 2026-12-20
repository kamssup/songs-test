"""Fixes for findings from the outside reviews of 1.6.1: playback, playlists, uploads, downloads, sign-in (the Navidrome and Downtify ones are in test_review_fixes.py)."""
import player_state as ps
from conftest import add_user, new_client, seed_track
from test_player import cmd, reg, state, world, clock  # noqa: F401  (fixtures)


def test_keep_with_index_keeps_the_picked_occurrence():
    keep = lambda x: x != "x"
    assert ps.keep_with_index(["x", "A", "B"], keep, 1) == (["A", "B"], 0, False)
    assert ps.keep_with_index(["A", "B", "A", "C"], keep, 2) == (["A", "B", "A", "C"], 2, False)
    assert ps.keep_with_index(["A", "x", "B"], keep, 1) == (["A", "B"], 1, True)      # picked one gone: the next
    assert ps.keep_with_index(["A", "x"], keep, 1) == (["A"], 0, True)               # nothing after it: the last
    assert ps.keep_with_index(["x"], keep, 0) == ([], 0, True)


def test_a_hidden_song_before_the_pick_doesnt_change_the_song(world, app):
    app, c, uid, ids = world
    draft = seed_track(app, "Draft", "Band", status="pending")
    a = reg(c, "A")
    st = cmd(c, a, "play", track_ids=[draft, ids[1], ids[2]], index=1, position_ms=30_000)
    assert st["track"]["id"] == ids[1] and st["position_ms"] >= 30_000
    # the picked song itself can't play: the next one starts, from the beginning
    st = cmd(c, a, "play", track_ids=[ids[0], draft, ids[2]], index=1, position_ms=30_000)
    assert st["track"]["id"] == ids[2] and st["position_ms"] < 1000


def test_import_keeps_same_titled_songs_apart(app):
    add_user(app, "imp@example.com")
    c = new_client(app, "imp@example.com")
    studio = seed_track(app, "Echo", "Band", "Studio", duration_ms=200_000)
    live = seed_track(app, "Echo", "Band", "Live", duration_ms=260_000)
    other = seed_track(app, "Echo", "Other Band", "X", duration_ms=200_000)
    r = c.post("/api/playlists", json={"name": "Mix"})
    pid = r.get_json().get("id") or r.get_json()["playlist"]["id"]
    for t in (studio, live, other):
        assert c.post(f"/api/playlists/{pid}/tracks", json={"track_ids": [t]}).status_code in (200, 201)
    data = c.get("/api/me/export").get_json()
    refs = data["playlists"][0]["tracks"]
    assert [x["id"] for x in refs] == [studio, live, other]
    # ids gone (another server): album and length still tell them apart
    for x in refs:
        x["id"] = 999999
    data["playlists"][0]["name"] = "Mix again"
    res = c.post("/api/me/import", json=data).get_json()
    assert res["playlist_tracks"] == 3
    pls = c.get("/api/playlists").get_json()
    items = pls.get("items", pls) if isinstance(pls, dict) else pls
    new_id = next(p["id"] for p in items if p["name"] == "Mix again")
    got = [t["id"] for t in c.get(f"/api/playlists/{new_id}").get_json()["tracks"]]
    assert got == [studio, live, other]


def test_a_stale_upload_retry_cant_roll_progress_back(app, monkeypatch):
    """Two requests for the same chunk read the same offset before either writes: the second gets 409 and the
    file and progress keep the first one's bytes."""
    import threading
    from routes import uploads
    add_user(app, "up@example.com", role="admin")
    c = new_client(app, "up@example.com")
    r = c.post("/api/uploads", json={"filename": "a.mp3", "size": 8})
    up = r.get_json()["upload_id"]
    real_row = uploads.row
    gate = threading.Barrier(2)

    def slow_row(d, u):
        out = real_row(d, u)
        if threading.current_thread().name.startswith("w"):
            try:
                gate.wait(timeout=2)       # both read received=0 before either writes
            except threading.BrokenBarrierError:
                pass
        return out
    monkeypatch.setattr(uploads, "row", slow_row)
    codes = {}

    def put(name, data):
        cl = new_client(app, "up@example.com")
        codes[name] = cl.put(f"/api/uploads/{up}?offset=0", data=data, headers={"Content-Type": "application/octet-stream"}).status_code
    a = threading.Thread(target=put, args=("big", b"12345678"), name="w1")
    b = threading.Thread(target=put, args=("small", b"abcd"), name="w2")
    a.start(); b.start(); a.join(); b.join()
    monkeypatch.setattr(uploads, "row", real_row)
    assert sorted(codes.values()) == [200, 409]
    st = c.get(f"/api/uploads/{up}").get_json()
    assert st["received"] == (8 if codes["big"] == 200 else 4)


def test_m3u_export_of_a_tamil_playlist_has_a_latin1_header(app):
    add_user(app, "tm@example.com")
    c = new_client(app, "tm@example.com")
    r = c.post("/api/playlists", json={"name": "தமிழ்"})
    pid = r.get_json().get("id") or r.get_json()["playlist"]["id"]
    r = c.get(f"/api/playlists/{pid}/export.m3u")
    assert r.status_code == 200
    cd = r.headers["Content-Disposition"]
    cd.encode("latin-1")                      # Waitress refuses anything else
    assert 'filename="playlist.m3u"' in cd and "filename*=UTF-8''%E0%AE" in cd
    r = c.post("/api/playlists", json={"name": "Road trip"})
    pid = r.get_json().get("id") or r.get_json()["playlist"]["id"]
    assert 'filename="Road trip.m3u"' in c.get(f"/api/playlists/{pid}/export.m3u").headers["Content-Disposition"]


def test_tracks_by_ids_in_one_request(app):
    add_user(app, "ids@example.com")
    c = new_client(app, "ids@example.com")
    a, b = seed_track(app, "One", "Band"), seed_track(app, "Two", "Band")
    hidden = seed_track(app, "Draft", "Band", status="pending")
    r = c.get(f"/api/tracks?ids={a},{b},{hidden},x&limit=500").get_json()
    assert sorted(t["id"] for t in r["items"]) == sorted([a, b]) and r["total"] == 2
    assert c.get("/api/tracks?ids=,").get_json()["total"] == 0


def test_zip_streams_and_unzips(app, audio_file):
    import io, zipfile
    add_user(app, "zip@example.com", role="admin")
    c = new_client(app, "zip@example.com")
    t1, t2 = seed_track(app, "Uno", "Band", "Al", audio=audio_file), seed_track(app, "Dos", "Band", "Al", audio=audio_file)
    r = c.post("/api/playlists", json={"name": "தமிழ் mix", "track_ids": [t1, t2]})
    pid = r.get_json()["id"]
    r = c.get(f"/api/playlists/{pid}/download.zip")
    assert r.status_code == 200 and r.is_streamed and "Content-Length" not in r.headers
    r.headers["Content-Disposition"].encode("latin-1")
    z = zipfile.ZipFile(io.BytesIO(r.get_data()))
    assert len(z.namelist()) == 2 and z.testzip() is None


def test_smart_duration_ranges_are_in_seconds(app):
    add_user(app, "sm@example.com")
    c = new_client(app, "sm@example.com")
    for i in range(3):
        seed_track(app, f"Short {i}", "Band", duration_ms=2000)
    rules = {"match": "all", "conditions": [{"field": "duration", "op": "between", "value": [1, 3]}], "limit": 50, "sort": "title"}
    r = c.post("/api/playlists", json={"name": "Shorts", "rules": rules})
    pid = r.get_json()["id"]
    assert len(c.get(f"/api/playlists/{pid}").get_json()["tracks"]) == 3


def test_a_playlist_cant_end_up_smart_and_collaborative(app):
    add_user(app, "sc@example.com")
    c = new_client(app, "sc@example.com")
    pid = c.post("/api/playlists", json={"name": "P"}).get_json()["id"]
    rules = {"match": "all", "conditions": [{"field": "duration", "op": "gt", "value": 1}], "limit": 50, "sort": "title"}
    assert c.patch(f"/api/playlists/{pid}", json={"collaborative": True, "rules": rules}).status_code == 409
    assert c.patch(f"/api/playlists/{pid}", json={"collaborative": True}).status_code == 200
    assert c.patch(f"/api/playlists/{pid}", json={"rules": rules}).status_code == 409


def test_every_way_of_making_a_playlist_keeps_the_limit(app, monkeypatch):
    from routes import playlists
    add_user(app, "lim@example.com")
    c = new_client(app, "lim@example.com")
    pid = c.post("/api/playlists", json={"name": "One"}).get_json()["id"]
    monkeypatch.setattr(playlists, "MAX_PLAYLISTS", 1)
    assert c.post("/api/playlists", json={"name": "Two"}).status_code == 409
    assert c.post(f"/api/playlists/{pid}/duplicate").status_code == 409
    assert c.post("/api/playlists/import-m3u?name=X", data=b"#EXTM3U\n#EXTINF:2,Band - Song\n/x.mp3\n", headers={"Content-Type": "audio/x-mpegurl"}).status_code == 409


def test_collaborators_hear_about_join_disable_and_delete(app, monkeypatch):
    gs = app.extensions["gs"]
    owner_id = add_user(app, "own@example.com")
    member_id = add_user(app, "mem@example.com")
    own, mem = new_client(app, "own@example.com"), new_client(app, "mem@example.com")
    pid = own.post("/api/playlists", json={"name": "Together"}).get_json()["id"]
    code = own.patch(f"/api/playlists/{pid}", json={"collaborative": True}).get_json()["invite_code"]
    heard = []
    monkeypatch.setattr(gs.hub, "publish", lambda uid, ev, data: heard.append(uid) if ev == "library" else None)
    assert mem.post("/api/playlists/join", json={"code": code}).status_code == 200
    assert owner_id in heard and member_id in heard
    heard.clear()
    own.patch(f"/api/playlists/{pid}", json={"collaborative": False})
    assert member_id in heard
    own.patch(f"/api/playlists/{pid}", json={"collaborative": True})
    mem.post("/api/playlists/join", json={"code": own.get(f"/api/playlists/{pid}").get_json()["invite_code"]})
    heard.clear()
    own.delete(f"/api/playlists/{pid}")
    assert member_id in heard and owner_id in heard
