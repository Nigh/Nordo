# Security and privacy

Use a dedicated HTTPS origin, private storage and restrictive volume permissions. Only trust explicit proxy addresses. Leave public registration off unless you operate a public service. Administrators can reset passwords, create registration invitations and make full backups. Regular task reads require membership even for administrators. A machine operator can read local SQLite and backups. Nordo has no end-to-end encryption.

Passwords use Argon2id, 64 MiB, three iterations, one lane and a random salt. Two concurrent hashes are allowed. Authentication is limited to 20 attempts per IP per minute. Credentials and tokens should never appear in request URLs or proxy logs. Web uses an HttpOnly SameSite=Strict session cookie, Secure on HTTPS. The custom X-Nordo request header and origin check require same-origin browser writes. CORS is closed by default. Android sessions are revocable high-entropy bearer credentials encrypted using a Keystore key.

Session lifetime is 90 days with 30 days inactivity. Revoke lost devices in Settings. Password changes revoke existing sessions. Shared list links use single-use codes valid for 24 hours. Avoid untrusted exports and never share backups for debugging. The PWA precaches public static assets only. An offline device can retain previously authorized data until it reconnects.

The service applies parameterized SQL, input validation, body limits, no-store on private routes, CSP, frame restrictions and nosniff. Treat this as a development build pending independent review. For vulnerability reports use private repository security reporting if enabled. Supply minimal steps with synthetic data and affected versions.
