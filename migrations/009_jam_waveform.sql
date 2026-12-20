-- Jam (listen together), waveform seek bars, and realtime events shared between server processes.

-- A Jam: friends hear the same queue at the same moment. One row per open Jam; the queue and the playing position
-- live here so every server process (gunicorn worker) sees the same Jam.
CREATE TABLE IF NOT EXISTS jam_rooms (
  code TEXT PRIMARY KEY,                       -- 6 letters/digits people type or share
  host_user_id INTEGER NOT NULL,
  control TEXT NOT NULL DEFAULT 'host' CHECK (control IN ('host','everyone')),
  queue TEXT NOT NULL DEFAULT '[]',            -- [{qid, track_id, source, by}]
  next_qid INTEGER NOT NULL DEFAULT 1,
  queue_index INTEGER NOT NULL DEFAULT 0,
  position_ms INTEGER NOT NULL DEFAULT 0,
  server_ts REAL NOT NULL,
  is_playing INTEGER NOT NULL DEFAULT 0,
  version INTEGER NOT NULL DEFAULT 1,
  created_at REAL NOT NULL,
  updated_at REAL NOT NULL
);

-- Who is in a Jam. A listener is in at most one Jam at a time.
CREATE TABLE IF NOT EXISTS jam_members (
  user_id INTEGER PRIMARY KEY REFERENCES users(id) ON DELETE CASCADE,
  code TEXT NOT NULL REFERENCES jam_rooms(code) ON DELETE CASCADE,
  joined_at REAL NOT NULL
);
CREATE INDEX IF NOT EXISTS idx_jam_members_code ON jam_members(code, joined_at);

-- Loudness bars for the waveform seek bar, worked out once per song with ffmpeg (no conversion is stored).
CREATE TABLE IF NOT EXISTS track_waveforms (
  track_id INTEGER PRIMARY KEY REFERENCES tracks(id) ON DELETE CASCADE,
  bars TEXT NOT NULL,                          -- JSON list of numbers 0..100
  file_id INTEGER,                             -- the track_files row it was read from; a new file means a new waveform
  created_at REAL NOT NULL
);

-- Realtime events written by one server process for the others, when Songs runs as several processes.
-- Each process reads the new rows every few hundred milliseconds and sends them to its own open streams.
CREATE TABLE IF NOT EXISTS realtime_events (
  id INTEGER PRIMARY KEY AUTOINCREMENT,
  origin TEXT NOT NULL,                        -- the process that wrote it (it already delivered it itself)
  user_id INTEGER,                             -- NULL = every listener
  device_id TEXT,
  event TEXT NOT NULL,
  data TEXT,
  created_at REAL NOT NULL
);
