# Architecture

## Overview
- Backend: Flask app served by waitress (threaded), one process. Modules: `core.py` (config, SQLite access, migrations, helpers), `auth.py` (passwords, sessions, tokens, admin CLI), `oauth_google.py`, `workers.py` (upload jobs: tags and cover read with mutagen, file stored as uploaded; optional ffmpeg conversion), `scanner_import.py` (folder and URL import), `player_state.py` (devices, realtime hub, playback state), `routes/` (HTTP blueprints).
- Storage: SQLite (WAL, foreign keys on, one connection per thread) plus files under `GSONGS_DATA`. Schema changes are numbered SQL files in `migrations/`, applied in order inside a transaction and tracked in `schema_version`.
- Frontend: React single-page app built by Vite to `dist/`, served at `/` with SPA fallback for non-`/api` paths. Installable as a PWA.
- Security: session cookie `gs_session` (30 days, hashed server side), CSRF protection by requiring `X-Request: GaiaSongs` on browser writes, argon2 password hashing, SQLite-backed rate limits (login: 5 failures per 15 minutes), bearer tokens only on `/api/v1`.

## Audio pipeline
Upload (chunked, resumable) -> validation by extension and ffprobe -> job queue (`GSONGS_WORKERS` threads) -> AAC main file (and optionally original, Opus, FLAC) + cover extraction + loudness -> `track_files` rows. Streaming picks the best file for the requested quality and serves HTTP Range (206) with ETag. Transcodes are cached and trimmed to the configured size.

## Device sync (Spotify-Connect-style)
This follows the publicly described idea of "one device plays, the others are remote controls". It is an independent implementation, not Spotify code or protocol.

1. Every client registers a device (`POST /api/devices/register`) and opens one SSE stream (`GET /api/realtime?device_id=`).
2. The server keeps one authoritative playback state per user: active device, queue, index, position, server timestamp, play flag, volume, shuffle, repeat, and a version counter.
3. Any device sends `POST /api/player/command` (play, pause, seek, volume, queue edits, transfer, ...). The server mutates the state, bumps the version and publishes a `state` event to all of that user's streams. Commands targeted at a specific device (for example volume on the speaker) arrive there as `device_command`.
4. Only the active device makes sound. It reports progress (`report`) and heartbeats. Other devices render the state and extrapolate the position from `position_ms + (now - server_ts)`, so they stay in step without constant traffic.
5. Transfer sets the new active device and sends it the current track and position; it resumes there and the old device stops.
6. If the active device sends no heartbeat for 20 seconds, the server pauses, clears the active device and notifies the rest. Reported positions that drift more than 1.5 s from the server's extrapolation are accepted as corrections.
7. `ping` events every 10 seconds keep proxies from closing idle streams; clients reconnect and fetch `GET /api/player/state` to resync.

### Takeover
- Explicit takeover: a play/resume command that names another device as target moves playback there (same as transfer) and continues from the live position.
- Dead-device takeover: after the 20 s timeout there is no active device. The next `resume`/`toggle` from any device makes the sender the active device and continues from the last extrapolated position, so a crashed or closed player never strands the queue.
- Pause never transfers playback.

## Known limits of device sync
Browsers cannot play audio in the background on every platform (iOS may suspend a PWA, Android battery savers may kill it). A phone is most reliable as a remote; see README, Known limits.

## Single-process SSE limit
The pub/sub hub (`player_state.Hub`) is an in-memory dictionary of per-user queues (500 events each, dropped subscribers when full). Events published in one process are invisible to another. Therefore:
- Run exactly one server process. Threads are fine; multiple workers or replicas will split a user's devices into groups that never see each other.
- Each open SSE stream holds one server thread, so size waitress threads for expected concurrent listeners.
- Restarting the process drops all streams; clients reconnect automatically and state is restored from the database (`playback_state`, `queue_state`).
Scaling out would need a shared broker (for example Redis pub/sub) behind the same `Hub` interface; this is not implemented.

## Activity, stats and Wrapped
Notable actions append to `activity_log`; plays also write `play_history` (ms played, completed, device, timestamp). Stats and Wrapped are queries over `play_history`; there are no external analytics.

## Contributions
`POST /api/contribute` stores the file as a track in a non-public state with a `submissions` row and rights information. Conversion runs as a normal job. An admin edits metadata and approves (publishes) or rejects with a note. Non-admins only ever see `published` tracks.

## Navidrome and Downtify (addons.py)
Songs runs two helper programs as child processes, so there is still one service to run.

- `bundled.py` fetches pinned versions into `GSONGS_DATA/bundled/`: Navidrome, Deno and uv as release archives checked against SHA-256 sums, and Downtify as a git clone checked against its commit id, installed into its own virtual environment by uv (which also fetches a suitable Python when the system one is outside 3.11 to 3.14).
- `children.py` starts each program in its own process group with its output in a log file, restarts it after a crash (5 s, doubling to 5 min, giving up after 5 crashes in a row at start until Restart), and stops the whole group when Songs stops (SIGTERM is turned into a normal exit; on Linux `PR_SET_PDEATHSIG` also ends a helper if Songs is killed). Before each start it stops a copy left by an earlier Songs (pid file, or a process on the port whose command line is in Songs' bundled folder); a port held by another program is reported on the Admin page instead.
- Only one Songs process runs the helpers: the first to take `bundled/helpers.lock` (flock). Other processes, such as extra gunicorn workers, use them and show their state from health checks; their Restart and sync buttons leave a file in `bundled/requests/` for the runner. If the runner exits, another process takes the lock within 10 seconds.
- `addons.py` has one manager thread per helper: install, start, wait until it answers, set it up (`navidrome.Client.ensure_admin`, `downtify.Client.bootstrap`), then the loop. Admin > Settings switches are read on each loop.
- Navidrome listens on 127.0.0.1 with base path `/navidrome`; `routes/integrations.py` serves it at `/navidrome` on the Songs address. Navidrome trusts 127.0.0.1 for `Remote-User`, which Songs sets only for same-site, non-`/rest` requests from a signed-in Songs user who has a Navidrome account (client-sent values are dropped). The Subsonic API (`/navidrome/rest`) always uses the app password.
- Library sync (`navidrome.sync_library`, every 60 s and on demand) compares published songs with `navidrome_links` and makes hard links `Artist/Album/NN Title [id].ext` plus `cover.jpg`. When the names change it writes tags into the stored file (copy, tag, read back, atomic replace) and updates `track_files.size`. It then asks Navidrome for a scan.
- Downtify listens on 127.0.0.1 only. Songs uses a device token (`GSONGS_DATA/downtify/songs-credentials.json`, mode 600). `downtify_imports` rows follow Downtify's queue; a finished file goes through `workers.submit_file` like an upload, and moves into the library.
