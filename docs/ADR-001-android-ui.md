# ADR-001: UI technology and app shape for Android and Android TV

Status: accepted for 0.1.0 (2026-12-09)

## Context

One person maintains the clients. Android TV is the main target, so D-pad focus is
requirement number one. Video must use hardware decoding, play HLS from the server,
switch audio and subtitle tracks and support Picture-in-Picture on phones. Cheap TV boxes
have 1-2 GB of RAM. The desktop client keeps its platform-independent logic in the Rust
crate `lisek-core`.

## Options

| | A) Kotlin + Jetpack Compose + Media3 (+ lisek-core via UniFFI) | B) Slint + player via JNI | C) Dioxus / Tauri 2 mobile (WebView) | D) Iced on Android |
|---|---|---|---|---|
| D-pad and focus | Built into Compose (focus system, `focusRequester`, key events); Compose for TV adds TV components | Own focus handling, no TV conventions | WebView focus on TV is weak; spatial navigation must be written by hand | No Android TV support, no focus model for D-pad |
| Maturity on Android | Google's default toolkit, used by Android TV apps | Android backend works, few TV apps | Mobile support young | Experimental |
| Video | Media3: MediaCodec hardware decoding, HLS, track selection, PiP, MediaSession | Media3 over JNI, a native view inside Slint's surface is awkward | `<video>` in WebView: limited codecs, no track control | Same as B, harder |
| ASS subtitles | Not in Media3 (rendered as plain text); libass via a separate renderer later | Same | Same | Same |
| APK size | ~6-8 MB (Compose + Media3, R8) | ~5-10 MB + player | 10+ MB | unknown |
| One maintainer | Large documentation, Android Studio tooling | Small community on Android | Two stacks (Rust + web) | High risk |
| Reuse of `lisek-core` | Via UniFFI (models, client, address rules) | Direct (Rust) | Direct (Rust) | Direct (Rust) |

## Decision

**A: Kotlin + Jetpack Compose, Media3 ExoPlayer for video.** One APK for phones, tablets
and TV: TV mode is detected with `FEATURE_LEANBACK` and changes sizes and margins
(`ui/theme/Theme.kt` `Dimens`), not the screens. Phone and TV share the same screens because
the web panel's layout (navbar, hero, carousels, grids) already works with a D-pad; every
clickable element has the web panel's gold focus ring.

- minSdk 24 (Android 7.0): covers practically all phones and Android TV devices still in use,
  and Keystore AES-GCM is available. targetSdk 36 (Google Play's current requirement).
- ABIs: the 0.1.0 APK has no native code of its own, so it runs on every ABI
  (arm64-v8a, armeabi-v7a, x86_64, x86). ABI splits matter once `lisek-core` is linked.
- Player: Media3. libmpv stays an option for formats Media3 cannot play and for styled ASS
  subtitles; today the server transcodes what the device cannot decode, so Media3 covers
  0.1.0. Revisit if ASS styling is wanted on Android.

### Kotlin API layer in 0.1.0, `lisek-core` through UniFFI later

The first version talks to the server API directly in Kotlin (`data/ApiClient.kt`, about
200 lines, the same endpoints, headers and error rules as `lisek-core`). Reasons:

1. The build environment of this first version had no Android SDK/NDK, so a Rust library
   for Android could not be built or tested there. A Kotlin-only project builds with
   Android Studio alone.
2. A UniFFI bridge adds cargo-ndk, three Rust targets, generated bindings and native
   libraries (~3-5 MB per ABI) to every build: a large cost for the few endpoints of 0.1.0.
3. `lisek-core` is already close to ready (see `PHASE1_REPORT.md`), so moving to it later
   replaces `data/` without touching the UI.

Plan: milestone A1 adds `core/` (UniFFI wrapper crate over `lisek-core`, built with
cargo-ndk for arm64-v8a, armeabi-v7a, x86_64) and switches `data/` to it screen by screen.

## Consequences

- Kotlin duplicates part of `lisek-core`'s client until A1. Rules that must stay identical
  (address normalization, private-network detection, auth header, error mapping) are kept
  equal to `lisek-core` by hand and listed in `PHASE1_REPORT.md`.
- No libass: ASS/SSA subtitles show as plain text (or are burned in by the server).
