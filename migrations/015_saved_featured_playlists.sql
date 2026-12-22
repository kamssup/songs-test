-- Playlists people keep in their library without owning them (someone's public playlist, or one of Songs' own picks),
-- and the built-in picks themselves: each has a stable key ("top-hits", "genre:pop") so it is made once.
ALTER TABLE playlists ADD COLUMN featured TEXT;
CREATE UNIQUE INDEX IF NOT EXISTS idx_playlists_featured ON playlists(featured) WHERE featured IS NOT NULL;

CREATE TABLE IF NOT EXISTS playlist_saves (
  user_id INTEGER NOT NULL REFERENCES users(id) ON DELETE CASCADE,
  playlist_id INTEGER NOT NULL REFERENCES playlists(id) ON DELETE CASCADE,
  saved_at REAL NOT NULL,
  PRIMARY KEY (user_id, playlist_id)
);
CREATE INDEX IF NOT EXISTS idx_playlist_saves_playlist ON playlist_saves(playlist_id);
