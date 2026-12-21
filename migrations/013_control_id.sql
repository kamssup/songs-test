-- Raised whenever the position or play/pause is set on purpose (seek, play, skip, pause, resume). Devices echo the
-- value they last saw in their progress reports, so a report sent before a seek or pause and delivered after it can't
-- roll the position back or restart the song. control_at is when it was last raised: reports from older apps that
-- don't send control_id are ignored for a short time after it.
ALTER TABLE playback_state ADD COLUMN control_id INTEGER NOT NULL DEFAULT 0;
ALTER TABLE playback_state ADD COLUMN control_at REAL NOT NULL DEFAULT 0;
