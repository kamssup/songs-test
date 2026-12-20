"""Songs 1.6 server parts: Wrapped stays locked until an admin opens a year, one version for everything, song radio,
and covers that browsers and the app keep."""
from __future__ import annotations

import datetime

import core


def _year():
    return datetime.datetime.now(datetime.timezone.utc).year


def test_wrapped_is_locked_until_an_admin_opens_the_year(app, seeded, user_client, admin_client):
    user_client.post("/api/history", json={"track_id": seeded.a, "ms_played": 60000})
    r = user_client.get("/api/wrapped")
    assert r.status_code == 403 and r.get_json()["error"] == "wrapped_locked"
    assert user_client.get("/api/auth/config").get_json()["wrapped_years"] == []
    # an admin can look first, but only by asking for a preview; a listener's preview ask changes nothing
    assert admin_client.get("/api/wrapped").status_code == 403
    assert admin_client.get("/api/wrapped?preview=1").status_code == 200
    assert user_client.get("/api/wrapped?preview=1").status_code == 403

    r = admin_client.put("/api/admin/settings", json={"wrapped_years": [_year()]})
    assert r.status_code == 200 and r.get_json()["wrapped_years"] == [_year()]
    assert user_client.get("/api/auth/config").get_json()["wrapped_years"] == [_year()]
    w = user_client.get("/api/wrapped").get_json()
    assert w["year"] == _year() and w["plays"] == 1 and w["years"] == [_year()]
    assert user_client.get(f"/api/wrapped?year={_year() - 1}").status_code == 403

    # locked again
    admin_client.put("/api/admin/settings", json={"wrapped_years": []})
    assert user_client.get("/api/wrapped").status_code == 403
    assert admin_client.put("/api/admin/settings", json={"wrapped_years": ["2026"]}).status_code == 422
    assert admin_client.put("/api/admin/settings", json={"wrapped_years": [1900]}).status_code == 422


def test_one_version_everywhere(app, client, admin_client):
    v = client.get("/api/version").get_json()
    assert v["version"] == core.VERSION == core.RELEASE["version"]
    assert v["whats_new"] and v["date"]
    assert client.get("/api/health").get_json()["version"] == core.VERSION
    assert admin_client.get("/api/admin/dashboard").get_json()["version"] == core.VERSION
    import json
    pkg = json.loads((core.ROOT / "package.json").read_text())
    assert pkg["version"] == core.VERSION


def test_song_radio_starts_with_the_song_then_similar_ones(app, seeded, user_client):
    r = user_client.get(f"/api/tracks/{seeded.a}/radio")
    assert r.status_code == 200
    d = r.get_json()
    ids = [t["id"] for t in d["items"]]
    assert ids[0] == seeded.a and d["name"].endswith("radio")
    assert ids[1] == seeded.b                      # same artist, album, genre and decade
    assert seeded.draft not in ids and seeded.trashed not in ids and len(ids) == len(set(ids))
    assert user_client.get(f"/api/tracks/{seeded.draft}/radio").status_code == 404


def test_covers_are_kept_for_good(app, seeded, user_client):
    d = app.extensions["gs"].db
    t = user_client.get(f"/api/tracks/{seeded.a}").get_json()
    if not t.get("cover_id"):
        import pytest
        pytest.skip("the test library has no cover art")
    r = user_client.get(f"/api/covers/{t['cover_id']}?size=300")
    assert r.status_code == 200 and "immutable" in r.headers["Cache-Control"]
