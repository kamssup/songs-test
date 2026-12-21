"""DATABASE_LOC: the database can live outside the data folder (for example /opt/database/songs)."""
import sqlite3

import core
from conftest import build_app


def _close(a):
    a.extensions["gs"].stop.set()
    a.extensions["gs"].db.close_all()


def test_a_folder_holds_gaia_db_and_the_data_folder_keeps_the_rest(tmp_path):
    loc = tmp_path / "database" / "songs"
    a = build_app(tmp_path, DATABASE_LOC=str(loc))
    try:
        assert a.extensions["gs"].cfg.db_path == loc / "gaia.db"
        assert (loc / "gaia.db").exists()
        assert not (tmp_path / "data" / "gaia.db").exists()
        assert (tmp_path / "data" / "library").is_dir()
    finally:
        _close(a)


def test_a_file_path_is_used_as_is(tmp_path):
    f = tmp_path / "db" / "music.sqlite3"
    c = core.Config({"DATA": str(tmp_path / "data"), "DATABASE_LOC": str(f), "TESTING": True})
    assert c.db_path == f


def test_without_it_the_database_stays_in_the_data_folder(tmp_path):
    c = core.Config({"DATA": str(tmp_path / "data"), "TESTING": True})
    assert c.db_path == tmp_path / "data" / "gaia.db"


def test_not_moved_yet_keeps_the_old_database_instead_of_an_empty_one(tmp_path, caplog):
    a = build_app(tmp_path)                       # a library in data/gaia.db
    _close(a)
    loc = tmp_path / "database" / "songs"
    a = build_app(tmp_path, DATABASE_LOC=str(loc))
    try:
        assert a.extensions["gs"].cfg.db_path == tmp_path / "data" / "gaia.db"
        assert not (loc / "gaia.db").exists()
        assert "no database there yet" in caplog.text
    finally:
        _close(a)


def test_once_moved_the_new_place_is_used(tmp_path):
    a = build_app(tmp_path)
    a.extensions["gs"].db.x("INSERT INTO settings(key, value) VALUES ('moved_marker', '\"yes\"')")
    _close(a)
    loc = tmp_path / "database" / "songs"
    loc.mkdir(parents=True)
    src = sqlite3.connect(tmp_path / "data" / "gaia.db")
    dst = sqlite3.connect(loc / "gaia.db")
    src.backup(dst)
    src.close(), dst.close()
    a = build_app(tmp_path, DATABASE_LOC=str(loc))
    try:
        assert a.extensions["gs"].cfg.db_path == loc / "gaia.db"
        assert core.get_setting(a.extensions["gs"].db, "moved_marker") == "yes"
    finally:
        _close(a)


def test_the_environment_is_read_when_serving_but_never_in_tests(tmp_path, monkeypatch):
    loc = tmp_path / "database" / "songs"
    monkeypatch.setenv("DATABASE_LOC", str(loc))
    assert core.Config({"DATA": str(tmp_path / "data")}).db_path == loc / "gaia.db"
    assert core.Config({"DATA": str(tmp_path / "data"), "TESTING": True}).db_path == tmp_path / "data" / "gaia.db"
    monkeypatch.delenv("DATABASE_LOC")
    monkeypatch.setenv("GSONGS_DATABASE_LOC", str(loc))
    assert core.Config({"DATA": str(tmp_path / "data")}).db_path == loc / "gaia.db"
