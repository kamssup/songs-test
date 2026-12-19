-- New accounts can wait for an admin's approval before their first sign-in (registration mode "approval").
-- Accounts that exist already stay approved.
ALTER TABLE users ADD COLUMN approved INTEGER NOT NULL DEFAULT 1;
-- On a server already in use, new sign-ups now need an admin's approval, unless an admin already chose a
-- registration mode in Admin > Settings. (A new install keeps the SONGS_REGISTRATION default.)
INSERT OR IGNORE INTO settings(key, value) SELECT 'registration', '"approval"' WHERE EXISTS (SELECT 1 FROM users);
