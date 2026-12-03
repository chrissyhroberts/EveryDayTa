# EveryDayTa 1.2.0-beta5

This release hardens the local tracker experience and prepares the project for the OpenRosa security and synchronisation phase.

## Highlights

- Tracker item names persist as first-class data across entry screens, history, calendars, widgets, JSON backup/restore and CSV export/import.
- Multi-select observations retain every selected item and preserve their names through backup, restore and CSV round trips.
- Retired and paused items are protected from new observations, reminders and quick-entry paths.
- Multi-select trackers no longer enter the single-choice notification workflow.
- Lower palette levels have stronger visual separation, including the accessible palette, with corrected interpolation across custom scale sizes.
- Gradle/Compose dependency and Java 17 toolchain checks are reproducible.
- Added regression coverage for persistence, CSV rename compatibility, multi-select records, quick entry and palette separation.

## Verification

- 108 JVM tests passed with 0 failures and 0 errors.
- Debug build, debug lint, Android instrumentation compilation and release build passed.
- Connected-device instrumentation was not run because ADB/device access was unavailable in the delivery environment.
- The release artifact is source-only; the generated release APK is unsigned and is not attached.

## Upgrade and safety

Keep the application ID `com.everydayta.app` unchanged when installing an eventual signed build. Export a JSON backup before upgrading or testing restore. This beta has not been device-tested in this environment; validate notifications, widgets, backup/restore, CSV import and accessibility on a representative Android device before broad distribution.

Phase 2 is specified separately in `EveryDayTa_OpenRosa_Security_Specification.md` and is not included in this release.
