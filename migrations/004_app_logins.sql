-- One-time codes for "Continue with Google" in the Android app (routes/app_android.py).
CREATE TABLE IF NOT EXISTS app_logins (
  code_hash TEXT PRIMARY KEY,
  challenge TEXT NOT NULL,
  user_id INTEGER NOT NULL REFERENCES users(id) ON DELETE CASCADE,
  created_at REAL NOT NULL
);
