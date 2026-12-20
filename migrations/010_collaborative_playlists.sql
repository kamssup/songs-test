-- Collaborative playlists: the owner shares an invite link, and people who join can add, remove and reorder songs.
ALTER TABLE playlists ADD COLUMN collaborative INTEGER NOT NULL DEFAULT 0;
ALTER TABLE playlists ADD COLUMN invite_code TEXT;
CREATE UNIQUE INDEX IF NOT EXISTS idx_playlists_invite ON playlists(invite_code) WHERE invite_code IS NOT NULL;

CREATE TABLE IF NOT EXISTS playlist_members (
  playlist_id INTEGER NOT NULL REFERENCES playlists(id) ON DELETE CASCADE,
  user_id INTEGER NOT NULL REFERENCES users(id) ON DELETE CASCADE,
  joined_at REAL NOT NULL,
  PRIMARY KEY (playlist_id, user_id)
);
CREATE INDEX IF NOT EXISTS idx_playlist_members_user ON playlist_members(user_id);

-- Who added each song (shown in a collaborative playlist).
ALTER TABLE playlist_tracks ADD COLUMN added_by INTEGER;
