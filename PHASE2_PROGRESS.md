# Phase 2 progress — OpenRosa, identity and security

This is an incremental foundation for `EveryDayTa_OpenRosa_Security_Specification.md`. It intentionally keeps the application local-first: until a destination, form, enrolment and consent are configured, no network path exists.

## Implemented in this slice

- Versioned MOD97-10 participant-code generation/validation with leading-zero preservation and study-prefix checks.
- Stable local identity, destination-bound enrolment and future-only versus historical-backfill consent rules.
- Bounded, XXE-disabled form-list and form-definition XML parsing.
- Deterministic OpenRosa event XML with `meta/instanceID`, XML escaping, delete-tombstone value omission and the proposed event fields.
- Stable logical record UUID derivation and monotonic local revision heads.
- SQLite v27 tables for connections, enrolments, per-tracker sharing, stable local identity, record revisions, durable missed occurrences, local audit events and an immutable durable outbox.
- Outbox state transitions for pending, sending, acknowledged, retryable, permanent and consent-blocked events, including interrupted-send recovery.
- Android Keystore AES-GCM credential envelopes stored separately from the database; credentials are never stored in the SQLite schema.
- Cleartext traffic is disabled at the application manifest and Android backup/data-transfer rules exclude the plaintext database and credential preferences.
- Bounded ODK App User and Kobo settings-payload decoding, HTTPS destination validation, and an ODK Central project-scoped endpoint adapter.
- Provider-neutral HTTPS OpenRosa transport with no redirects, bounded response reads, required `X-OpenRosa-Version: 1.0`, multipart `xml_submission_file`, and conservative 409 handling.
- Pure JVM and Android instrumentation regression coverage for the foundation.
- Portable receiving-form XLSForm workbook with `survey`, `choices` and `settings` sheets.
- Main-app Central sync seam: authenticated settings flow, restricted ODK Central App User URL verification, form-version check, Keystore credential storage, explicit Sync now dispatch, destination-filtered outbox submission, and revisioned score, daily-slot, multi-select and fixed-course enqueueing from dashboard and notification entry paths.
- Synthetic create, update, delete-tombstone and audit XML fixtures, plus a latest-revision reconstruction example and manual test plan.
- Offline participant-code generator/validator with CSV roster export and print support.

## Deliberately not claimed yet

- Measurement writes are not yet wired to create revisioned outbox events because the published receiving form does not yet define variable-value and note fields. Ordinary score, daily-slot, multi-select and fixed-course writes now create revisioned outbox events.
- WorkManager hourly retry and automatic online dispatch are present, but provider-specific Kobo endpoint fixtures and sandbox submission remain open.
- The app integration is not yet a production synchronisation release: it requires a real device authentication test, a Central sandbox submission, and end-to-end verification of create/update/delete reconstruction.
- The application database is still plaintext SQLite. The credential vault is encrypted, but the specification requires a SQLCipher/equivalent whole-database migration with interruption recovery before sync is enabled.
- The app-wide biometric/device-credential gate and private notification content are implemented; protected/private widget mode remains open.
- The offline utility does not yet render QR codes. A QR encoder must use a bundled reviewed library; no unreviewed implementation is being substituted.
- No real QR image, provider credential, personal history or production server has been used.

## Verification

- JVM tests pass locally; Android instrumentation sources compile; debug and release APK builds and lint pass.
- The XLSForm workbook was authored with the bundled Artifact Tool runtime, rendered, re-imported and scanned for formula errors. No `pyxform` converter is available in the bundled Python runtime, so provider-side XLSForm conversion remains unverified.
- The offline administrator HTML script passes a syntax check and the XML fixtures parse with the standard XML parser.
- Physical-device instrumentation, Keystore behavior, biometric flows, launcher widget privacy, provider discovery and sandbox submissions remain unexecuted in this environment.
