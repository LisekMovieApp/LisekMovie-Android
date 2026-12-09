# UI parity: web panel and desktop to Android

Screens, endpoints and status in 0.1.1. Web routes and components: LisekMovie-Desktop
`docs/UI_PARITY.md`.

| Screen | Endpoints | Android 0.1.1 |
|---|---|---|
| Server list / add / edit (desktop-only in the web sense) | `GET /api/health`, `GET /api/status` | done: list with online/offline and version, add, edit, delete, auto-open last server. Reordering and "favourite": later |
| Login | `POST /api/auth/login` | done, per server. Forced password change: message pointing to the web panel |
| Home | `/api/home`, `/api/me/list`, `/api/libraries` | done: hero (single item), continue watching, Top 10, recently added, recommended, popular. Book rows: later |
| Library (movies, series) | `/api/libraries/{id}/items` | done: grid, sort, paging, A–Z jump bar, title filter. Library rows (recent, popular, collections) and shuffle: later |
| Movie / series details | `/api/media/{id}`, `/details`, `/season-cards`, `/seasons/{n}/episodes`, `/api/me/list` | done: backdrop, logo, poster, facts, play/resume/start over, seasons, episodes, scenes, cast, collection, watched and favourite toggles. Stream picker before play: later |
| Player | `POST /api/media/{id}/playback`, stream/HLS/subtitles, `POST /api/telemetry/playback-progress`, `/api/media/{id}/next` | done: direct play, HLS, quality, audio track, subtitles, progress, next-episode countdown, PiP (phone). Trickplay thumbnails on the seek bar: later |
| Search | `GET /api/search` | done: films, series, episodes, people, collections |
| My list | `GET /api/me/list` | done: continue watching, favourites, watched |
| Person | `/api/people/{id}`, `/image` | done: photo, facts, biography, filmography |
| Collection | `/api/collections/{id}` | done: poster grid, backdrop |
| Live TV | `/api/livetv/*` | done: channels, programme guide, channel player |
| Settings / about | GitHub Releases API | done: update switches, version, "Check for updates" (see README, "In-app updates") |
| Music | `/api/music/*` | later: library, album / artist / playlist pages, player with queue, background playback |
| Audiobooks | `/api/audiobooks/*` | later: chapters, bookmarks, speed, background playback |
| E-books and comics | `/api/ebooks/*` | later: reader |
| Profile | `/api/auth/me`, `PUT /api/users/me/language`, `POST /api/auth/password`, avatar | later: interface language, password change, avatar |
| Watch together | `/api/syncplay/*` | later (also later on desktop) |
| Concerts | `/api/concerts/*` | later (also later on desktop) |
| Admin | | out of scope |

## Android-only ideas

- Android TV home screen: a "Watch Next" entry for continue watching, and a LisekMovie channel.
- Chromecast (cast a film from the phone to a TV).
- Quick Connect (sign in a TV with a code): needs the server first, see
  `proposals/QUICK_CONNECT.md`.

## Deliberate differences from the web panel

- Phone: the hero is taller (4:5) and the details page stacks poster and facts vertically.
- TV: no hover; focus replaces it (gold ring + zoom). Sizes grow and margins keep content
  inside the overscan area.
- Hero does not rotate (the server sends one hero item).
- The navbar scrolls with the page instead of being sticky, so the D-pad can reach it by
  moving up. Its tabs scroll sideways on narrow screens; the selected tab is scrolled into view.
