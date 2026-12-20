-- Streaming copies (small Opus files made in the background) and a seek counter for the player.
CREATE TABLE IF NOT EXISTS stream_queue (
    track_id INTEGER PRIMARY KEY REFERENCES tracks(id) ON DELETE CASCADE,
    wanted_at REAL NOT NULL,
    failed_at REAL,
    error TEXT
);
-- Raised only when the position is set on purpose (seek, play, skip, moving playback), never by a device's progress
-- report, so the playing device can tell a real seek from the server's estimate of where it is.
ALTER TABLE playback_state ADD COLUMN seek_id INTEGER NOT NULL DEFAULT 0;
