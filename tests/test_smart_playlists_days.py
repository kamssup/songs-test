"""Smart playlist day rules follow their operator: "lte 30" = in the last 30 days, "gt 30" = longer ago."""
import time

from routes.playlists import smart_track_ids


def _track(db, title, published_at):
    return db.x("INSERT INTO tracks(title,status,published_at,created_at,updated_at) VALUES (?,'published',?,?,?)",
                (title, published_at, published_at, published_at)).lastrowid


def test_added_days_follows_the_operator(app, db):
    t = time.time()
    new, old = _track(db, "new", t - 2 * 86400), _track(db, "old", t - 90 * 86400)

    def ids(op, value):
        rules = {"match": "all", "conditions": [{"field": "added_days", "op": op, "value": value}], "sort": "recent", "limit": 100}
        return set(smart_track_ids(db, 1, rules, admin=True)) & {new, old}
    assert ids("lte", 30) == {new}
    assert ids("lt", 30) == {new}
    assert ids("gt", 30) == {old}
    assert ids("gte", 30) == {old}
    assert ids("between", [60, 120]) == {old}
    assert ids("between", [120, 60]) == {old}


def test_last_played_days_counts_never_played_as_long_ago(app, db, user_id):
    t = time.time()
    a, b, never = _track(db, "a", t), _track(db, "b", t), _track(db, "never", t)
    db.x("INSERT INTO play_history(user_id,track_id,ts) VALUES (?,?,?)", (user_id, a, t - 86400))
    db.x("INSERT INTO play_history(user_id,track_id,ts) VALUES (?,?,?)", (user_id, b, t - 60 * 86400))

    def ids(op, value):
        rules = {"match": "all", "conditions": [{"field": "last_played_days", "op": op, "value": value}], "sort": "recent", "limit": 100}
        return set(smart_track_ids(db, user_id, rules, admin=True)) & {a, b, never}
    assert ids("lte", 7) == {a}
    assert ids("gt", 30) == {b, never}
