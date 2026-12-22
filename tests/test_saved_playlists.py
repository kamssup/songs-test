"""Public/private playlists, adding other people's public playlists to your library, and Songs picks (featured)."""
import featured
from conftest import new_client, seed_track


def _seed(app, n=12, genre="Pop", year=2005):
    return [seed_track(app, f"Song {i}", f"Artist {i % 3}", genres=[genre], year=year) for i in range(n)]


def test_save_public_playlist_and_private_again(app, user_client, other_client):
    ids = _seed(app, 3)
    pid = other_client.post("/api/playlists", json={"name": "Road", "track_ids": ids}).get_json()["id"]
    # private: nobody else sees it, opens it or saves it
    assert user_client.get(f"/api/playlists/{pid}").status_code == 404
    assert user_client.post(f"/api/playlists/{pid}/save").status_code == 404
    assert other_client.patch(f"/api/playlists/{pid}", json={"is_public": True}).get_json()["is_public"] is True
    browse = user_client.get("/api/playlists/browse").get_json()
    assert [p["name"] for p in browse["public"]] == ["Road"] and browse["public"][0]["saved"] is False
    r = user_client.post(f"/api/playlists/{pid}/save")
    assert r.status_code == 200 and r.get_json()["saved"] is True and r.get_json()["mine"] is False
    mine = user_client.get("/api/playlists").get_json()
    assert [(p["name"], p["mine"], p["saved"]) for p in mine] == [("Road", False, True)]
    assert mine[0]["owner_name"]
    # saving twice is fine; the owner can't save their own
    assert user_client.post(f"/api/playlists/{pid}/save").status_code == 200
    assert other_client.post(f"/api/playlists/{pid}/save").status_code == 409
    # made private again: it leaves the library (and can't be opened), and comes back when public again
    other_client.patch(f"/api/playlists/{pid}", json={"is_public": False})
    assert user_client.get("/api/playlists").get_json() == []
    assert user_client.get(f"/api/playlists/{pid}").status_code == 404
    other_client.patch(f"/api/playlists/{pid}", json={"is_public": True})
    assert [p["name"] for p in user_client.get("/api/playlists").get_json()] == ["Road"]
    # remove from library: the playlist itself stays
    r = user_client.delete(f"/api/playlists/{pid}/save")
    assert r.status_code == 200 and r.get_json()["saved"] is False
    assert user_client.get("/api/playlists").get_json() == []
    assert other_client.get(f"/api/playlists/{pid}").get_json()["track_count"] == 3
    # someone else's saved copy can't be changed through the library
    user_client.post(f"/api/playlists/{pid}/save")
    assert user_client.patch(f"/api/playlists/{pid}", json={"name": "Mine now"}).status_code == 404
    assert user_client.post(f"/api/playlists/{pid}/tracks", json={"track_ids": ids[:1]}).status_code == 404


def test_featured_picks_made_from_library(app, admin_client, user_client):
    featured.reset_for_tests()
    _seed(app, 10, "Pop", 2005)
    _seed(app, 9, "Lo-Fi Chill", 1995)
    b = user_client.get("/api/playlists/browse").get_json()
    keys = [p["name"] for p in b["featured"]]
    assert keys[0] == "Top Hits" and "Fresh Finds" in keys and "2000s Throwback" in keys and "90s Rewind" in keys
    assert "Chill Vibes" in keys and "Pop Mix" in keys and "Long Drive" in keys
    assert all(p["featured"] and not p["mine"] and p["owner_name"] == "Songs" and p["track_count"] > 0 for p in b["featured"])
    top = next(p for p in b["featured"] if p["name"] == "Top Hits")
    # anyone opens and plays it; nobody but its admin owner changes it
    d = user_client.get(f"/api/playlists/{top['id']}").get_json()
    assert d["is_smart"] and d["can_edit_songs"] is False and len(d["tracks"]) == 19
    assert user_client.patch(f"/api/playlists/{top['id']}", json={"name": "x"}).status_code == 404
    # add to library and remove again
    assert user_client.post(f"/api/playlists/{top['id']}/save").get_json()["saved"] is True
    assert [p["name"] for p in user_client.get("/api/playlists").get_json()] == ["Top Hits"]
    user_client.delete(f"/api/playlists/{top['id']}/save")
    assert user_client.get("/api/playlists").get_json() == []
    # the admin who owns them doesn't get them in their own library, list, export or playlist limit
    assert admin_client.get("/api/playlists").get_json() == []
    # made once, however often it is checked
    featured.ensure(app.extensions["gs"].db, force=True)
    featured.ensure(app.extensions["gs"].db, force=True)
    n = app.extensions["gs"].db.one("SELECT COUNT(*) c FROM playlists WHERE featured IS NOT NULL")["c"]
    assert n == len(b["featured"])


def test_top_hits_follow_everyones_plays_and_likes(app, admin_id, user_client, other_client):
    featured.reset_for_tests()
    ids = _seed(app, 10)
    for _ in range(3):
        other_client.post("/api/history", json={"track_id": ids[7], "ms_played": 30000, "completed": True})
    user_client.post(f"/api/tracks/{ids[4]}/like")
    other_client.post(f"/api/tracks/{ids[4]}/like")
    top = next(p for p in user_client.get("/api/playlists/browse").get_json()["featured"] if p["name"] == "Top Hits")
    titles = [t["id"] for t in user_client.get(f"/api/playlists/{top['id']}").get_json()["tracks"]]
    assert titles[:2] == [ids[4], ids[7]]


def test_no_picks_without_admin_or_songs(app, user_client):
    featured.reset_for_tests()
    assert user_client.get("/api/playlists/browse").get_json() == {"featured": [], "public": []}


def test_search_finds_public_playlists(app, user_client, other_client):
    ids = _seed(app, 2)
    pid = other_client.post("/api/playlists", json={"name": "Sunday Brunch", "track_ids": ids, "is_public": True}).get_json()["id"]
    other_client.post("/api/playlists", json={"name": "Sunday Secret", "track_ids": ids})
    names = [p["name"] for p in user_client.get("/api/search?q=Sunday").get_json()["playlists"]]
    assert names == ["Sunday Brunch"] and pid


def test_home_shows_picks_and_public_playlists(app, admin_id, user_client, other_client):
    featured.reset_for_tests()
    ids = _seed(app, 10)
    other_client.post("/api/playlists", json={"name": "Shared Road", "track_ids": ids[:3], "is_public": True})
    shelves = {s["id"]: s for s in user_client.get("/api/home").get_json()["shelves"]}
    assert shelves["songs_picks"]["kind"] == "playlists" and shelves["songs_picks"]["items"][0]["name"] == "Top Hits"
    assert [p["name"] for p in shelves["public_playlists"]["items"]] == ["Shared Road"]
    # your own public playlists aren't offered back to you
    assert "public_playlists" not in {s["id"] for s in other_client.get("/api/home").get_json()["shelves"]}
