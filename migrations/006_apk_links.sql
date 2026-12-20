-- Short-lived download links for the Android app (routes/app_android.py). Android's download manager and some
-- browsers fetch a download without the site's login cookie, so the button gets a link that works on its own.
CREATE TABLE IF NOT EXISTS apk_links (
  token_hash TEXT PRIMARY KEY,
  user_id INTEGER NOT NULL REFERENCES users(id) ON DELETE CASCADE,
  created_at REAL NOT NULL
);
