# Phase 1 report (A0): reuse of lisek-core, UI choice, player, D-pad

Date: 2026-12-09. Sources read: LisekMovie-Desktop `docs/SERVER_API.md`,
`docs/DESIGN_TOKENS.md`, `docs/UI_PARITY.md`, `docs/ADR-*`, `crates/lisek-core`;
LisekMovie-app `LisekMovie-Frontend` (layout, colours, i18n strings).

## 1. Can `lisek-core` run on Android?

Mostly yes. It was written for it ("Shared with the Android client" in its `Cargo.toml`).

| Check | State |
|---|---|
| No UI or OS-specific dependencies | Yes. `keyring` and `directories` live in `lisek-storage`, not in the core. |
| TLS without OpenSSL | Yes: `reqwest` with `rustls-no-provider`, `rustls` with `ring`. |
| Certificate verification | `rustls-platform-verifier` 0.6. On Android it needs its Kotlin component (the `rustls-platform-verifier` Android library) and a one-time `init_with_env(env, context)` call over JNI. |
| Async runtime | Tokio (`rt`, `net`). UniFFI async functions can run on a Tokio runtime owned by the wrapper crate. |
| Secrets behind a trait | Yes: `lisek_core::SecretStore`. Android implements it in Kotlin with the Keystore (as `data/ServerStore.kt` does) and passes it as a UniFFI callback interface. |
| Address rules | `address.rs` (`candidates`, `NetworkScope`, `Security`) matches what Android needs; the Kotlin copy in `data/Servers.kt` follows it. |
| Desktop-only parts | `updates.rs` (GitHub releases self-update) and `stream_proxy.rs` (loopback proxy for libmpv TLS) are not needed on Android; Media3 uses the app's OkHttp. |

Changes proposed for `lisek-core` (to agree in the desktop repo first, no fork):

1. Feature flags so Android can leave out `updates` and `stream_proxy` (smaller binary):
   `default = ["updates", "stream-proxy"]`, Android builds with `default-features = false`.
2. Nothing else is required for a first bridge. UniFFI attributes go in a separate wrapper
   crate (`core/` here), so `lisek-core` itself does not depend on UniFFI.

No diff has been applied to the desktop repo.

## 2. UI technology

Kotlin + Jetpack Compose + Media3, one APK for phone and TV: see `ADR-001-android-ui.md`.
0.1.0 calls the API from Kotlin; the UniFFI bridge comes in A1.

## 3. Player

Media3 ExoPlayer: hardware decoding, HLS, Range seeking, track selection, PiP, audio focus.
The app sends `ClientCapabilities` built from the device's real decoders (`MediaCodecList`):
H.264, HEVC (and 10-bit), VP9, AV1 when present, AC-3/E-AC-3 when present; the server
direct-plays what fits and transcodes the rest to HLS. External subtitles are added as
WebVTT side tracks; embedded tracks are switched in the player's track menu.

- ASS/SSA: Media3 shows them without styling. Options later: libass-based renderer, or let
  the server burn them in (`burn_subtitle`).
- MediaSession, background audio (music) and Watch Next: later milestones.

## 4. D-pad navigation (TV)

- Every clickable element is focusable and shows the web panel's focus look: gold 3 dp ring
  and a small zoom on cards, gold fill or ring on buttons and tabs.
- Each screen requests initial focus on its main action (hero Play, first server, Play on the
  details page). Lazy rows and grids keep their scroll state while a screen stays on the
  back stack, so Back returns to the same card.
- The player passes D-pad and media keys to Media3's `PlayerView` (OK shows the controls,
  left/right seek 10 s, Play/Pause/FF/RW keys).
- TV sizes: 48 x 27 dp overscan margins, larger posters (`TvDimens`).

## 5. Risks and questions

- The Android parts have not been compiled yet (no SDK in the build environment). The first
  Android Studio build may need small fixes.
- Repository name: the task text says `LisekMovie-Desktop-Android`, the folder is
  `LisekMovie-Android`. The code does not depend on it.
- Typing on a TV remote is slow: the add-server form accepts paste and keeps the server list
  as history; logging in by code is proposed in `proposals/QUICK_CONNECT.md`.
