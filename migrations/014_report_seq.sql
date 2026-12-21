-- The newest progress report taken from the playing device: its report session (one per page load or app start) and
-- its number in that session. Heartbeats and reports share the numbering, so one delivered late (a 5 s report after a
-- 15 s one) can't move the position back.
ALTER TABLE playback_state ADD COLUMN report_sid TEXT;
ALTER TABLE playback_state ADD COLUMN report_seq INTEGER NOT NULL DEFAULT 0;
