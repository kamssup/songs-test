-- Navidrome and Downtify, run by Songs itself (navidrome.py, downtify.py, addons.py).

-- Navidrome accounts that Songs made for its users, so other music apps can sign in.
CREATE TABLE IF NOT EXISTS navidrome_users (
  user_id INTEGER PRIMARY KEY,   -- no foreign key: the row must outlive a removed user so its Navidrome account can be removed too
  nd_id TEXT NOT NULL,
  username TEXT NOT NULL UNIQUE COLLATE NOCASE,
  created_at REAL NOT NULL,
  password_set_at REAL
);

-- One row per published song in Navidrome's music folder: where its link is and what was written into it.
CREATE TABLE IF NOT EXISTS navidrome_links (
  track_id INTEGER PRIMARY KEY,
  path TEXT NOT NULL,
  file_path TEXT NOT NULL,
  fingerprint TEXT NOT NULL,
  tags_fingerprint TEXT,
  synced_at REAL NOT NULL
);

-- Songs asked Downtify for. The watcher adds each one to the library once Downtify has the file.
CREATE TABLE IF NOT EXISTS downtify_imports (
  id INTEGER PRIMARY KEY,
  job_key TEXT NOT NULL,
  song TEXT NOT NULL,
  title TEXT NOT NULL DEFAULT '',
  artist TEXT NOT NULL DEFAULT '',
  cover_url TEXT NOT NULL DEFAULT '',
  status TEXT NOT NULL DEFAULT 'queued' CHECK (status IN ('queued','downloading','importing','done','failed')),
  progress REAL,
  message TEXT,
  filename TEXT,
  track_id INTEGER,
  rights TEXT,
  user_id INTEGER REFERENCES users(id) ON DELETE SET NULL,
  created_at REAL NOT NULL,
  updated_at REAL NOT NULL
);
CREATE INDEX IF NOT EXISTS downtify_imports_status ON downtify_imports(status);
CREATE INDEX IF NOT EXISTS downtify_imports_job ON downtify_imports(job_key);
