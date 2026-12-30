# UI parity: web panel and desktop to Android

Screens, endpoints and status in 0.4.0. Web routes and components: LisekMovie-Desktop
`docs/UI_PARITY.md`.

| Screen | Endpoints | Android 0.4.0 |
|---|---|---|
| Server list / add / edit (desktop-only in the web sense) | `GET /api/health`, `GET /api/status` | done: list with online/offline and version, add, edit, delete, auto-open last server, self-signed certificate trust with fingerprint (and "Certificate to check" when it changes). Reordering and "favourite": later |
| Login | `POST /api/auth/login` | done, per server, including the forced password change |
| Home | `/api/home`, `/api/me/list`, `/api/libraries` | done: hero (five titles in turn), continue watching, continue listening, continue reading, Top 10, recently added, recommended, popular |
| Library (movies, series) | `/api/libraries/{id}/items` | done: grid, sort, paging, A–Z jump bar, title filter, rows (recently added, collections, recommended, popular), shuffle with "unwatched first" |
| Movie / series details | `/api/media/{id}`, `/details`, `/season-cards`, `/seasons/{n}/episodes`, `/api/me/list` | done: backdrop, logo, poster, facts, play/resume/start over, stream picker (version, audio, subtitles), seasons, episodes, scenes, cast, collection, watched and favourite toggles |
| Player | `POST /api/media/{id}/playback`, stream/HLS/subtitles, `POST /api/telemetry/playback-progress`, `/api/media/{id}/next` | done: direct play, HLS, quality, audio track, subtitles, progress, next-episode countdown, PiP (phone), trickplay thumbnails on the seek bar, controls and panels of the web player (audio, subtitles, quality, subtitle look, speed) for touch and remote |
| Search | `GET /api/search` | done: films, series, episodes, people, collections; voice input |
| My list | `GET /api/me/list` | done: continue watching, favourites, watched |
| Person | `/api/people/{id}`, `/image` | done: photo, facts, biography, filmography |
| Collection | `/api/collections/{id}` | done: poster grid, backdrop |
| Live TV | `/api/livetv/*` | done: channels, programme guide, channel player |
| Settings / about | GitHub Releases API | done: account (interface language, password change), update switches, version, "Check for updates" (see README, "In-app updates") |
| Music | `/api/music/*` | done: library with genres, album / artist / playlist pages, liked tracks, player with queue, shuffle, repeat, lyrics, background playback, mini player |
| Audiobooks | `/api/audiobooks/*` | done: grid with filters, chapters, bookmarks, speed, skips, background playback, progress |
| E-books and comics | `/api/ebooks/*` | done: library, book page, EPUB / FB2 / HTML / text reader, comics, saved place, bookmarks, notes and EPUB highlights (a TV remote cannot select text, so TV shows highlights but does not add them); PDF and others in the system viewer |
| Profile | `/api/auth/me`, `PUT /api/users/me/language`, `POST /api/auth/password`, `/api/users/me/avatar` | done: interface language, password change, picture (changed on phones only) |
| Watch together | `/api/syncplay/*` | done: room from a film, episode or series page (code, link, QR on a TV), join by code or link from the account menu, shared play/pause/seek |
| Concerts | `/api/concerts/*` | later (also later on desktop) |
| Admin | | the server's web panel inside the app for administrators (phones and TV), from the account menu |

## Android-only ideas (later)

- Chromecast (cast a film from the phone to a TV).
- Quick Connect (sign in a TV with a code): needs the server first, see
  `proposals/QUICK_CONNECT.md`.

## Android-only (done in 0.2.0)

- Android TV home screen: "Play Next" entries for what you are watching, and the
  "LisekMovie: Top 10" channel.
- Voice search through the system search and the TV remote's voice key.

## Offline downloads (phones, since 0.3.0)

- Web: "Download" saves the original file in the browser. Android: "Download" (film),
  a download icon per episode and "Download season" keep the file in the app's own storage
  and play it in the app without a connection (`download/`, `player/OfflinePlayerActivity.kt`).
- Same server API as the web (`/api/me/access`, `/api/media/{id}/download-ticket`,
  `/api/media/{id}/download` with HTTP Range). External subtitles come from a short playback
  session; positions watched offline are sent back as a playback session started and stopped
  at that position, or as "watched". No server change.
- Hidden on Android TV.

## Deliberate differences from the web panel

- Phone: the hero is taller (70% of the screen) and the details page stacks poster and facts vertically.
- TV: no hover; focus replaces it (gold ring + zoom). Sizes grow and margins keep content
  inside the overscan area.
- TV: the navbar scrolls with the page instead of being sticky, so the D-pad can reach it by
  moving up. On phones it stays and its tabs are in a drawer.
- Player, touch: Play and the 10 s jumps are in the middle of the picture.
