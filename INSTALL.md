# Installing and operating Songs

## 1. Prerequisites
- Python 3.10 or newer (`python3-venv` on Debian/Ubuntu).
- Optional: ffmpeg and ffprobe on `PATH` (or `GSONGS_FFMPEG` / `GSONGS_FFPROBE`). Songs are stored and played as uploaded without them. Install them only to convert uploads on a stronger server, or to import video files or URLs: `sudo apt install ffmpeg`, `brew install ffmpeg`, or `winget install Gyan.FFmpeg`.
- Node is not needed: Songs builds its website itself when the sources change, with the server's Node 20+ if it has one, or with a pinned Node it downloads once into `<data>/bundled/` (checked against a pinned SHA-256). Admin, Dashboard, Website shows the build and its log. `GSONGS_SITE_BUILD=0` turns this off; `GSONGS_DIST=/path` serves a folder you built yourself. For development, `npm ci && npm run build` writes `dist/`, which Songs serves when it has no build of its own.
- Disk: the library, the transcode cache (default 2 GB) and temporary upload space.

## 2. Installer
```bash
python install.py [--port 8004] [--data /var/lib/gaia-songs] [--no-start]
```
It creates or reuses `.venv`, installs `requirements.txt`, checks ffmpeg and ffprobe, creates `data/` (`library`, `covers`, `tmp`, `uploads`, `cache`, `backups`), applies migrations from `migrations/`, then starts `app.py` bound to 127.0.0.1. It prints `Songs is ready: http://127.0.0.1:8004` only once `/api/health` answers. Use `requirements.lock.txt` instead for exact versions: `.venv/bin/pip install -r requirements.lock.txt`.

Create the first admin:
```bash
.venv/bin/python auth.py create-admin you@example.com
.venv/bin/python auth.py set-password you@example.com     # reset a password, signs out all sessions
```
Add `--password-stdin` to script it.

## 3. Production with systemd
```bash
sudo useradd --system --home /opt/gaia-songs gaia
sudo mkdir -p /var/lib/gaia-songs && sudo chown gaia: /var/lib/gaia-songs
sudo cp -r . /opt/gaia-songs && sudo chown -R gaia: /opt/gaia-songs
sudo -u gaia python3 /opt/gaia-songs/install.py --no-start --data /var/lib/gaia-songs
sudo cp deploy/gaia-songs.service /etc/systemd/system/
sudo install -m 600 /dev/null /etc/gaia-songs.env     # then edit it
sudo systemctl enable --now gaia-songs
journalctl -u gaia-songs -f
```
Example `/etc/gaia-songs.env`:
```
GSONGS_BASE_URL=https://songs.abinaavk.com
GSONGS_SECURE_COOKIE=1
GSONGS_TRUST_PROXY=1
GSONGS_REGISTRATION=invite
```
Run the unit as exactly one instance.

## 4. Exposing it
Pick one.
- cloudflared: `deploy/cloudflared.example.yml` maps `songs.abinaavk.com` to `http://127.0.0.1:8004`. Run `cloudflared tunnel run`.
- nginx: `deploy/nginx.example.conf`. Required: `proxy_buffering off` (audio and SSE), forward `Range`, long `proxy_read_timeout` (the realtime stream stays open), `client_max_body_size 500m`.

Only set `GSONGS_TRUST_PROXY=1` when the app is reachable solely through that proxy; otherwise clients could spoof their IP.

## 5. Email
Set `GSONGS_SMTP_HOST`, `GSONGS_SMTP_PORT`, `GSONGS_SMTP_USER`, `GSONGS_SMTP_PASSWORD`, `GSONGS_SMTP_FROM` for password-reset mail. Without SMTP, admins generate reset links in Admin, Users.

## 6. Google sign-in
See docs/GOOGLE_OAUTH.md.

## 7. Data layout
`GSONGS_DATA/gaia.db` (SQLite, WAL mode, so also `-wal` and `-shm` files), `library/` (audio), `covers/`, `uploads/` and `tmp/` (partial uploads), `cache/` (transcodes, trimmed automatically to the cache limit), `backups/`.

To keep the database outside the data folder (for example in a folder your backups already cover), set `DATABASE_LOC` to a folder (`gaia.db` goes in it) or to a `.db` file. To move an existing database there: stop Songs, copy it with `sqlite3 data/gaia.db ".backup '/new/folder/gaia.db'"`, set `DATABASE_LOC`, start Songs, then remove the old `gaia.db`, `gaia.db-wal` and `gaia.db-shm`. Until a database exists at `DATABASE_LOC`, Songs keeps using the one in the data folder and logs a warning, so setting it early never starts an empty library.

## 8. Backups, restore, update
Documented in README.md. Always back up `gaia.db` before updating; migrations only move forward.

## 9. Health and monitoring
`GET /api/health` returns 200 when the app and database are up. Use it for systemd watchdog scripts, uptime checks or Docker-style probes. Admin dashboard shows disk status, job queue and failed jobs.

## 10. Tests
```bash
.venv/bin/python -m pytest -q
npm test && npm run build
npm run test:e2e        # Playwright; needs a running server
```

## 11. Security checklist
- HTTPS only, `GSONGS_SECURE_COOKIE=1`.
- Registration `invite` or `closed`.
- Give agent tokens the minimum scopes and an expiry (docs/AGENT_TOKENS.md).
- Keep `/etc/gaia-songs.env` mode 600 and out of git; `.gitignore` already excludes `.env`, `data/` and databases.
- Folder import stays off unless `GSONGS_IMPORT_ALLOWLIST` is set.

## Running under gunicorn

`python app.py` (Waitress) is the supported launcher. gunicorn works too, with one worker and many threads. Keep it to one worker: each player's changes are saved one at a time inside a process, so two workers could save over each other's player changes. Navidrome and Downtify run under one separate helpers process that the worker starts. A worker that exits, times out or is recycled doesn't stop them, so downloads carry on; the helpers stop with the Songs service.

```
gunicorn -b 127.0.0.1:8004 app:app
```

gunicorn reads `gunicorn.conf.py` from the Songs folder: one worker, 32 threads, no worker recycling. Each open player holds one thread for its live stream, so raise `threads` for more listeners at once. Don't pass `--workers` or `--worker-class sync`: a sync worker serves one request at a time, so every open player's live stream would hold a whole worker until gunicorn kills it.
