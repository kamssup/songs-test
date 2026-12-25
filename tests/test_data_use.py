"""Mobile data: what a phone downloads while it plays (Songs 1.7.16)."""
from conftest import new_client, seed_track


def _setup(app, n=300):
    c = new_client(app, "data@example.com")
    ids = [seed_track(app, f"A Fairly Typical Song Title {i}", f"Some Artist {i % 40}", album=f"An Album Name {i % 60}",
                      duration_ms=210_000) for i in range(n)]
    dev = c.post("/api/devices/register", json={"id": "dataPhone0001", "name": "Phone", "type": "phone"}).get_json()["device_id"]
    s = c.post("/api/player/command", json={"device_id": dev, "cmd": "play", "track_ids": ids, "index": 0,
                                             "target_device_id": dev}).get_json()
    return c, dev, ids, s


def _report(c, dev, tid, pos, **extra):
    return c.post("/api/player/command", json={"device_id": dev, "cmd": "report", "position_ms": pos, "is_playing": True,
                                               "track_id": tid, **extra})


def test_a_routine_report_from_a_device_that_has_the_state_gets_a_short_answer(app):
    c, dev, ids, s = _setup(app)
    r = _report(c, dev, ids[0], s["position_ms"] + 50, known_version=s["version"])
    j = r.get_json()
    assert j["unchanged"] is True and j["version"] == s["version"] and "queue" not in j
    assert len(r.get_data()) < 400                     # was about 144 KB with this 300-song queue
    # without known_version (older apps and websites) the answer is the whole state, as before
    full = _report(c, dev, ids[0], s["position_ms"] + 60)
    assert len(full.get_json()["queue"]) == 300 and len(full.get_data()) > 100_000


def test_a_device_with_an_older_state_still_gets_the_whole_state(app):
    c, dev, ids, s = _setup(app, 20)
    j = _report(c, dev, ids[0], s["position_ms"] + 50, known_version=s["version"] - 1).get_json()
    assert len(j["queue"]) == 20 and "unchanged" not in j


def test_a_report_that_changes_the_state_answers_with_the_whole_state(app):
    c, dev, ids, s = _setup(app, 20)
    j = _report(c, dev, ids[0], s["position_ms"] + 120_000, known_version=s["version"]).get_json()   # far from the server's
    assert len(j["queue"]) == 20 and j["version"] > s["version"]
    # a song that ended always gets the whole state back, even when nothing changed
    j2 = _report(c, dev, ids[5], 1000, known_version=j["version"], ended=True).get_json()
    assert "queue" in j2
