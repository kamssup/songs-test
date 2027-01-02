# Songs for Windows

A small Windows app (Tauri 2, WebView2) that opens the Songs website in its own window. Everything comes from the
server, so the app needs no update when the website changes.

- **Sign-in with Google** happens in the computer's browser (Google refuses app windows). The website starts the
  Android app's sign-in (`/api/auth/app/start?scheme=songs-desktop`), the window opens it in the browser, and the
  browser hands back `songs-desktop://auth?code=...`. See `src-tauri/src/main.rs` and `frontend/src/lib/desktop.js`.
- **Other sites** (the Gaia Store, mail links) open in the browser.
- **Windows media controls and media keys** (`src-tauri/src/media.rs`), with the song's cover. `src/bridge.js` runs
  before the website's scripts and passes on what the website tells the Media Session API (song, cover, playing,
  position, and whether sound comes out of this window); presses come back to the website's own handlers. WebView2's
  own media keys are off (`HardwareMediaKeyHandling`) so Windows shows one Songs entry, not two. The website may call
  only that one command (`now_playing`, `capabilities/site.json`).
- **Tray icon**: what's playing, play or pause, next, previous, Open Songs, Start with Windows (starts in the tray),
  Quit. Closing the window while a song plays here keeps it playing in the tray; otherwise closing quits. Hidden and
  silent, WebView2 is asked for less memory.
- **Offline**: when the website can't load at all, `web/offline.html` says so and opens Songs again when the
  connection is back. (With the website kept offline by its service worker, downloaded songs still play.)
- The window's size and place are kept. Songs may start without a click in the window (`--autoplay-policy`), so
  sending playback here from the phone just plays.
- The website knows it is inside the app from `window.__SONGS_DESKTOP__` (device name "Songs app on Windows", no
  Cast button, no "Install app", no Windows download link).
- `SONGS_URL=http://127.0.0.1:8765/` points a build at another Songs server for testing.

## Self-test on Windows

CI runs the built app once on the Windows machine (`SONGS_SELFTEST=<log>`, `SONGS_URL=http://127.0.0.1:8765/` serving
`test/index.html`). It checks the media controls, the cover, closing to the tray, play and pause from Windows, the
memory hint and the offline page, and saves two screenshots and the log as the `songs-windows-selftest` artifact.

## Build and publish

CI builds it on Windows (`.github/workflows/desktop.yml`, runs on kamssup/songs-test) for every change under
`desktop/`. To publish a new version:

1. Bump `version` in `src-tauri/tauri.conf.json` (and `package.json`, `src-tauri/Cargo.toml`).
2. Let CI build it, download the `songs-windows` artifact, and commit its `Songs-Setup.exe` and `latest.json` to
   `desktop/release/`.
3. After the merge and deploy, the website offers it at `/download/windows` (Settings > App, the account menu, the
   Install dialog and the sign-in page, on Windows).

The installer is not code-signed, so Windows SmartScreen asks "Windows protected your PC" the first time: More info,
then Run anyway. Icons come from `npm run icons` (the website's 512 px icon).
