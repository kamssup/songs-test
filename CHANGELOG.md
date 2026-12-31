# Changelog

All notable changes to this project are documented here. Format follows
[Keep a Changelog](https://keepachangelog.com/); versions follow SemVer.

## [Unreleased]

### Added (Dec 31: Chromecast)
- **Play on a Chromecast, Google Nest speaker or Google TV (app and website).** The Connect sheet lists the speakers and TVs on the Wi-Fi; the website offers "Cast to a speaker or TV" in Chrome. The song carries on there from the same place, the next one starts by itself, and every other device keeps controlling it. Pausing on the speaker, by touch or voice, shows everywhere; the volume keys and the notification control the speaker. It keeps its own volume when it connects. When it is unplugged, the music pauses on the phone instead of starting out loud.
- **Links for speakers (server).** `POST /api/cast/links` gives links that each open one song without a login, for 12 hours or until you sign out.
- **Privacy page.** Says what Google sees when you look for or use a speaker.

### Fixed (Dec 30: the phone follows the song changed on another device)
- **A song picked on another device plays where the music is (app and website).** Tapping a song on a laptop while the phone played moved the music to the laptop. While another device plays, this one is now its remote: the song changes there. With nothing playing, a tap still plays on the device it is made on, and to move the music use the device picker or "Resume here". Players send `follow_active` instead of naming themselves; the server plays on the tapping device when the playing one hasn't been heard from for 20 s, so a song is not sent to a tab that was just closed.
- **Previous right after a song change is followed (app and website).** For 4 s after a song ended, going back to it from another device was taken for old news: every screen showed the first song while the phone played on with the second, until that ended. States now count by `control_id`/`seek_id`, not by the clock.
- **Skips arrive quickly on weak connections.** API answers and the event stream are compressed (gzip) for clients that ask, as browsers and the app do: a state with 500 songs in the queue is 13 KB instead of 222 KB.
- **A remote that loses its connection no longer stops the music (website).** Back online, a tab that was only the remote handed over its copy of the queue and paused the device playing.
- **Skipping to a downloaded song plays it (website).** The player took its own stop of the old song for a pause made by the phone, and paused the new one.
- **Pause then play in quick succession plays (website).** The browser reports a pause a moment late; by then playing again, the player took it for a pause made by the phone and stopped the song.
- **Changes made offline survive a server restart (app and website).** Likes and playlist edits waiting to be sent were dropped on a 429, a 500 or a sign-out, and in the app on the proxy's 502 too. They are now kept and tried again (10 times for a change the server can't take).
- **Messages from the server aren't "You're offline" (website).** A 502 to 504 with Songs' own message (an import from a broken link) shows that message.
- **Log in and Sign up wait for the server's sign-in methods (website).** On a slow connection the email form vanished while being filled in, and Sign up said "Registration is closed" for a moment.

### Fixed (Dec 23, Songs 1.7.14: full check of the app and the website)
- **Play shows Pause (app).** The round Play button on a playlist, album, artist, Liked Songs, All songs, genre or mix page shows Pause while that list is playing, and pauses it, like the website.
- **Who made it (app).** Songs picks and other people's playlists say "By Songs" / "By <name>" (it read "Songs pick • Songs"), and the description sits under the title and count instead of below Sort, Find and Select.
- **Song numbers (website).** In playlists, mixes, All songs, Liked Songs, search and the artist's Popular list the # column counts 1, 2, 3…; only album pages use the album's own track numbers.
- **Top result (website).** The cover in Search's top result filled only part of its square (a rule for the text beside it also padded the cover).
- **Playlist header on phones (website).** "Songs pick •" no longer ends in a lone dot: the description moved under the count line.
- **Admin > Settings (website).** The Wrapped card is as wide as the settings cards under it.
- **Settings > Data saving and offline (app).** "Clear songs played lately" shows this phone's real limit (up to 2 GB) instead of "Up to 1 GB".

### Changed (Dec 23, the Android app comes from the Gaia Store)
- **Get it on Gaia Store (website).** The website no longer hands out the APK: the top bar's Get app pill, the profile menu, the install dialog and Settings > App all say "Get it on Gaia Store". On Android it opens Songs in the Gaia Store app; without that app the store's page says so and offers Gaia Store. A browser that opens the old APK address goes to the store page; only the app's own updater downloads the APK from this server. `POST /api/app/android/link` is gone (410).

### Changed (Dec 22, Songs 1.7.13: offline first, weak connections, playlists to discover, black and white)
- **Offline first (app).** Likes, new playlists, renames, public/private, songs added, removed or moved, deleting playlists and adding playlists to Your Library are kept on the phone (`core/Outbox.kt`, one list per account) and show at once: every library read passes the waiting changes over the server's (or the saved) answer. They are sent in order as soon as there is a connection; one the server refuses is dropped with its message. A playlist made offline has a negative id until the server makes it, then screens follow the real one. Settings > Data saving and offline shows the changes waiting, with Sync now.
- **The phone keeps the whole library for offline (app).** A little after start and when the connection is back: Home, every playlist and its songs, Liked Songs, the full song list and the lyrics of songs on the phone and liked songs (`OfflineCopy`). The saved copy grew from 40 MB to 150 MB. All songs offline is a proper page (back, cover, play and shuffle) listing every song, with songs played lately counted as playable. The offline message sits in the middle of the screen.
- **Weak connections (app and website).** A network error never skips the song or stops playback: it retries from the same place (up to every 15 s), in the lighter quality, and the player says "Weak connection". When the server is slow to answer but the phone has internet, playback carries on on the phone and streams any song. The next songs in the queue (three on Wi-Fi, one on mobile data) are saved ahead once the current one is loaded; the played-songs store is up to 2 GB.
- **Android permissions.** After the first song, the app asks once to run without battery limits (so music and syncing aren't cut off); Settings shows whether it's allowed and, when Android's Data Saver blocks background data, a way to allow it.
- **Playlists to discover.** Songs picks (`featured.py`): Top Hits (everyone's plays and likes), Fresh Finds, decades, Chill Vibes / Workout Beats / Party Mix / Love Songs and a mix per big genre, Long Drive; made only when the library can fill them. Add any public playlist or pick to Your Library and remove it again (migration 015, `/api/playlists/<id>/save`, `/api/playlists/browse`); Home shows Songs picks and Public playlists; search finds public playlists. Your own playlists: Make public / Make private. Library has a "Saved" filter. App and website.
- **Black and white.** The amber accent is gone: white marks what's on (dark ink on it), the heart is red. The song is the only colour: the playing row and lyrics line, and playlist pages (playlists, Liked Songs, All songs) fade from the colour of the song playing, or the last one played. App and website.
- **Top bars.** On every tab the name is on the left and the profile picture on the right, like Home. App and website.
- **Website offline.** Home, playlists, Liked Songs and lyrics of downloaded and recent songs are kept in the browser; likes and playlist changes made offline are sent when back online.

### Fixed (Dec 22, website: the next song no longer starts 12 s early)
- **Fade between songs never overlaps songs on the website.** With crossfade set (12 s on the main account) the website started the next song 12 s before the current one ended, so the end of every song was lost and history counted each song 12 s short. It now works like the app's "Fade between songs": the song fades out over its last seconds, the next starts only when it has ended and fades in over its first seconds (never below 8%, the app's curve). Settings calls it "Fade between songs".

### Changed (Dec 22, Songs 1.7.12: two colours, dark only, and the website's phone screens follow the app)
- **Two colours.** The indigo/violet/coral/mint "Afterglow" palette, its glows, gradients and dot pattern are gone. Every surface, line and text tone is a neutral graphite, and one warm amber accent (`#f2b544`, dark ink on it) marks everything that is "on": play buttons, selected pills, switches, hearts, the song playing, downloads. Pages, the mini player and Now playing still take their colour from the cover art. Covers without art, the Liked Songs / All songs / Downloaded tiles, genre tiles, mixes, Wrapped and Stats use graphite and the accent too (the server's `genre_color` now returns a graphite shade). App and website.
- **Dark only.** The theme setting (app: Settings > Display; website: Settings > Appearance and the account menu's "Switch to … theme") and the website's accent picker are removed. The stored `theme`/`accent` settings are kept for older clients but ignored.
- **Website on phones follows the app screen by screen.** Search, Your Library and Downloads have the app's top bar (profile picture, the tab's name, and + on Your Library); Home keeps the logo; song-list pages show only the back button, with the cover's colour from the very top. The bar that takes a playlist's title on scroll is the app's "← Title" on the cover's colour (no play button). Your Library has the app's section pills with the grid/list switch, the filter pills, a "≡ Recents" sort and rows by default (Genres stay under Search). Downloads shows the totals, Remove all / shuffle / Play and "On this phone". Search's Browse all tiles, Home's song rows (heart and ⋮, tap to play), cards without panels, an upright ⋮ and the "Your Library" tab name match the app. The APK and Install buttons left the phone top bar (they are in the account menu).
- All songs and Liked Songs pages take the colour of their newest cover on the website, as in the app.
- **The screen while the app opens** (and the website's install splash and browser bar) is graphite; it was the old dark blue `#100E1F`. App 1.7.12 (versionCode 22), because 1.7.11 was already on the Gaia Store.
- **White means selected, amber means playback.** Selected pills, the tab bar highlight, switches, checkboxes, sliders, downloaded marks and the Liked Songs / All songs / Downloaded tile icons are white or grey; amber is kept for play buttons, shuffle and repeat, hearts on songs and the song playing (there was too much yellow in Your Library). The "continue on this device" bar is graphite. App and website.
- **Full player:** the app's play button is amber like every other one, the waveform is white and the dot pattern is gone. The website's phone player follows the app's layout: control order, times under the waveform, "Playing from your library", Devices on the left and icon-only actions on the right, lyrics in a card of the song's colour; no volume slider or Sleep button on phones (they stay on wide screens; Sleep is also in the ⋮ menu).

### Changed (Dec 22, Songs 1.7.10: ideas from Spotify's app, on the app and the website)
- **The mini player takes the song's colour.** In dark theme it is a deep shade of the cover's colour (it was a faint wash fading to grey), so the song is recognisable at a glance; light theme keeps a soft wash under dark text. App and website.
- **Devices button on the mini player**, opening the same device picker as the full player, without opening the player. App and website (phones).
- **Named Sort, Find and Select buttons** on every song list, under the download, shuffle and play row (they were three unlabelled icons). Sort shows the order's name once another is picked, and each lights up while on. App and website.
- **Download mark in Your Library**: playlists (and Liked Songs) that download their songs by themselves show a small download icon before their details. App.
- **Website top bar on phones**: on song-list pages the profile picture stays in the right corner (it slid next to the back button once the logo was hidden), and the bright pink APK and Install pills became one quiet round button: on Android with the app available, only the APK is offered, in the bar and in the account menu.
- **Website account menu** starts with your picture, name and "View profile" (in place of an "Account" row), says "Switch to light theme" when the page is dark (it went by the setting, so "match device" on a dark device offered dark), and leaves out Keyboard shortcuts on touch screens.
- App: the Devices sheet says "No other devices are online" when it lists devices that are signed in but not connected ("signed in" contradicted the list).

### Fixed (Dec 22, Songs for Android 1.7.9: walkthrough of every screen on a phone)
- **Light theme: the status bar is readable.** The clock, battery and signal icons followed the phone's dark mode instead of the app's theme, so with the phone dark and Songs set to Light they were white on a light screen. They now follow the app's theme, and turn white while the full player (dark in both themes) is open.
- **Fields open with the keyboard ready:** Find in a list, Rename playlist (the old name selected, so typing replaces it), New playlist from a song's Add to playlist, Edit name, and Name this phone. Before, each needed a second tap on the field.
- **Picked songs clear after an action.** After Add to queue, Add to playlist or Download in select mode the songs stayed picked, so a second tap added them again. Every action now clears the picks, as on the website.
- **"1 song", not "1 songs"**, on Home's playlist and mix cards, the playlist list and the Add to playlist picker.

### Fixed (Dec 22, Songs for Android 1.7.8)
- **Repeat One works in the app again.** Tapping Repeat on the phone changed the button and the server, but the player kept the song it had already lined up next, so with Repeat One the next song started anyway (and turning Repeat off after Repeat One played the same song again). Changing Repeat on another device already worked.
- **Next on the phone no longer plays the new song twice.** Next started the song on the phone at once, but lined up the song after it from the old place in the queue, which was the song just started, so it played again when it ended.
- Both had one cause: a change the phone makes before the server answers (Repeat, Next) now lines up the right next song at once, because the server's answer, matching the phone, no longer did.

### Added (Dec 22, every listener's stats in Admin)
- **Admin > Users shows each listener's plays and listening time** for the week, month, year or all time, and the Plays, Listening and Last seen columns sort. On a phone the numbers also show under each name.
- **Click a user to see their full stats** (Admin > Users > a user, `/admin/users/:id`): the same total, minutes per day, top genres, top artists and top tracks they see on their own Stats page, including songs that aren't published. The range carries over between the list and the user. New endpoint `GET /api/admin/users/<id>/stats?range=` (same shape as `/api/stats`, plus `user`); `GET /api/admin/users` takes `range` and returns `range_plays` and `range_ms`.

### Fixed (Dec 21, 1.7.6 audit; Songs for Android 1.7.7)
- **A song that ended no longer overrides a newer Pause or Seek.** A song-ended report made before a pause or seek (from another device, or from this one) still moved the queue on and switched playback back on, and the browser played the next song. The server now checks the report's `control_id` first: an older one is refused and the queue stays put. The website and the app see that the server didn't follow them and go back to its song, paused or at its position. A song ending and moving on to another playing entry no longer raises `control_id`, so two short songs ending one after the other are both followed; the same report sent again after a dropped answer still moves the queue once. Apps that send no `control_id` keep the old rule.
- **A finished queue stays stopped.** Stopping at the end of the queue (the last song ending, or Next on it) now raises `control_id`, so a heartbeat from before the end can't start the song again at its old position.
- **Progress never moves backwards.** Heartbeats and progress reports are numbered within each page load or app start (`rs`, `seq`, migration 014); one older than a report already taken is ignored, so a 5 s report delivered after a 15 s one no longer sets the position back. Seeks are commands and still move it back.
- The limits for older apps are documented in docs/API_CONTRACT.md: before 1.7.6 (no `control_id`) a late report is held off only for 3 s; before 1.7.7 (no `rs`/`seq`) progress is taken in arrival order.
- **Log out and moving to another page right after closing a menu or dialog** no longer land back on the old page. Closing a layer with a button takes its Back entry off 50 ms later; a page change in that moment (Log out going to the sign-in page, opening Library after picking a playlist) was undone or cut short by that Back. A page change or the page unloading now cancels it, and one made while that Back is on its way is put back.

### Added (Dec 21, database location)
- **`DATABASE_LOC` keeps the database outside the data folder** (a folder, where `gaia.db` goes, or a `.db` file; `GSONGS_DATABASE_LOC` works too). The library, covers, uploads and caches stay in `GSONGS_DATA`. Until a database exists there, Songs keeps using `data/gaia.db` and logs a warning instead of starting an empty library. Tests never read it from the environment, so a test run on a server can't open the real database.

### Fixed (Dec 21, 1.7.4 audit findings 3-5; Songs for Android 1.7.6)
- **A late progress report never undoes a newer seek, pause or resume.** A heartbeat recorded before a seek (same device, song and queue entry) and delivered after it set the position back, and one recorded before a pause could restart the song. The server now raises `control_id` on every seek, play, skip, pause and resume and returns it in the player state; the website and the app send the last one they saw with every heartbeat and progress report, and the server ignores position and play/pause from an older one (the heartbeat still marks the device online). Apps that don't send it (before 1.7.6) are ignored for 3 s after a seek, pause, resume or restart of the same song instead. Migration 013.
- The website's heartbeats and progress reports say "playing" for a song that is still loading and set to play, so a heartbeat sent in that moment can't pause it.
- **Coming back online twice in a row keeps the list's own order.** The player state now includes each queue entry's place in its list (`o`), so the next handoff sends it back and Shuffle off still restores the list after a second reconnect.
- **Shortening a long queue that repeats songs keeps the right entries.** When a handed-over queue was longer than the queue limit, the server found the window's place by searching for the first matching run of songs, which in a repeating list (A, B, A, B...) was often the wrong one, so the picked entry, the songs added by hand and the list places came from the wrong part. The offset now comes from the picked index.

### Fixed (Dec 21, Songs for Android 1.7.5)
- **Play on a list of 500 songs in the app sends all 500.** The app still sent only 450 songs from the picked one (the website was fixed in 1.7.4). It now uses the website's rule: up to 50 songs before the picked one, and the rest of the 500 filled from the list (`SyncMath.playWindow`). App 1.7.5, versionCode 15.

### Fixed (Dec 21, web playback after the 1.7.4 audit)
- **Pause during a slow song lookup now sticks.** Pressing Pause while a song was still being found (a downloaded song read slowly from the browser cache, or a slow address lookup) could leave the song starting once found, with the controls showing Play. The player now passes on the latest Play or Pause even while the song is still loading, not only once its audio has started.
- **A song queued twice in a row no longer leaves the server on the wrong copy.** When the first of two consecutive copies ended, the website reported the second copy as the one that finished, so the server stayed on the first copy while the player had moved on. It now reports the copy that actually ended and the one it moved to; Repeat One is unchanged.

### Fixed (Dec 20, updating to the server-built website)
- **An update no longer fails its health check while the website is built for the first time.** Until the first build finishes, the site answered with a "getting ready" page and status 503, so deploy tools that check the site undid a working update (the first build downloads Node and can take a few minutes). That page now answers 200 (with `no-store`), says what step the build is on or why it failed, and `/api/health` reports `"site": "building"` or `"ready"`. Later updates keep serving the last build while the next one is made, so this page shows only on the first start.

### Changed (Dec 20, the server builds the website)
- **The built website is no longer kept in git.** `dist/` is gone from the repository and ignored. Songs builds the website itself from `frontend/` whenever the sources change (checked at start and every 30 s, by a hash of the sources), in the helpers process under its own lock, so several gunicorn workers build it once. It uses the server's Node 20+ if there is one; otherwise it downloads Node 24.24.0 (22.21.1 on 32-bit ARM) once into the data folder and checks it against a pinned SHA-256. A new build goes live only when it finishes, so a failed build keeps the last good one; the newest two builds are kept in `<data>/site/builds/`. Admin, Dashboard has a Website card with the state, the Node used, the build log and a Rebuild button (`GET /api/admin/site`, `POST /api/admin/site/rebuild`). Until the first build finishes the site shows a short page that refreshes itself. `python sitebuild.py` builds in the foreground. Why: every two changes that touched the website clashed in git, and a merged built copy never matched the merged sources.

### Fixed (Dec 20, several server processes)
- **Downloads no longer stop when a gunicorn worker ends.** Navidrome and Downtify now run under one small helpers process (`python -m helpers_main`) that the first worker starts in its own session. A worker that exits, times out or is recycled leaves it running, so a download carries on; it stops with the Songs service. Every worker shows the same status, log and queue on the Admin pages, and Restart, sync and set-up work from any worker. Nothing changes in the service file. `GSONGS_HELPERS_INLINE=1` keeps the old way.
- A worker that starts no longer puts other workers' running upload jobs back in the queue; only jobs with no sign of life for 3 minutes are requeued.

### Added (Dec 20, Jam, waveform, 10-second buttons, recent searches; app 1.5.0)
- **Jam (listen together).** Start a Jam from the player and share its 6-letter code or invite link (`/jam/<CODE>`); friends who join hear the same song at the same moment on their own devices. The host can let everyone control playback; otherwise guests can still add songs, and a guest who taps a song adds it to the Jam's queue. Each song moves on once when it ends, devices that drift more than 2 s are put back in step, and the host role passes on when the host leaves. Up to 12 people per Jam. Website: Jam button in the player and full-screen player, a "Jam · CODE" pill, and the invite page. App: the same sheet, plus `songs://jam/<CODE>` and `https://songs.abinaavk.com/jam/<CODE>` links.
- **Waveform seek bar.** The full-screen player shows the song's loud and quiet parts as 80 bars you can tap or drag. The server reads each song once with ffmpeg (decoded in memory, nothing converted or stored but the numbers) and keeps the result in `track_waveforms`. Without ffmpeg the plain bar stays.
- **Back and forward 10 seconds** buttons beside play, on the website and in the app.
- **Recent searches** on the Search page (last 8, remove one or clear all), shared between the website and the app through the settings blob (`recentSearches`).
- **Several server processes.** Realtime events are now shared between processes through SQLite (`realtime_events`), so devices and Jam members whose streams land in different gunicorn workers still see each other. Jams live in SQLite too.
- `GET/POST /api/jam`, `POST /api/jam/join`, `/api/jam/leave`, `/api/jam/control`, `GET /api/tracks/<id>/waveform`, and a `jam` event on `/api/realtime`. Migration 009.

### Changed (Dec 20, Add songs review)
- Songs waiting in Add songs show their place in line ("Number 7 in line"). Downtify downloads 3 songs at a time, so a long playlist waits its turn; after a restart, Downtify picks its line back up within a few seconds.
- A song that is in several playlists is added once: songs already waiting or downloading are skipped (same Spotify song, or the same title by the same artist at the same length), and the page says how many. A finished download is checked against the library once more before it is added, so a song that arrived another way meanwhile is not added twice.
- Downtify's log in Admin now says when Songs started or stopped Downtify and why (Restart pressed, Downtify turned off, yt-dlp updated, Songs stopping, or the Songs process running it ended). Restart Downtify asks first while songs are downloading, because it stops them. Songs never stops Downtify because a download failed.
- The daily yt-dlp update also waits until Downtify itself has nothing left to download.

### Added (Dec 20, Recheck songs)
- **Admin > Recheck songs** finds songs that are in the library more than once: the same file, the same sound, the same ISRC, the same song from Add songs, or the same title by the same artist at the same length (romanised spellings count as the same). It shows each group, which copy stays and why the others go, and removes the ticked ones with one button. The copy that stays is the published one with the better sound and more details; it takes over the others' likes, playlist places, plays, queue places and any cover, lyrics, album or year it lacked. Removed copies leave Navidrome too, and can be restored from Tracks for 30 days before their files are deleted.

### Changed (Dec 20, Add songs)
- **Fewer "Could not find a YouTube match" failures.** When Downtify finds no match, Songs searches again with simpler words: the title without ' - From "Film"' and brackets, the main artist only, and the film name. It tries YouTube Music first, then plain YouTube, compares titles loosely (romanised spellings such as Ponaal / Ponal and Vandhu / Vanthu count as the same), checks the length, skips karaoke, remixes and covers, and hands Downtify the video it found. A song fails only after all of that, with a message that says to paste a YouTube link instead.
- **Songs already in the library are skipped.** A song with the same ISRC, one added from Downtify before, or the same title by the same artist with about the same length is listed as "In library" and not downloaded again.
- **Downloads survive a restart.** If Songs or Downtify restarts in the middle of an import, the unfinished songs go back to Downtify by themselves (up to 3 times) instead of staying on Downloading.
- **yt-dlp stays current.** Once a day, while nothing is downloading, Songs checks PyPI and upgrades yt-dlp inside Downtify when a newer release is out, then restarts Downtify. `GSONGS_YTDLP_UPDATE=0` turns this off. Add songs shows the yt-dlp version.
- On Add songs, the status badge no longer wraps, a download shows a moving bar while Downtify looks for the song and its percentage while it downloads, and a long message can be tapped to read in full.

### Fixed (Dec 20, Downtify sign-in)
- After the many-process start-up, Downtify could refuse Songs' saved token, so Find said "Downtify refused Songs' token" and pointed to a button that did not exist. Songs now signs in to Downtify again by itself and repeats the request. If the saved password no longer works either, Songs resets Downtify's own account database (kept as `data/downtify/data-before-reset-<time>`) and sets Downtify up afresh; the library, the list of added songs and Downtify's downloads are not touched. A busy or rate-limited Downtify is never reset.
- Admin > Add songs now always has a Downtify card with **Set up Downtify again**, **Restart Downtify** and Downtify's log, in every server process.

### Fixed (Dec 20, Navidrome and Downtify)
- With several server processes (gunicorn workers), each started its own Downtify and Navidrome, so all but one failed on "address already in use" in a loop. Now only one process runs them (a lock in the data folder) and the others use them; if that process ends, another takes over.
- A copy left running by an earlier start is stopped before starting again; a port held by some other program is named on the Admin page instead of looping. Helpers run in their own process group and the whole group is stopped. After 5 crashes in a row at start, Songs stops trying until Restart.
- The Navidrome web player link (`/navidrome/`) opened the site's "Page not found".
- Errors from Downtify or Navidrome no longer show as "The server can't be reached".

### Added (Dec 20, Navidrome and Downtify inside Songs)
- **Other music apps.** Songs now runs Navidrome itself, so Subsonic apps (Symfonium, Feishin, Tempo, DSub and others) can play the library. There is still one service to run: on its first start Songs downloads Navidrome 0.65.0 from Navidrome's GitHub releases, checks it against a SHA-256 pinned in `bundled.py`, and starts it on 127.0.0.1. It stops with Songs and restarts if it stops. Apps use the server address `https://songs.abinaavk.com/navidrome`; Songs serves Navidrome there, so no new tunnel or port is needed.
- Every published song gets a hard link in Navidrome's folder (no extra disk space) within a minute of a change, and Songs writes its tidied names into the file's tags so other apps show the same names. Admin > Settings can turn the tag writing off.
- Account > Other music apps (site) and Settings > Other music apps (app 1.3.0) give a listener a username and a password made only for those apps. Admin > Navidrome shows status, the library count, and the accounts, and can remove one. Accounts of disabled or removed users are removed from Navidrome on their own. The Navidrome web player at `/navidrome` opens already signed in for Songs users who have an account.
- **Admin > Add songs.** Songs also runs Downtify (3.16.1, installed once from a pinned commit with uv, plus Deno for YouTube). Search by name or paste a Spotify, YouTube Music, Deezer or SoundCloud link, tick songs, confirm the rights, and Songs downloads them and adds them through the normal upload pipeline (tags, cover, lyrics, duplicate check). The source audio is kept as it is, with no re-encoding. Downtify is only reachable from Songs itself.
- Admin > Settings has switches for both parts. `GSONGS_NAVIDROME=0` or `GSONGS_DOWNTIFY=0` turns one off for good; `GSONGS_NAVIDROME_PORT` (4533) and `GSONGS_DOWNTIFY_PORT` (8766) move their local ports.

### Added (Dec 19, Android app)
- **Songs for Android** (`android/`): a native Kotlin app with Android's own player. It plays in the background with lock screen, notification and Bluetooth controls, switches devices with the website, downloads songs for offline, uploads and contributes songs (also by sharing files to it), and has playlists, likes, synced lyrics, the queue, autoplay, a sleep timer, stats and activity. Same four tabs and account button as the website. See android/README.md.
- **App updates from your own server.** CI signs each new version and commits it to `android/release/`; after the usual pull and restart, `GET /api/app/android` offers it to signed-in apps, which check the file and its signing key before Android installs it.
- **Google sign-in for the app** through the phone's browser: `/api/auth/app/start`, `/api/auth/app/done` and `/api/auth/app/exchange` hand a one-time code back to the app (PKCE, two minutes, single use).
- `GET /api/auth/config` now reports `api_version` and the Android version this server holds, so the app can tell when the server or the app needs an update. Sessions from the app are named "Songs app on Android".





### Changed (Dec 19, later)
- Phones: the bottom bar has four tabs, Home, Search, Library and Downloads, the same places as the top bar. The You tab is gone: Account, Settings, Stats and the rest open from the round account button at the top right, which was already there.
- Library shows what is on this device: Library > Playlists has a Downloaded card that opens Downloads.
- Offline, songs that aren't downloaded are grayed out wherever songs are listed (Library, All songs, albums, playlists), because they can't play without a connection. Online, every song looks normal.
- Offline, Library opens on Songs and lists the downloaded songs, instead of an error.

### Added (Dec 19)
- **Tidy song names.** Uploads named like videos come out clean: "Tesher - Jalebi Baby (Official Music Video)" becomes Jalebi Baby by Tesher, "SEETI MAAR Full VideoSong" becomes Seeti Maar, and "Selfie Pulla Full Video Song | Kaththi | Vijay" becomes Selfie Pulla on the album Kaththi. Tags in the file and anything typed at upload are kept. Admin > Settings > Song names turns it off, and "Tidy names of songs already here" shows the changes for the existing library to tick and apply. Names split as "Artist - Song" start unticked there, because film songs are often named "Film - Song".
- **Missing details from MusicBrainz.** After each upload (and after tidying), a background job looks up a missing album, year and cover on MusicBrainz and Cover Art Archive. It accepts only a close match, fills only empty fields, waits behind uploads, and does nothing when the server is offline. When "Film - Song" was read as artist and song, the lookup moves the film to the album and fills in the real artist. Switch it off in Admin > Settings > Song names.
- **Autoplay.** When the last song in the queue starts, Songs adds 10 similar songs after it (same artists, genres or album first, then others, leaving out songs heard in the last three hours), so music keeps going and the next song still starts without a gap. They are marked "Autoplay" in Up next, and songs you add to the queue go before them. Turn it off in Settings > Playback > Autoplay. Repeat turns it off for that queue.

### Fixed (full check, Dec 19)
- Phones: the Back button now closes what is open on top (the song menu, a dialog, the queue sheet, the full-screen player) one layer at a time, instead of leaving the page or closing the installed app.
- Phones: song lists give the title more room. The heart button moved into the song menu ("Save to Liked Songs"), and a small heart still marks liked songs.
- A public playlist's own cover image now shows for other listeners; it used to fall back to the first song's cover or a blank square.
- The automatic reload after a server update now waits while files are uploading or saving for offline, or a dialog is open, and offers a Reload button instead.
- Every read and write in the server API was tried with malformed input (wrong types, huge or negative numbers, empty bodies) as a listener and as an admin: none caused a server error.

### Fixed (phone layout)
- The song menu (the three dots, or a long press) opens as a sheet along the bottom of the screen on phones, with the song's name at the top and a dimmed page behind it. It used to pop up next to the button and could be cut off at the bottom or right edge of the screen. On computers it still opens by the button, now kept 8px inside the window.
- Dark theme on phones: the thin square outline around the floating player is gone; the outline now follows the player's rounded corners.
- An installed Songs app now picks up a server update on its own: when it comes back to the screen it checks for a new version and reloads if nothing is playing, or shows a Reload button if a song is playing on that device.

### Added
- **All songs on Home.** A "Your playlists" row at the top of Home holds an **All songs** playlist with every published song, next to Liked Songs. Its count and covers are worked out each time Home loads, so new uploads join and removed songs drop out on their own. Tap it for the All songs page (A to Z, with Play and Shuffle), or press its play button. It is also the first card in Library > Playlists.
- Playing a list longer than the queue limit (2,000 songs by default, Admin > Settings) now starts the song you picked, with the queue trimmed around it, instead of cutting the list off at the first 2,000.
- **Install as an app.** An Install button in the header (and in Settings > App) installs Songs in one tap where the browser allows it: Chrome and Edge on Android, Windows, macOS and Linux. On iPhone and iPad, Firefox on Android and Safari on the Mac, Settings > App and "Install app" in the account menu show the steps for that browser. Once installed, the button goes away.
- The manifest now has an id, a Downloads shortcut and short names for every shortcut, and is served as `application/manifest+json`.

### Fixed
- Tapping a song in an album whose songs have no track numbers now plays that song. The page listed them A to Z but the queue used upload order, so a different song started.
- Smart playlists sorted "random" now keep one order for the day. Each page load and each play used to shuffle again, so the song you tapped was not the one that played, and Up next didn't match the page.
- Shuffle buttons (Shuffle all on Home, the On air card and All songs; artist, mix, Liked Songs and genre pages) now start on a random song in one step. "Shuffle all" used to start with the first song A to Z every time, and while offline it failed with an error. The artist Shuffle now covers every song by the artist, not only the ten popular ones.
- Phones and tablets now show as phones in the device list. The app reported "phone", "tablet" and "computer", which the server didn't know, so every device was saved as "other" and shown as a laptop.
- Coming back online no longer reshuffles the queue that was playing offline.
- Changing the volume of this device from another device now applies at once, not only on the next update.
- If the active device went silent, a progress report from another device now tells every screen that playback paused.
- Importing a data export with a broken smart-playlist rule no longer breaks the playlists list for good; that playlist is skipped. Imports also respect the 500-playlist limit.
- Songs with the same title in a genre or Liked Songs now keep the same order on the page and in the queue.
- Songs no longer jump back to the previous song after one ends on its own. The device told the server about the new song instead of the one that finished, so the server ignored it, kept the old song and then sent it back to every device. The device now reports the song that finished and which queue entry it moved to, and the server follows it.
- Shuffle: the order shown in Up next is now the order that plays. The app used to shuffle a second time on top of the server's shuffled queue.
- Pausing or seeking back in the last moment of a song no longer jumps to the next song anyway.
- If the next song fails to load early, the player no longer gets stuck at the end of the current one; it starts the next song fresh.
- Skipping quickly no longer applies a saved position from one song to the song that replaced it.
- A pause made by the phone or computer (unplugging headphones, a call, a Bluetooth button, the lock screen) now reaches the server, so the song doesn't restart or keep showing as playing on other devices. The lock screen and notification play/pause button now match the player.
- iPhone and Android: the first tap now unlocks both audio players, so songs after the first one (gapless and crossfade) start in the background too.
- A song this browser can't play (for example Apple Lossless or AIFF in Chrome) or whose file is missing on the server is now skipped at once with a message that says why, instead of three slow retries. If many songs in a row fail, playback stops with a message. Being signed out mid-song now says so.
- A downloaded song that is playing offline is no longer cut off when many other downloads are opened.
- Phones: dragging the seek bar now always moves the song.
- The app's offline cache is now `songs-shell-v6`; it installs even if one file can't be fetched.

### Changed
- Renamed from Gaia Songs to **Songs**; it is no longer part of the Gaia family. The app title, logo, install name, PWA name, page titles, emails, the agent API docs, the yearly recap (now "Songs Wrapped") and the export file name (`songs-export-*.json`) use the new name. The repository is now https://github.com/abinaavk/songs.
- The app's offline cache is now `songs-shell-v5`; the old `gs-shell-*` cache is removed on update. Downloaded songs are kept.
- The browser tab icon and the install icons now show the same little radio as the logo inside the app, cream on dark brown like the dark-theme header (the old leaf icon is gone). The install splash screen is dark brown to match, and the empty "nothing playing" picture on Home uses the same radio.
- The icon links now carry a version (`?v=5`) and icons and the manifest are served with `no-cache`, so browsers pick up a new icon straight away. Added `favicon.ico`, a 32px PNG favicon and a square 180px Apple touch icon.
- Unchanged so existing installs keep working: the `songs.gaiasentinel.online` address, the `gaia-songs` systemd unit, `/opt/gaia-songs`, `/var/lib/gaia-songs`, `/etc/gaia-songs.env`, the `gaia` service user, `GSONGS_*` settings, the `gaia.db` database file, the `gs_session` cookie, the `X-Request: GaiaSongs` header and the `gaia-songs-export` format inside export files (older exports still import).

## [1.1.0] - 2026-12-14

### Changed
- New look, after the "Echo" design: warm paper and brown ink with radio orange, mustard and pine teal, Fraunces titles and Work Sans text (both served by the app itself). The library sidebar is gone: a header carries the logo, search and section pills (Home, Library, Downloads); pages sit beside an **On air** card with the playing song, Up next, lyrics and credits; the player floats along the bottom. Album, playlist and artist pages open with a coloured band holding the cover and the main actions. Missing artwork shows a sunburst with initials instead of a grey square. A dark theme in the same palette.
- Phones: a compact floating player above a five-tab bar (Home, Search, Library, Downloads, You); the queue opens as a sheet; the full-screen player keeps the volume slider (needed when the phone is a remote).
- Light is the default theme. Accent colours from the old look move to radio orange.

### Added
- Downloads page: every song saved on the device, storage used, filter, Play all, Shuffle, Remove all, and downloads in progress.
- Download buttons on albums, playlists, mixes, artists' popular songs and Liked Songs, with progress (also in the header) and cancel; "Download the rest" when some are saved; a marker on saved songs.
- Offline listening that works: with no connection the app opens with the last account used on this device and plays downloaded songs from a local queue (play, pause, next, previous, seek, shuffle, repeat, queue). When the connection returns the queue and position are handed to the server and playback carries on.
- The service worker caches the whole app (scripts, styles, fonts) on install, so a fresh install opens offline.
- Save files: "Save file to this device" on any song, and albums, playlists and Liked Songs as a ZIP, named "Artist - Title". Admin > Settings can turn this off for listeners.
- Shuffle buttons on album, playlist, mix, artist and Liked Songs pages; "Shuffle all songs" when nothing is playing; G then D goes to Downloads.

### Fixed
- The server ran out of threads with a few devices open (each keeps a live-update stream), freezing the site. It now uses 64 threads by default (`GSONGS_THREADS`).
- Songs uploaded without an artist tag produced empty links to `/artist/null`; they now read "Unknown artist".
- Accessibility: progress bars in Admin > Jobs have names, sideways-scrolling tables can be reached with the keyboard, the Devices button's name matches its label, and anything scrolled into view stops clear of the floating player.
- Browser tests no longer stop half way (the test server lifted the sign-up limit) and no longer depend on upload order.

### Earlier changes in this release
- Uploads are no longer converted. Each song is stored exactly as uploaded, its tags, cover and volume level are read with mutagen, and it plays within a second. A 5.5-minute song used to take about 23 seconds of ffmpeg work on 4 cores; now it takes well under one. Streams use the uploaded file with range requests.
- Conversion with ffmpeg is now an opt-in setting for stronger servers (Admin > Settings > Audio files > Convert uploads with ffmpeg). While it is off, the streaming quality setting and the Reconvert buttons are hidden, and ffmpeg is not needed at all.
- Familiar layout, drawn from scratch with Gaia Songs' own colours and icons: a near-black canvas, flat player bar, a Now playing side panel on PC (cover, artist, credits, next in queue) beside the queue, filter chips on Home, and a flat bottom tab bar on phones.

### Added
- Contract test that checks every API path the web app calls exists on the server with the method it uses, and an end-to-end API test of a listener's whole journey (upload, publish, home, search, album and artist, stream, queue, playlists, liked songs) on a server without ffmpeg.
- Contributors can upload several songs at once, by drag and drop or the phone's file picker. Each file is sent in resumable 5 MB chunks that start right away, survive dropped connections and continue after a page reload. Title and artist are optional per file; album, genres and rights apply to the whole batch.
- Shared chunked upload API at `/api/uploads` for every signed-in user, plus `POST /api/contribute/uploads/<id>/complete`.
- Files are checked for type and size before uploading, and the screen stays awake while uploads run.
- "Auto" streaming quality: Low with Data Saver or a slow link, Normal on mobile data, High otherwise.
- Phone gestures: swipe the mini player left or right to change track and up to open the full player; swipe down to close it.
- New look for phone and PC. The colours of the song that is playing now tint the player, the queue, page headers and the full player. Dark and light themes have their own palette instead of copying Spotify's greys.
- Phone: a floating four-tab bar (Home, Search, Library, You), a floating mini player, a full player you can scroll down to the lyrics, and the queue as a sheet over the full player.
- Tablets and the collapsed sidebar use a navigation rail with labels.
- Shortcuts: 0 to 9 jump through the track, [ collapses or expands the sidebar.
- The admin dashboard opens on what needs your attention (drafts to publish, contributions to review, failed jobs), and admin settings use plain labels grouped by topic.

### Fixed
- Uploads show what the server is doing and how far it has got ("Converting · 52%") instead of a bar stuck at a tenth.
- A processing job that stops making progress is noticed: ffmpeg that goes silent for two minutes is stopped, a job whose worker died is tried again up to three times, and then it fails with a reason. Stuck and failed uploads have a Try again button, and the uploaded file is kept for a week so a retry works.
- The server log now says when each job starts, how long each step took, and why a job failed, and warns at start-up when ffmpeg is missing.
- Songs that finish as drafts because the rights box was not ticked publish themselves as soon as it is ticked, and the rights box is highlighted until then.
- Songs an admin uploads now go live. The upload page has one "Details for these uploads" box where you tick the rights confirmation once for the batch, and each song publishes itself as soon as it finishes processing. Before, every upload stayed a hidden draft, so listeners saw an empty library.
- "Publish all" now says how many songs were published and why the rest were not, instead of reporting success when every publish failed. Publishing a song without the rights box ticked opens its editor instead of failing quietly.
- Pressing play plays on the device you are using. Before, it could send the song to another tab or phone that was no longer open.
- Two tabs in the same browser no longer share one player, so a song no longer plays twice.
- The player no longer stops working after many sign-ins: devices not seen for two weeks are forgotten, and a full device list makes room for the new tab.
- Drafts show a "Not published" tag in the admin track list.

### Changed
- Upload chunks are streamed to disk in small pieces instead of being read into memory whole, with per-chunk and per-user limits.
- Large cover images are decoded at reduced size, so a 50 megapixel JPEG no longer needs hundreds of MB of RAM.
- Offline downloads stream straight into browser storage, and at most four offline songs are kept unpacked in memory at once.
- The per-track transcode locks no longer grow forever.

## [1.0.0] - 2026-12-10
Initial release.

### Added
- Self-hosted music library: albums, artists, genres, playlists (including smart playlists), likes, lyrics (plain and synced LRC), full-text search.
- Chunked, resumable admin uploads with background ffmpeg conversion (AAC main file; optional original, Opus, FLAC), cover extraction and loudness analysis.
- `/contribute`: any signed-in user can submit a track with rights information; admins review and approve or reject before it is published.
- Accounts: email and password (argon2), optional Google sign-in, invites, password reset, per-device sessions.
- Spotify-Connect-style multi-device playback: one active device, other devices act as remotes (play, pause, seek, volume, queue, transfer) over Server-Sent Events.
- Personal activity log, listening stats and a yearly Wrapped summary; admin-wide activity and audit log.
- Agent API (`/api/v1`) with scoped bearer tokens.
- Installable PWA, media-session controls, keyboard shortcuts.
- `install.py` one-step installer, systemd unit, nginx and cloudflared examples.
