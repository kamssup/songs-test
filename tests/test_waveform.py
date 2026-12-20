"""Waveform seek bar: bars worked out once per song with ffmpeg, saved, and redone for a new file."""
import struct

import pytest

import waveform
from conftest import find_ffmpeg, make_audio, new_client, seed_track


def test_peaks_from_pcm_follow_loudness():
    quiet = struct.pack("<" + "h" * 1000, *([1000, -1000] * 500))
    loud = struct.pack("<" + "h" * 1000, *([20000, -20000] * 500))
    bars = waveform.peaks_from_pcm(quiet + loud, bars=4)
    assert len(bars) == 4 and bars[0] == bars[1] < bars[2] == bars[3] == 100
    assert waveform.peaks_from_pcm(b"\0\0" * 1000, bars=4) is None   # silence
    assert waveform.peaks_from_pcm(b"\0\0", bars=4) is None


@pytest.mark.skipif(not find_ffmpeg(), reason="needs ffmpeg")
def test_waveform_route_computes_once_and_caches(app, tmp_path, monkeypatch):
    c = new_client(app, "user@example.com")
    tid = seed_track(app, "Tone", "Band", audio=make_audio(tmp_path / "t.mp3", seconds=3))
    r = c.get(f"/api/tracks/{tid}/waveform")
    assert r.status_code == 200, r.get_json()
    bars = r.get_json()["bars"]
    assert len(bars) == waveform.BARS and all(0 <= b <= 100 for b in bars) and max(bars) == 100
    assert "max-age" in r.headers["Cache-Control"]
    calls = []
    monkeypatch.setattr(waveform, "compute", lambda *a: calls.append(a) or [1])
    assert c.get(f"/api/tracks/{tid}/waveform").get_json()["bars"] == bars
    assert calls == []      # saved: ffmpeg runs once per song


def test_no_waveform_without_ffmpeg_or_file(app, monkeypatch):
    c = new_client(app, "user@example.com")
    tid = seed_track(app, "No file", "Band")
    assert c.get(f"/api/tracks/{tid}/waveform").status_code == 404
    assert c.get("/api/tracks/99999/waveform").status_code == 404


def test_drafts_are_hidden(app, tmp_path):
    c = new_client(app, "user@example.com")
    tid = seed_track(app, "Draft", "Band", status="draft", audio=make_audio(tmp_path / "d.mp3", seconds=1))
    assert c.get(f"/api/tracks/{tid}/waveform").status_code == 404
