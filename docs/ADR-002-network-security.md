# ADR-002: Network security (HTTP on the local network, HTTPS elsewhere)

Status: accepted for 0.1.0 (2026-12-09)

## Context

Self-hosted servers often run over plain `http://` on private addresses
(`http://192.168.1.10:8096`) or over a VPN (WireGuard, Tailscale). Android blocks cleartext
traffic by default since API 28.

## Decision

- `res/xml/network_security_config.xml` allows cleartext in general, because Android's
  network security config cannot express IP ranges (it only lists domains).
- The app itself enforces the rule (`data/Servers.kt`, `Addresses.cleartextAllowed`):
  `http://` is accepted only for loopback, RFC 1918, link-local, CGNAT/VPN (100.64.0.0/10),
  IPv6 ULA and link-local, and local-only names (`.local`, `.lan`, `.home.arpa`,
  `.internal`, single-label names). This is the same classification as
  `lisek-core::address::NetworkScope`. Any other address must use `https://`.
- The add-server form says when a connection is unencrypted.
- The session token is sent only in the `Authorization` header, and images get it only for
  the signed-in server's host and port. Media streams use the item-scoped `?ticket=` from the
  server, so the player never sees the session token.
- An expired session is renewed with a refresh token (`data/SessionAuth.kt`), stored next to
  the session token and encrypted the same way. It is sent only to `/api/auth/refresh` of the
  server that issued it, once.
- HTTPS uses the system trust store. A self-signed certificate does not work in 0.1.0.

## 0.2.0: self-signed servers

Done in `data/Tls.kt` (`PinningTrust`): the user accepts a server's certificate once, after
seeing its SHA-256 fingerprint, and the pin is stored with that server (`cert_sha256`). For a
pinned host and port only that certificate is accepted (hostname included); a different one
is refused and shown as "changed" with both fingerprints. Hosts without a pin use the system
trust store and hostname check unchanged. The API, image, audio and video clients are all built
from that client, so streams and HLS segments are covered.

## Original plan (A2+)

Self-signed servers: show the certificate's SHA-256 fingerprint, pin it per server after the
user confirms (OkHttp `CertificatePinner` plus a custom `X509TrustManager` for that host
only), and use the same OkHttp client for Media3 (`OkHttpDataSource`) and Coil, so streams,
HLS segments and images are covered. Never disable verification globally.
