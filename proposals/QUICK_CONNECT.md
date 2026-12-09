# Proposal for the server: Quick Connect (sign in a TV with a code)

Typing a username and password with a TV remote is slow. Proposal, not implemented:

1. `POST /api/auth/quick-connect` (public), body `{client, device, device_id}`: returns
   `{code: "ABC123", secret, expires_in: 300}`. The code is short and human-readable; the
   secret stays on the TV.
2. The TV shows the code and a QR code with `{server}/quick-connect?code=ABC123`.
3. A signed-in user opens that page (or enters the code in the web panel / phone app) and
   approves: `POST /api/auth/quick-connect/{code}/authorize` (session auth).
4. The TV polls `GET /api/auth/quick-connect/{secret}` every 3-5 s: `204` while waiting,
   then `200 LoginResponse` once approved, `410` when expired or rejected.

Limits: codes expire after 5 minutes, single use, rate-limited per client address like
login. The new session is listed with the TV's `client`/`device` so it can be revoked.

The Android client has room for it on the login screen ("Sign in with a code").
