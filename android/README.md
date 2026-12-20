# Songs for Android

A native Android app for your Songs server, written in Kotlin with Jetpack Compose and Android's own media player
(Media3/ExoPlayer). It looks and works like the website: Home, Search, Library and Downloads tabs, the account menu
at the top right, the same "Echo" colours and fonts.

- Plays in the background with lock screen, notification, Bluetooth and headphone controls.
- One-tap device switching with the website (the server decides which device plays, like before).
- Offline downloads that play with no connection; Library grays out songs that aren't on the phone.
- Uploads (admins) and contributions (everyone else), also by sharing audio files to Songs from other apps.
- Playlists, likes, lyrics (synced), queue, autoplay, sleep timer, stats and activity.
- Jam: listen together with a 6-letter code or an invite link (`https://YOUR-SERVER/jam/CODE` or `songs://jam/CODE`).
- A waveform seek bar (when the server has ffmpeg), 10-second back and forward buttons, and recent searches shared with
  the website.
- Updates itself from your own server.

Requires Android 8.0 or newer.

## Installing it the first time

1. Set up the signing key once (below), merge the pull request that publishes a version, then on the server:
   `cd /opt/gaia-songs && git pull && sudo systemctl restart gaia-songs`.
2. On the phone, open the website in Chrome and sign in, then open
   `https://YOUR-SERVER/api/app/android/songs.apk`. Chrome downloads `Songs-<version>.apk`.
3. Open the download. Android asks to allow installing from Chrome once; allow it and install.
4. Open Songs, type your server address, and sign in.

Test builds: every CI run also makes `Songs-test.apk` (in the run's "songs-android-apks" artifact). It is called
"Songs (test)", installs next to the real app, and never updates itself.

## How updates work

```
 you bump versionCode ─► pull request ─► GitHub builds + signs the APK ─► commits it to android/release/
                                                                                 │
 phones: "Songs 1.1 is ready" ◄── GET /api/app/android ◄── server ◄── git pull + restart (as now)
        └─ tap Update ─► download from your server ─► check size, SHA-256 and signing key ─► Android installs it
```

- **Where updates come from:** your Songs server, not GitHub. The repository is private, so the app can't download
  from GitHub Releases without a password. The APK lives in `android/release/` (outside `dist/`), and only signed-in
  people can download it.
- **When the app checks:** each time it opens (at most every 6 hours), and from Settings > Check now. You can turn
  the automatic check off in Settings.
- **Installing:** the app checks the file's size and SHA-256 against `latest.json`, and that it's signed with the same
  key as the installed app, before handing it to Android. The first update asks once to "Allow from this source".
  Downloads, sign-in and settings are kept.
- **Releasing a new version:** set the version and What's new in `release.json` at the top of the repo (the server and
  website read it too), raise `versionCode` in `android/app/version.properties`, and open a pull request. CI builds and publishes it.

## The signing key (once, ever)

Android installs an update over the old app only when both were signed with the same key. Make it once:

```
python android/scripts/make_signing_key.py
```

It writes `songs-release.p12` and its password, and prints the two GitHub secrets to add
(repository Settings > Secrets and variables > Actions):

| Secret | Value |
| --- | --- |
| `SONGS_KEYSTORE_B64` | the base64 text the script wrote |
| `SONGS_KEYSTORE_PASSWORD` | the password the script wrote |

Keep `songs-release.p12` and its password somewhere safe (a password manager is ideal). Never commit them. If the
key is lost, a new one works only after uninstalling the old app on each phone (which deletes its downloads).
CI also records the key's fingerprint in `android/release/signing-cert.sha256` and refuses to publish an APK signed
with any other key.

## Staying in step with the server

- The app and server live in this one repository, so a feature that needs both changes both in one pull request.
- `GET /api/auth/config` reports `api_version` (`routes/app_android.py` `API_VERSION`). The app needs at least
  `Compat.MIN_SERVER_API` (`android/core/.../Util.kt`). With an older server, music still plays and the app says
  the server needs an update for app updates and Google sign-in.
- `minSupportedVersionCode` in `version.properties` (published as `min_version_code`) is the oldest app the server
  still supports. Raise it only when old apps would break; they then ask to update.
- The app ignores fields it doesn't know and fills in missing ones, so adding fields to the API never breaks it.
- The core's live tests (`android/core/src/test/.../LiveServerTest.kt`) run the app's API client and device sync
  against a real server in CI, so an API change that would break the app fails the build.

## Building it yourself

The `core` module (API client, models, device sync, offline queue, uploads, update rules) is plain Kotlin:

```
cd android
./gradlew -Psongs.coreOnly=true :core:test                       # unit tests
SONGS_TEST_URL=http://127.0.0.1:8765/ ./gradlew -Psongs.coreOnly=true :core:test   # plus live tests
```

(start a test server with `python scripts/e2e_server.py --port 8765`). The app needs the Android SDK:
`./gradlew :app:assembleDebug`.

## Layout

| Path | What |
| --- | --- |
| `core/` | Kotlin only: `Api.kt` (HTTP + cookies), `Models.kt`, `PlayerSync.kt` (port of `frontend/src/player/sync.js`), `SyncMath.kt`, `Util.kt` (lyrics, formatting, uploads, version rules) |
| `app/src/main/kotlin/.../playback` | ExoPlayer engine (gapless: the next song is always queued), media session service |
| `app/.../download` | Media3 downloads into a private cache keyed by song id |
| `app/.../upload` | Resumable chunked uploads in WorkManager (keep going with the app closed) |
| `app/.../update` | Self-updater (download, verify, PackageInstaller) |
| `app/.../ui` | Compose screens |
| `release/` | Published APK, `latest.json` and the signing key fingerprint (written by CI) |
