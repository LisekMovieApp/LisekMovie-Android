<p align="center">
  <img src="docs/assets/github/banner.webp" alt="LisekMovie for Android and Android TV" width="100%" />
</p>

<h1 align="center">LisekMovie for Android</h1>

<p align="center">
  <strong>Your films, series, music and books — on your phone and your TV.</strong><br />
  Native client for a self-hosted LisekMovie server: Kotlin · Jetpack Compose · Media3 · one APK for phones, tablets and Android TV
</p>

<p align="center">
  <a href="https://github.com/LisekMovieApp/LisekMovie-Android/releases"><img alt="Latest release" src="https://img.shields.io/github/v/release/LisekMovieApp/LisekMovie-Android?sort=semver&label=release&color=bda24d" /></a>
  <a href="https://github.com/LisekMovieApp/LisekMovie-Android/actions"><img alt="CI" src="https://img.shields.io/github/actions/workflow/status/LisekMovieApp/LisekMovie-Android/ci.yml?branch=main&label=CI" /></a>
  <img alt="Kotlin" src="https://img.shields.io/badge/Kotlin-2.2-7f52ff?logo=kotlin&logoColor=white" />
  <img alt="Jetpack Compose" src="https://img.shields.io/badge/Jetpack-Compose-4285f4?logo=jetpackcompose&logoColor=white" />
  <img alt="Media3" src="https://img.shields.io/badge/Media3-1.8-555" />
  <img alt="Android" src="https://img.shields.io/badge/Android-7.0%2B%20(API%2024)-34a853?logo=android&logoColor=white" />
  <img alt="Platforms" src="https://img.shields.io/badge/platform-Phone%20·%20Android%20TV-555" />
  <a href="LICENSE"><img alt="License" src="https://img.shields.io/badge/license-MIT-555" /></a>
</p>

<p align="center">
  <a href="#download">Download</a> ·
  <a href="#what-works-in-030">What works</a> ·
  <a href="#build">Build</a> ·
  <a href="#releases--signing">Releases</a> ·
  <a href="#testing">Testing</a>
</p>

---

> [!NOTE]
> **Still in active development.** LisekMovie for Android is a work in progress: things change between versions and bugs can happen.
> If something does not work, use **Settings → Report a problem** in the app (on servers that accept reports) or [open an issue](https://github.com/LisekMovieApp/LisekMovie-Android/issues).

Thin client for a self-hosted [LisekMovie](https://github.com/LisekMovieApp/LisekMovie-app)
server, for phones, tablets and Android TV, in one APK. The server is the only source of
data; the app stores only the saved servers and the session tokens of each server.

**Status:** **0.6.0**: built by CI. 0.5.0 was tested in the Android 16 phone and TV emulators (see "Testing").

## Download

Get `LisekMovie-x.y.z.apk` from
[Releases](https://github.com/LisekMovieApp/LisekMovie-Android/releases).

- **Phone or tablet:** open the APK and allow installing from unknown sources when Android asks.
- **Android TV:** copy the APK on a USB stick, use the Downloader app, or run
  `adb install LisekMovie-x.y.z.apk`.

After that the app updates itself (see "In-app updates").

## What works in 0.6.0

- Server list: add (IP or name, with or without port, http/https, base path), edit, delete,
  online/offline and version, "connect to the last server automatically".
- Sign in per server; the session token is encrypted with the Android Keystore. Passwords
  are never stored. An expired session opens the login form again.
- Home like the web panel: hero with five titles in turn, continue watching, continue listening, continue reading,
  Top 10, recently added, recommended, popular.
- Library grid (films, series) with sorting, paging, an A–Z jump bar and a title filter;
  rows (recently added, collections, recommended, popular) and shuffle.
- Movie / series page: backdrop, poster, facts, play / resume / start over, stream picker
  (version, audio, subtitles), seasons and episodes, scenes, cast, collection, watched and
  favourite toggles.
- Music: albums, artists, tracks, genres, playlists, liked tracks; background playback with a media
  notification (Media3 MediaSessionService), queue, shuffle, repeat, likes, playlists, lyrics,
  mini player.
- Audiobooks: chapters, bookmarks, -15/+30 s, speed 0.75–2.5x, background playback, progress
  saved on the server.
- E-books and comics: EPUB, FB2, HTML and text reader (contents, themes, font size), comic
  pages, bookmarks with notes, coloured highlights in EPUB, place and notes saved with the same
  locators as the web reader; PDF and others open in the system viewer.
- Search, My list, person pages, collections, live TV with the programme guide.
- Player (Media3 ExoPlayer): direct play with seeking, HLS when the server transcodes,
  the web player's controls for touch and for a remote (double tap or Left/Right to jump 10 s),
  panels for audio, subtitles, quality, subtitle size and background, and speed, progress reports (`play`, `pause`, `seek`, heartbeat, `stop`, `ended`),
  next-episode countdown, seek-bar thumbnails (trickplay), Picture-in-Picture on phones,
  remote and media keys.
- Watch together: a room for a film or an episode, joined by code or link; play, pause and
  seeking are shared (needs the server's `syncplay` feature).
- Settings: account (picture, interface language, password change), update check and
  download (see "In-app updates"), app version.
- The administrator's panel for administrators, in the account menu, on phones and TV: the
  server's own panel opened inside the app, already signed in (needs the server's
  `panel_ticket` feature; an older server asks for the password). Closing it ends its session.
  Saving files from it (logs, exports) works after "Open in the browser".
- Search with voice input (microphone button, system search, the TV remote's voice key).
- Self-signed HTTPS servers: trust on first use with the SHA-256 fingerprint, pinned per
  server (see `docs/ADR-002-network-security.md`).
- Offline downloads (phones and tablets, not TV): download a film, an episode or a whole
  season (the server's original file, `POST /api/media/{id}/download-ticket`), resume broken
  downloads, Downloads page (also reachable from the server list and the "cannot connect"
  page), play without a connection with saved external subtitles, delete. The position
  watched offline goes back to the server when it can be reached again. Needs no server
  change; the server's "can download" setting per account is respected.
- Android TV: leanback launcher entry and banner, D-pad focus with a gold ring on every
  element, overscan-safe margins, "Play Next" entries for what you are watching and a
  "LisekMovie: Top 10" home screen channel.

Not yet: concerts, Quick Connect, Chromecast. See
`docs/UI_PARITY_ANDROID.md`.

## Build

Requirements: Android Studio (recent stable) or the Android SDK with platform 36, JDK 17+.

```
./gradlew assembleDebug          # app/build/outputs/apk/debug/app-debug.apk
./gradlew installDebug           # to a connected phone, TV or emulator (adb)
```

On Windows use `gradlew.bat`. The Gradle wrapper downloads Gradle 8.14.3 on first run.

Release builds need your own signing key. Keep it out of the repository (`*.jks` and
`keystore.properties` are git-ignored) and pass it from CI secrets.

## Releases / signing

Pushing a tag `v*` (for example `v0.1.0`) runs `.github/workflows/release.yml`. It builds
`assembleRelease`, signs it, and uploads `LisekMovie-<version>.apk` and `SHA256SUMS`
(`sha256sum` format) to the GitHub Release.

To publish a new version:

1. Raise `versionCode` by 1 and set `versionName` in `app/build.gradle.kts`.
2. Write the release notes in `docs/releases/v<versionName>.md` (see the earlier files: a bold
   first line, then `## Added`, `## Changed`, `## Fixed` as needed, and the closing "still in
   active development" note). They become the text of
   the GitHub Release; the workflow fails when the file is missing.
3. Commit and push, then push a tag `v<versionName>`. The tag must match `versionName`: the
   app compares its own version with the release tags.

### In-app updates

Like the desktop client, the app checks this repository's GitHub Releases at start and every
6 hours (Settings > "Check for updates at start"). It skips drafts, and pre-releases unless the
installed version is one. With "Download updates automatically" on, it downloads the APK to
`cache/updates` in the background, checks it against the release's `SHA256SUMS` and offers
"Install"; a file that does not match is deleted and never installed. Android's installer then
asks the user to confirm. The first time, Android also asks to allow "Install unknown apps" for
LisekMovie; the app explains this and opens that settings page.

Release builds refuse a release without `SHA256SUMS`. Debug builds accept one
(`BuildConfig.UPDATE_ALLOW_UNVERIFIED`), only to test against `v0.1.0`, which was published
before the checksums. An update installs over the old version only when both are signed with
the same key.
Every push to `main` and every pull request runs `.github/workflows/ci.yml`
(`./gradlew assembleDebug lint`).

The release job needs four repository secrets (Settings > Secrets and variables > Actions):

| Secret | Value |
|---|---|
| `ANDROID_KEYSTORE_BASE64` | the keystore file, base64-encoded |
| `ANDROID_KEYSTORE_PASSWORD` | the keystore password |
| `ANDROID_KEY_ALIAS` | the key alias, for example `lisekmovie` |
| `ANDROID_KEY_PASSWORD` | the key password |

The workflow decodes the keystore to a temporary file outside the repository and passes it
to Gradle in `ANDROID_KEYSTORE_FILE`. `app/build.gradle.kts` signs the release build only
when all four variables are set; otherwise the release APK is unsigned.

Create the key once, on your own computer, outside the repository folder:

```
keytool -genkeypair -v -keystore lisekmovie-release.jks -alias lisekmovie -keyalg RSA -keysize 4096 -validity 10000
```

Encode it for the secret (Linux/macOS: `base64 -w0 lisekmovie-release.jks`; PowerShell:
`[Convert]::ToBase64String([IO.File]::ReadAllBytes("lisekmovie-release.jks"))`).

> **Warning:** never commit the keystore or its passwords, and never lose them. Keep a
> backup of the `.jks` file and the passwords somewhere safe. Android only installs an
> update signed with the same key, so a lost key means users must uninstall the app and
> lose its data to get new versions.

## Testing against a server

Enter the server address in the app. For scripted tests, copy `.env.example` to `.env`
(git-ignored) and fill `LISEK_TEST_URL`, `LISEK_TEST_USER`, `LISEK_TEST_PASS`. Never commit
credentials. Progress reports change the account's "continue watching": use a test account.

An emulator reaches the host's network through NAT, so a LAN server such as
`http://10.0.0.x:8096` usually works; `localhost` inside the emulator is the emulator itself
(the host is `10.0.2.2`).

## Layout

```
app/src/main/java/com/lisekmovie/android/
  LisekApp.kt              app-wide state: servers, session, HTTP clients, image loader
  MainActivity.kt          navigation (server list / login, then home, library, details)
  data/                    API client, models, server store (Keystore), device capabilities
  ui/theme/Theme.kt        design tokens from the web panel (single source of colours/sizes)
  ui/components/           cards, rows, buttons, top bar (focus look for D-pad)
  ui/servers|home|library|details|browse|music|books|reader|settings/
  player/                  Media3 video and live TV players, progress reporting
  audio/                   background audio (music, audiobooks): MediaSessionService and queue
  update/                  in-app update check and download
  download/                offline downloads: queue, foreground download service, progress sync
  tv/TvHome.kt             Android TV home screen: Watch Next and the app's channel
docs/                      ADRs, phase 1 report, UI parity, notes
proposals/                 server-side changes this client would like (not implemented)
```

API reference and design tokens are not duplicated here: see `docs/SERVER_API.md`,
`docs/DESIGN_TOKENS.md` and `docs/UI_PARITY.md` in
[LisekMovie-Desktop](https://github.com/LisekMovieApp/LisekMovie-Desktop).

## Testing

CI runs `assembleDebug`, the unit tests and lint on every push. Releases were installed and
run in the Android 16 (API 36) phone and Android TV emulators. Not tested yet: older Android
versions and real hardware beyond the owner's own devices.

## Licence and assets

The logo, app icons and UI icons come from the LisekMovie web panel (MIT, Copyright (c) 2026
plhappylemonpl), via LisekMovie-Desktop `assets/`. The "LisekMovie" name and fox logo
identify the project; use them only for LisekMovie-related work.
