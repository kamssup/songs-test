# Songs for Windows

A small Windows app (Tauri 2, WebView2) that opens the Songs website in its own window. Everything comes from the
server, so the app needs no update when the website changes.

- **Sign-in with Google** happens in the computer's browser (Google refuses app windows). The website starts the
  Android app's sign-in (`/api/auth/app/start?scheme=songs-desktop`), the window opens it in the browser, and the
  browser hands back `songs-desktop://auth?code=...`. See `src-tauri/src/main.rs` and `frontend/src/lib/desktop.js`.
- **Other sites** (the Gaia Store, mail links) open in the browser.
- The website knows it is inside the app from `window.__SONGS_DESKTOP__` (device name "Songs app on Windows", no
  Cast button, no "Install app", no Windows download link).
- `SONGS_URL=http://127.0.0.1:8765/` points a build at another Songs server for testing.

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
