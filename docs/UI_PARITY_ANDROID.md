# UI parity: web panel and desktop to Android

Screens, endpoints and status in 0.1.0. Web routes and components: LisekMovie-Desktop
`docs/UI_PARITY.md`.

| Screen | Endpoints | Android 0.1.0 |
|---|---|---|
| Server list / add / edit (desktop-only in the web sense) | `GET /api/health`, `GET /api/status` | done: list with online/offline and version, add, edit, delete, auto-open last server. Reordering and "favourite": later |
| Login | `POST /api/auth/login` | done, per server. Forced password change: message pointing to the web panel |
| Home | `/api/home`, `/api/me/list`, `/api/libraries` | done: hero (single item), continue watching, Top 10, recently added, recommended, popular. Book rows: later |
| Library (movies, series) | `/api/libraries/{id}/items` | done: grid, sort (A-Z, Z-A, recent), paging. Letters, filter, library rows: later |
| Movie / series details | `/api/media/{id}`, `/details`, `/season-cards`, `/seasons/{n}/episodes`, `/api/me/list` | done: backdrop, logo, poster, facts, play/resume/start over, seasons, episodes. Cast, collection, chapters, watched/favourite toggles, stream picker: later |
| Player | `POST /api/media/{id}/playback`, stream/HLS/subtitles, `POST /api/telemetry/playback-progress`, `/api/media/{id}/next` | done: direct play, HLS, external WebVTT, track menu, progress, next episode, PiP (phone) |
| Search, my list, person, collection | `/api/search`, `/api/me/list`, `/api/people/{id}`, `/api/collections/{id}` | later (collections are hidden from home rows for now) |
| Music, audiobooks, e-books, live TV | | later |
| Settings | | later |
| Admin | | out of scope |

## Deliberate differences from the web panel

- Phone: the hero is taller (4:5) and the details page stacks poster and facts vertically.
- TV: no hover; focus replaces it (gold ring + zoom). Sizes grow and margins keep content
  inside the overscan area.
- Hero does not rotate (the server sends one hero item).
- The navbar scrolls with the page instead of being sticky, so the D-pad can reach it by
  moving up.
