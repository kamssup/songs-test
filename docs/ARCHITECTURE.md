# Architecture

## Overview
- Backend: Flask app served by waitress (threaded), one process (or gunicorn workers, see Several server processes). Modules: `core.py` (config, SQLite access, migrations, helpers), `auth.py` (passwords, sessions, tokens, admin CLI), `oauth_google.py`, `workers.py` (upload jobs: tags and cover read with mutagen, file stored as uploaded; optional ffmpeg conversion), `scanner_import.py` (folder and URL import), `player_state.py` (devices, realtime hub, playback state), `jam.py` (listen together), `waveform.py` (seek bar bars), `routes/` (HTTP blueprints).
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
- A song picked on a device that isn't playing (`play` with `follow_active` and no target) changes the song on the playing device. If that device hasn't been heard from for 20 seconds, the sender plays it instead.
- Pause never transfers playback.

## Chromecast and Google speakers
A speaker is not a device of its own in the sync: the phone or browser that connected to it stays the active device and only its sound goes elsewhere. So the server's state, remote control, history and Jams need nothing new.
- **Engines.** `OutputSwitch` (app, `core/Cast.kt`) and `Output` (website, `player/output.js`) sit between the sync and the engine and hand the song from one engine to the other. `CastEngine` exists twice with the same rules (`core/Cast.kt`, `player/castengine.js`); Google's libraries are behind a small interface (`playback/Cast.kt`, `player/cast-sdk.js`), so both are tested with a fake speaker.
- **Receiver.** Google's standard one (Default Media Receiver), so no developer registration. It holds the current song and the next, and starts the next by itself; each item carries a key in `customData`, so late messages about older songs are ignored.
- **Links.** A Chromecast has no login. `POST /api/cast/links` gives a link per song and cover, signed with HMAC keyed by the session's token hash: each opens one file, lasts 12 hours and stops working when that session ends. When one runs out during a pause, the engine asks for a new one and carries on. Formats a Chromecast can't play (Apple Lossless, AIFF) are sent as the small Opus copy or converted.
- **Volume.** On connecting, the slider takes the speaker's volume, never the other way round. The own volume comes back afterwards.
- **Losing the speaker** pauses on the phone or browser at the same place.
- **Limits.** If the phone's app is closed, or the browser tab is closed or put to sleep, the speaker plays at most one more song. Crossfade, mono, skip silence and the equalizer don't apply to a speaker. The website can cast only from Chrome and browsers built on it.

## Known limits of device sync
Browsers cannot play audio in the background on every platform (iOS may suspend a PWA, Android battery savers may kill it). A phone is most reliable as a remote; see README, Known limits.

## Several server processes
The pub/sub hub (`player_state.Hub`) delivers each event at once to the streams in its own process (per-user queues, 500 events each, dropped subscribers when full) and also writes it to `realtime_events` in SQLite. Every process reads the rows other processes wrote about four times a second (`Hub.poll_once`, the `realtime` background loop) and delivers them to its own streams. A "state" event is not copied, because it is large and per listener: the reading process rebuilds it from `playback_state` and `queue_state`. Rows older than two minutes are deleted. So a listener's devices, and the members of a Jam, see each other even when their streams land in different gunicorn workers.
- Each open SSE stream holds one server thread, so size threads for expected concurrent listeners.
- Per-user locks are per process; two commands for the same listener arriving at the same moment in two processes can still race (the later save wins). Jam changes use a database write transaction, so they can't.
- Restarting drops all streams; clients reconnect and state is restored from the database.

## Jam (listen together)
`jam.py`. A Jam is a row in `jam_rooms` (queue, index, position at a server time, play flag, host, who may control) and its members in `jam_members` (one Jam per listener, up to 12). Every change runs in `BEGIN IMMEDIATE`, then is copied ("fanned out") into each member's own player state and sent as their usual `state` event, so the website and the app play the Jam with their normal device-sync code; members keep their own devices and volume. `player_state.command` hands a member's play, pause, seek, skip and queue commands to `jam.handle_command`: transport needs the host or `control=everyone`; anyone may add songs, and a guest's "play" becomes "add to the Jam's queue". Song ends: each member's playing device reports `ended`, which counts only when the Jam's clock is within 4 s of the end, so the Jam moves on once; `jam.tick` (every 2 s, in every process, safe because of the transaction) moves on when nobody reports, and closes Jams nobody has been online in for 6 hours. A member's device whose reported position is more than 2 s off gets the Jam's state again and seeks back. A `jam` event tells members who is in it. Shuffle, repeat and Autoplay are off inside a Jam. Join attempts are rate limited (20 per 10 minutes).

## Waveform seek bar
`waveform.py`: on the first request for a song, ffmpeg decodes the stored file to 2 kHz mono 16-bit sound in memory (`-f s16le -`), cut into 80 slices; each slice's RMS loudness, compressed with a 0.7 power, becomes a number 0 to 100 in `track_waveforms` (with the file id, so a replaced file gets a new waveform). One ffmpeg at a time per process. `GET /api/tracks/<id>/waveform` returns the bars or 404 without ffmpeg.

## Activity, stats and Wrapped
Notable actions append to `activity_log`; plays also write `play_history` (ms played, completed, device, timestamp). Stats and Wrapped are queries over `play_history`; there are no external analytics.

## Submissions
Listeners could once send songs (`/api/contribute`); that was removed in 1.7.4 and only admins add songs. Submissions made before then keep their `submissions` row, and an admin can still edit and approve (publish) or reject them. Non-admins only ever see `published` tracks.

## Navidrome and Downtify (addons.py)
Songs runs two helper programs as child processes, so there is still one service to run.

- `bundled.py` fetches pinned versions into `GSONGS_DATA/bundled/`: Navidrome, Deno and uv as release archives checked against SHA-256 sums, and Downtify as a git clone checked against its commit id, installed into its own virtual environment by uv (which also fetches a suitable Python when the system one is outside 3.11 to 3.14).
- `children.py` starts each program in its own process group with its output in a log file, restarts it after a crash (5 s, doubling to 5 min, giving up after 5 crashes in a row at start until Restart), and stops the whole group when Songs stops (SIGTERM is turned into a normal exit; on Linux `PR_SET_PDEATHSIG` also ends a helper if Songs is killed). Before each start it stops a copy left by an earlier Songs (pid file, or a process on the port whose command line is in Songs' bundled folder); a port held by another program is reported on the Admin page instead.
- The helpers run under their own process, `python -m helpers_main`, which a web process starts in a new session when `bundled/helpers.lock` (flock) is free. It holds the lock, so only one runs. Web processes never run the helpers themselves, so a gunicorn worker that exits, times out or is recycled can't stop a download. The helpers process writes its state to `bundled/status.json` every 2 seconds; every web process shows that state, checked with a health ping, plus the helpers' log files and the `downtify_imports` rows, so all workers show the same page. Restart, sync and set-up asks are files in `bundled/requests/`, picked up within a second. The helpers process ends with the Songs service (systemd stops the whole service), or when the process it watches ends: the gunicorn master, or the single Songs process under `python app.py`. `GSONGS_HELPERS_INLINE=1` runs the helpers inside the web process as before.
- At start, the job queue requeues only jobs with no sign of life for 3 minutes, so a new worker never takes over a job another live worker is running.
- `addons.py` has one manager thread per helper: install, start, wait until it answers, set it up (`navidrome.Client.ensure_admin`, `downtify.Client.bootstrap`), then the loop. Admin > Settings switches are read on each loop.
- Navidrome listens on 127.0.0.1 with base path `/navidrome`; `routes/integrations.py` serves it at `/navidrome` on the Songs address. Navidrome trusts 127.0.0.1 for `Remote-User`, which Songs sets only for same-site, non-`/rest` requests from a signed-in Songs user who has a Navidrome account (client-sent values are dropped). The Subsonic API (`/navidrome/rest`) always uses the app password.
- Library sync (`navidrome.sync_library`, every 60 s and on demand) compares published songs with `navidrome_links` and makes hard links `Artist/Album/NN Title [id].ext` plus `cover.jpg`. When a file's own tags differ from its names in Songs, Navidrome gets a tagged copy of its own in its folder instead of a link (copy, tag, read back, atomic replace; skipped when less than 1 GB would stay free). The stored file is never changed, because Songs streams it and phones cache it. It then asks Navidrome for a scan.
- Downtify listens on 127.0.0.1 only. Songs uses a device token (`GSONGS_DATA/downtify/songs-credentials.json`, mode 600). `downtify_imports` rows follow Downtify's queue; a finished file goes through `workers.submit_file` like an upload, and moves into the library.
