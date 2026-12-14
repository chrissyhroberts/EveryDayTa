# EveryDayTa v1.2.0-beta22

EveryDayTa beta22 expands the app from a personal daily tracker into a foundation for structured longitudinal research workflows, while retaining the local-first participant experience.

## Highlights

- Added structured measurement, event-logging, counter and fixed-course workflows alongside ordinary daily trackers.
- Added multiple named tracked items with stable item identity, retirement rules and single- or multi-select recording.
- Added richer recurrence and scheduled-occurrence handling, including timed daily observations, missed-entry tracking and participant-day boundaries.
- Added groups with named reminder slots and improved reminder ownership and reconciliation.
- Added app-wide biometric/device-credential protection for user-facing activities and protected notification content.
- Added OpenRosa event structures, participant identity and consent boundaries, revisioned local outbox records, and guarded synchronisation controls.
- Added a portable receiving XLSForm, data dictionary, synthetic XML fixtures, participant-code utility and manual integration test plan.
- Added ODK Central App User provisioning and a guarded Central synchronisation preview for ordinary score, multi-select and fixed-course records.
- Improved backup, CSV export/import, widget, accessibility and Android compatibility behaviour.
- Reworked the README to document both participant-facing use and institutional research integration.

## Research integration status

The OpenRosa/ODK pathway is a development preview, not a production synchronisation release. It has not yet completed provider sandbox verification, end-to-end device authentication testing, production background-dispatch review, secure-database migration, provider-specific Kobo verification or institutional security review. Measurement variable-value synchronisation remains outside the current ordinary-record preview.

Do not use the synchronisation preview with real participant data until the institution has completed its governance, security, ethics and provider-validation requirements.

## Verification

The following checks passed for this release candidate:

```text
./gradlew :app:testDebugUnitTest :app:assembleDebug
```

The build produces an unsigned debug APK at `app/build/outputs/apk/debug/app-debug.apk`. A public production APK must be built and signed with an approved release key outside the repository.

## Data and upgrade notes

- Keep the application ID `com.everydayta.app` unchanged when upgrading an existing installation.
- Export a complete JSON backup before upgrading, testing restore, changing phones or clearing storage.
- CSV exports are portable analysis data, not complete database backups.
- Credentials used by the sync preview are excluded from Android backup rules and stored separately from ordinary tracker data.
- The current main database is not yet an encrypted database; protect backups and CSV exports according to institutional policy.
