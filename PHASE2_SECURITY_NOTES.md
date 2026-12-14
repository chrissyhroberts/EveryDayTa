# Phase 2 security notes and open boundary

Implemented in the current foundation:

- Provider credentials are wrapped with Android Keystore AES-GCM and stored separately from the SQLite schema.
- OpenRosa XML parsing disables external entities/DOCTYPE processing and bounds input size.
- Transport requires HTTPS, rejects redirects, bounds responses, sends `X-OpenRosa-Version: 1.0`, and does not log headers or payloads.
- Outbox payloads are immutable and destination-bound. Consent is checked before observation dispatch.
- Participant codes use versioned MOD97-10 validation with leading-zero preservation.

Not yet a security claim:

- The main database is still plaintext SQLite. A SQLCipher/equivalent migration with WAL, backup and interruption handling is required before synchronisation can be enabled.
- An app-wide BiometricPrompt gate protects user-facing activities; notification content is private on the lock screen. A configurable lock timeout and protected/private widget mode remain open.
- Existing score, course and measurement write paths are not yet transactionally connected to event creation and the outbox.
- There is no WorkManager dispatcher, provider sandbox fixture or real ODK/Kobo end-to-end submission.
- The administrator page validates/generates codes and exports/prints rosters, but QR rendering is intentionally pending selection and review of a bundled encoder.

Credential lifecycle: replacing or removing a credential must invalidate the old envelope and preserve local data. Disconnect is a hard communication stop. Keystore loss, uninstall and device reset are expected to make the wrapped database/credential material unrecoverable unless a future, explicitly designed recovery path is added. Do not claim forensic erasure on flash storage.

Backups and exported CSV are separate threat surfaces. Before release, configure backup exclusion for secrets and encrypted stores as appropriate, inspect temporary files and logs, and warn that CSV is plaintext unless the user separately encrypts it.
