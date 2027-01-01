# Songs

A small, self-hosted music server and web player for music you have the right to share. One Python process, one SQLite file, a React web app that installs as a PWA, and Spotify-Connect-style control of playback across your own devices.

## Content rules (read first)

- Upload only audio you own, have written permission to share, or that carries a licence allowing it (for example Creative Commons or public domain). Record the licence and credit when you upload.
- Do not upload ripped, pirated or leaked music. Admins can unpublish anything.
- This project ships no music and no download or scraping tools for copyrighted catalogues. You are responsible for what your server hosts.

![Home](screenshots/home.png)

## Features

- A warm "radio" look (the Echo design): a header with search and section pills, the page beside an **On air** card (what's playing, Up next, lyrics, credits) and a floating player. Phones get a compact player above a bottom tab bar and a full-screen now playing view. Light (paper) and dark themes, six accent colours.
- Library: albums, artists, genres, playlists (including smart playlists), likes, synced lyrics, fast full-text search. Play, Shuffle, Queue and Download on every album, playlist, mix and artist page.
- **Downloads**: save an album, playlist, mix, Liked Songs or a single song on the device with one button (progress shows in the header and can be cancelled). The Downloads page lists them with the storage used, Play all and Shuffle, and works with no connection: the app opens offline and saved songs play, then the queue is handed back to the server when you're online again.
- **Save files**: listeners can save a song file, or an album / playlist / Liked Songs as a ZIP, named "Artist - Title". Admins can switch this off (Admin > Settings).
- Admin uploads: chunked and resumable. Each song is stored exactly as uploaded and plays within a second; title, artist, album, cover and volume level come from the file's own tags. No conversion runs, so a small server copes. On a stronger server you can turn on conversion with ffmpeg (Admin > Settings > Audio files) for AAC quality levels, loudness measuring and Opus or FLAC copies.
- Only admins add songs. Listeners can't upload (the old Contribute music page was removed in 1.7.4).
- Accounts: email and password, optional Google sign-in, invites, password reset, per-device sessions.
- **Jam (listen together)**: start a Jam and share its 6-letter code or invite link; friends hear the same song at the same time on their own phones and computers. The host decides whether everyone can play, pause and skip; everyone can add songs.
- **Waveform seek bar** in the full-screen player (worked out once per song with ffmpeg), **back and forward 10 seconds** buttons, and **recent searches** shared between the website and the app.
- **Chromecast**: play on a Chromecast, Google Nest speaker or Google TV from the app or from Chrome (Connect button). The phone or browser stays the player for your other devices, so they keep controlling it. The speaker must be able to open your server's address, so it works with a public https address, not with `localhost`.
- Device remote and volume control: any signed-in device can see your other devices, transfer playback, and play, pause, seek, skip and change volume on the active one.
- Activity logs and Wrapped: a personal activity log, listening stats (week, month, year, all) and a yearly Wrapped summary. Admins get a global activity view and an audit log.
- Agent API (`/api/v1`) with scoped bearer tokens for scripts and AI agents.
- PWA, media-session controls and keyboard shortcuts.
- Tidy song names on upload ("Artist - Song (Official Video)" becomes Song by Artist), with missing album, year and cover looked up on MusicBrainz.
- Autoplay: when the queue runs out, similar songs from the library keep playing.

| Player and On air panel | Downloads | Phone |
|---|---|---|
| ![Player](screenshots/player.png) | ![Downloads](screenshots/downloads.png) | ![Phone](screenshots/home-phone.png) |

| Devices | Dark theme | Admin |
|---|---|---|
| ![Devices](screenshots/devices.png) | ![Dark](screenshots/home-dark.png) | ![Admin](screenshots/admin.png) |

## Quick start

Requirements: Python 3.10+. ffmpeg and ffprobe are optional (only for conversion, video files and URL import). Songs builds its website itself: it uses the server's Node 20+ if there is one, and otherwise downloads a pinned Node into its data folder once.

```bash
git clone https://github.com/abinaavk/songs.git songs && cd songs
python install.py            # venv, dependencies, ffmpeg check, migrations, starts the app
```

The installer prints `Songs is ready: http://127.0.0.1:8004` only after `/api/health` answers. Then, in another terminal, create the admin account:

```bash
.venv/bin/python auth.py create-admin you@example.com   # prompts for a password (min 10 chars)
```

Options: `--port N`, `--data PATH`, `--no-start`. The server binds to 127.0.0.1 only; put a reverse proxy or tunnel in front for remote access (see `deploy/` and INSTALL.md). The first start after an update builds the website in the background (a minute or two); until then the site shows a short "getting ready" page.

## Configuration

All settings are environment variables. Put them in `/etc/gaia-songs.env` (systemd) or export them before starting.

| Variable | Default | Meaning |
|---|---|---|
| `GSONGS_HOST` | `127.0.0.1` | Bind address. Keep loopback behind a proxy. |
| `GSONGS_PORT` | `8004` | Listen port. |
| `GSONGS_DATA` | `./data` | Database, library, covers, uploads, cache, backups. |
| `DATABASE_LOC` (or `GSONGS_DATABASE_LOC`) | unset | Keep the database somewhere else: a folder (`gaia.db` goes in it) or a `.db` file. Everything else stays in `GSONGS_DATA`. |
| `GSONGS_BASE_URL` | empty | Public URL, for example `https://songs.abinaavk.com`. Used in reset links and the Google redirect URI. |
| `GSONGS_SECURE_COOKIE` | `0` | Set `1` when served over HTTPS. |
| `GSONGS_TRUST_PROXY` | `0` | Set `1` behind nginx or cloudflared so client IPs (rate limits, audit) come from forwarded headers. |
| `GSONGS_REGISTRATION` | `invite` | `invite`, `open` or `closed`. Admin settings can override it. |
| `GSONGS_GOOGLE_CLIENT_ID` | empty | Enables Google sign-in together with the secret. |
| `GSONGS_GOOGLE_CLIENT_SECRET` | empty | See docs/GOOGLE_OAUTH.md. |
| `GSONGS_MAX_UPLOAD_MB` | `500` | Maximum size of one uploaded file. |
| `GSONGS_IMPORT_ALLOWLIST` | empty | Comma-separated folders admins may import from. Empty disables folder import. |
| `GSONGS_SMTP_HOST` | empty | Outgoing mail for password resets. Without it, admins create reset links by hand. |
| `GSONGS_SMTP_PORT` | `587` | SMTP port. |
| `GSONGS_SMTP_USER` / `GSONGS_SMTP_PASSWORD` | empty | SMTP credentials. |
| `GSONGS_SMTP_FROM` | `songs@localhost` | From address. |
| `GSONGS_WORKERS` | `2` | Background conversion workers. |
| `GSONGS_THREADS` | `64` | Web server threads. Every open tab or phone keeps one live-update connection (one thread) open; raise this for many devices. |
| `GSONGS_FFMPEG` / `GSONGS_FFPROBE` | found on `PATH` | Explicit binary paths. |
| `GSONGS_NAVIDROME` | `1` | `0` turns Navidrome off for good (Admin > Settings can also switch it off while Songs runs). |
| `GSONGS_NAVIDROME_PORT` | `4533` | Navidrome's local port (127.0.0.1 only; reach it at `/navidrome` on the Songs address). |
| `GSONGS_DOWNTIFY` | `1` | `0` turns Downtify (Admin > Add songs) off for good. |
| `GSONGS_DOWNTIFY_PORT` | `8766` | Downtify's local port (127.0.0.1 only, never reachable from outside). |
| `GSONGS_YTDLP_UPDATE` | `1` | `0` stops Songs from upgrading yt-dlp inside Downtify (it checks once a day while nothing downloads). |
| `GSONGS_HELPERS_INLINE` | `0` | `1` runs Navidrome and Downtify inside the Songs web process instead of their own helpers process. |

## Navidrome and Downtify (parts of Songs)

Songs runs both itself. There is nothing else to install, start or keep updated: `systemctl restart songs` restarts all of it.

- **First start:** Songs downloads Navidrome and, for Downtify, uv, Deno and Downtify's Python packages into `GSONGS_DATA/bundled/` (about 320 MB on disk once unpacked). Every download is a pinned version, checked against a SHA-256 or commit id written in `bundled.py`; anything else is refused. This runs in the background, so Songs is usable at once; Admin > Navidrome and Admin > Add songs show progress. Downtify needs `git` and `ffmpeg` on the server (`sudo apt install git ffmpeg`).
- **Navidrome:** every published song appears in Navidrome within a minute (hard links in `GSONGS_DATA/navidrome/music`, no extra space). Songs writes its song names into the files' tags so other apps show the same names. Listeners get a password for other apps in Account > Other music apps, then use the server address `https://<your Songs address>/navidrome` with their username and that password in Symfonium, Feishin, Tempo, DSub and similar apps. Songs keeps Navidrome's admin account to itself (`GSONGS_DATA/navidrome/songs-admin.json`).
- **Downtify:** Admin > Add songs searches by name or takes a Spotify, YouTube Music, Deezer or SoundCloud link. Ticked songs download in the background and go through the normal upload pipeline. Tick the rights box to publish them straight away; otherwise they are drafts. Only download music you have the rights to.
- **Logs:** `GSONGS_DATA/navidrome/navidrome.log` and `GSONGS_DATA/downtify/downtify.log`, also shown at the bottom of their Admin pages.
- **Memory:** Navidrome uses about 50 to 100 MB and Downtify about 150 to 250 MB. Turn either off in Admin > Settings if the server is short of memory.

## Admin guide

1. Create the admin with `auth.py create-admin`. Forgot it? `auth.py set-password you@example.com` (signs out all sessions).
2. Open `/admin`. The dashboard shows disk space and jobs.
3. Upload: drag files in. Uploads resume after a dropped connection. Fill in licence, credit and source for each track. Tracks start unpublished until you publish them.
4. Submissions sent by listeners before 1.7.4 can still be reviewed under Admin, Submissions: edit metadata, then approve (publishes to everyone) or reject with a note.
5. Invite people: Admin, Invites. Or set registration to `open` in settings. Reset links can be generated per user if SMTP is not set up.
6. Settings: keep the original file, make Opus or FLAC copies, AAC bitrate, transcode cache size.
7. Activity and audit: Admin, Activity shows what users did; Audit shows admin and token actions.
8. Folder import (`POST /api/admin/import-folder`) only works for paths under `GSONGS_IMPORT_ALLOWLIST`.

## API and AI agent guide

Interactive use goes through the browser session. Scripts should use bearer tokens on `/api/v1` (see docs/AGENT_TOKENS.md; scopes: `tracks:read`, `tracks:write`, `playlists:write`, `library:read`, `publish`). Bearer requests ignore cookies and need no `X-Request` header. The schema is served at `/api/v1/openapi.json`, human docs at `/api/docs` and an agent-oriented summary at `/llms.txt`; the internal browser API is described in docs/API_CONTRACT.md.

```bash
export GS=http://127.0.0.1:8004
export TOKEN=gsk_xxxxxxxx     # created in Admin, Tokens; shown once

curl -s -H "Authorization: Bearer $TOKEN" "$GS/api/v1/tracks?limit=5"        # {total, offset, limit, items[]}
curl -s -H "Authorization: Bearer $TOKEN" "$GS/api/v1/tracks?q=moon&status=published"
curl -s -X PATCH -H "Authorization: Bearer $TOKEN" -H "Content-Type: application/json" \
     -d '{"title":"New title"}' "$GS/api/v1/tracks/42"
```

Other endpoints: `POST /tracks` (upload), `POST /tracks/import-url`, `GET /jobs/<id>`, `GET /albums`, `/artists`, `/genres`, `GET|POST /playlists`, `POST /playlists/<id>/tracks`. Publishing needs the `publish` scope.

```python
import os, requests

base = os.environ.get("GS", "http://127.0.0.1:8004")
s = requests.Session()
s.headers["Authorization"] = "Bearer " + os.environ["TOKEN"]

r = s.get(f"{base}/api/v1/tracks", params={"limit": 5}, timeout=15)
r.raise_for_status()
for t in r.json()["items"]:
    print(t["id"], t["artist"]["name"], "-", t["title"])
```

Errors are always `{"error": "<code>", "message": "..."}`. Tokens have a per-minute rate limit; back off on HTTP 429. Agents may only upload content the token owner has rights to.

## Keyboard shortcuts

| Key | Action |
|---|---|
| Space | Play or pause |
| N / P | Next or previous track |
| Left / Right | Seek back or forward 5 seconds |
| Up / Down | Volume up or down |
| M | Mute |
| S | Toggle shuffle |
| R | Cycle repeat |
| L | Like the current track |
| Q | Show the queue (On air panel; a drawer on smaller screens) |
| F | Open or close now playing |
| / or Ctrl+K | Focus search |
| G then H / L / S / D | Go to Home / Library / Search / Downloads |
| 0 to 9 | Jump to 0% to 90% of the track |
| ? | Show the shortcuts dialog |
| Esc | Close menus, dialogs and panels |

The table mirrors `frontend/src/lib/shortcuts.js`, which also drives the in-app `?` dialog. Shortcuts are ignored while you type in a text field.

## Android app

A native Android app lives in [`android/`](android/README.md): background playback with lock screen and Bluetooth
controls, offline downloads, uploads, device switching and the same layout as the website. It updates itself from this
server. Install it with the Gaia Store app (https://store.gaiake.com/app/com.abinaavk.songs); the website
sends people there and never hands out the APK itself.
See [android/README.md](android/README.md) for the one-time signing key setup and how releases work.

## Install as an app (PWA)

Open the site over HTTPS. Where the browser allows it (Chrome and Edge on Android, Windows, macOS and Linux), an **Install** button shows in the header and in Settings > App, and one tap installs Songs. On iPhone and iPad (Safari: Share, Add to Home Screen), Firefox on Android and Safari on the Mac, Settings > App and **Install app** in the account menu show the steps for that browser. Honest limits:

- iOS: web apps are suspended by the OS. Audio usually keeps playing with the screen locked once started, but iOS may stop it after the queue ends, on interruptions, or under memory pressure. Lock-screen controls work through Media Session. There is no background sync.
- Android (Chrome): background playback and lock-screen controls work reliably while a track is playing. Battery savers can still kill the tab.
- A phone used as a remote needs no background audio: it only sends commands to the device that is actually playing.

## Backup and restore

All state lives in `GSONGS_DATA`, except the database when `DATABASE_LOC` is set (then use that path for `data/gaia.db` below). Backups (stop the server or use SQLite's online backup):

```bash
sqlite3 data/gaia.db ".backup 'data/backups/gaia-$(date +%F).db'"
rsync -a --delete data/library/ /mnt/backup/songs-library/
```

Off-site to Backblaze B2 with rclone (`rclone config` once, remote named `b2`), nightly at 03:15:

```cron
15 3 * * * cd /opt/gaia-songs && sqlite3 data/gaia.db ".backup 'data/backups/gaia.db'" && rclone sync data/library b2:my-songs-bucket/library --fast-list && rclone copy data/backups/gaia.db b2:my-songs-bucket/db
```

Or use the built-in command, which copies the database with SQLite's online backup API plus `library/`, `covers/` and `uploads/` into a directory outside `GSONGS_DATA`:

```bash
GSONGS_DATA=/var/lib/gaia-songs .venv/bin/python app.py backup /mnt/backup/songs-$(date +%F)
```

Restore: stop the service, put `gaia.db` at `data/gaia.db` (delete any stale `gaia.db-wal` and `gaia.db-shm`), restore `data/library/`, start the service. Migrations run forward automatically; do not restore a database from a newer version.

## Update

```bash
git pull
python install.py --no-start     # new dependencies, migrations
sudo systemctl restart songs
```

Back up `data/gaia.db` first. See CHANGELOG.md.

## Troubleshooting

| Symptom | Likely cause and fix |
|---|---|
| Uploads fail with `ffmpeg_missing` | Only conversion, video files and URL import need ffmpeg. Turn conversion off in Admin > Settings, or install ffmpeg and ffprobe or set `GSONGS_FFMPEG` / `GSONGS_FFPROBE`. |
| `403 csrf` from a script | Browser-style calls need header `X-Request: GaiaSongs`. Use a bearer token on `/api/v1` instead. |
| Cannot stay logged in over HTTPS | Set `GSONGS_SECURE_COOKIE=1`; with HTTP leave it off. |
| Every user shares one IP in logs or gets rate limited together | Set `GSONGS_TRUST_PROXY=1` behind a proxy. |
| Device list or remote control stops updating through nginx | Disable buffering and raise timeouts (see `deploy/nginx.example.conf`). |
| Audio will not seek | The proxy strips `Range`. Forward it. |
| Login says too many attempts | Five failures lock an account/IP for 15 minutes. Wait, or use `auth.py set-password`. |
| 413 on upload | Raise `client_max_body_size` and `GSONGS_MAX_UPLOAD_MB`. |
| Folder import returns `import_disabled` | Set `GSONGS_IMPORT_ALLOWLIST`. |
| Google button missing | Both Google variables must be set; restart. |
| Port already in use | `python install.py --port 8010` or set `GSONGS_PORT`. |
| Admin > Navidrome or Add songs says it could not start | The message says what is missing (for example `git` or `ffmpeg`). The log at the bottom of the page has details. A failed download is tried again every five minutes. |
| Find in Add songs fails with a Downtify sign-in error | Songs signs in to Downtify again by itself. If it keeps failing, press **Set up Downtify again** at the bottom of Admin > Add songs. It resets only Downtify's own account; songs and downloads stay. |
| An app can't sign in to Navidrome | Use the address ending in `/navidrome`, the username shown in Account > Other music apps and a password made there (not your Songs password). |

## Known limits

- Single process only. Realtime events live in memory, so run exactly one server process (waitress threads are fine, multiple workers are not). See docs/ARCHITECTURE.md.
- SQLite: great for a household or small community, not a large public service.
- Each user has at most 50 registered devices and a queue limit of 2000 tracks by default.
- Offline downloads live in the browser (Cache API, capped by a setting, default 2 GB). They are stored per browser profile, are not synced between devices, and can be evicted by the browser under storage pressure. With no connection the app opens with the last signed-in account and plays downloaded songs from a local queue; browsing the library, search, likes and remote control need the server. Browsers differ (private windows and some iOS versions limit storage). The first visit has to be online so the app can cache itself.
- No MCP server or open-licence catalogue importer is included; only folder and URL import (admin allowlist, rights details required).
- Browser autoplay rules mean a newly opened tab may need one click before it can play.
- iOS and Android background-audio limits above.

## Responsible use

Run Songs only for content you are allowed to distribute. Keep it behind HTTPS, use strong passwords, keep registration on invite, honour takedown requests promptly (unpublish, then delete), and keep tokens narrow and short-lived. Do not use it to build a pirate service.

## Why I built this

I wanted a place to keep and share the music my friends and I actually make and license, with the polish of a streaming app and without handing the library to a platform. Songs is that, small enough to read in an afternoon and host on a spare machine.

Built by Abinaav K. MIT licensed; see LICENSE and THIRD_PARTY_NOTICES.md.
