# DayGrid — Supervisor Review Round 4 (17 October 2026)

## Scope and evidence
Inspected the actual files in `DayGrid_DevLab_FocusGroup.zip`: MainActivity.kt, Data.kt, Reminders.kt, WidgetConfigActivity.kt, manifest, Gradle declarations and UX change log. Static inspection only; no Gradle/Android SDK installed. No real-user usability study was conducted. This review does not certify runtime correctness.

## Verdict: CHANGES REQUIRED — NOT A++

### Critical / high-priority findings

1. **Main-thread file and database I/O** (`MainActivity.kt`, `App`): `OpenDocument` and `CreateDocument` callbacks perform complete file reads/writes, JSON parsing, CSV parsing, and database inserts synchronously on the UI thread. 200,000 entries are permitted. Move to Dispatchers.IO and provide progress, cancellation strategy and failure feedback.
2. **Export false-success path** (`MainActivity.kt`): safe-call `openOutputStream(uri)?.bufferedWriter()?.use {...}` is followed by unconditional `status="Backup saved"` (similarly CSV). A null stream silently produces a success message. Throw on null; catch I/O errors; report actual completion only.
3. **No executable regression suite or build wrapper**: no `gradlew`, `gradle/wrapper`, or `src/test`/`androidTest` in the delivered ZIP. No reproducible build or verified restore/import/reminder/widget behavior. Block release until clean CI build, unit and instrumented tests pass.
4. **Widget layout clipping** (`Reminders.kt`): widget canvas is 780×420. Calendar layout places rows through y=26 at 18px pitch, reaching at least 476px including padding; last row is clipped. Size dynamically from widget dimensions or scale all layouts to canvas bounds; add bitmap assertions/screenshots for leap years.
5. **Small calendar tap targets** (`MainActivity.kt`, `CalendarYear`/`DayCell`): 12 month blocks with 7 columns each render cells much smaller than 48dp. Provide an accessible month drill-down or tap-to-select larger date target; verify TalkBack traversal and large font scaling.

### Medium-priority findings

6. **CSV is not full-fidelity backup** (`Data.kt`): CSV includes only observations; a new tracker cannot be imported unless every level from 1 through N is represented and at least two distinct levels occur. Empty trackers and unused levels are lost. Keep JSON as authoritative backup; add metadata manifest or clearly document CSV as data-only and test round trips.
7. **CSV import overwrites existing matching dates without preview** (`Data.kt` and `MainActivity.kt`): existing scores can be silently replaced. Add dry-run summary with new/changed/unchanged/conflicting rows and explicit confirmation for overwrites.
8. **Restore changes tracker IDs** (`Data.kt`): full replacement recreates trackers with new IDs. Widget preferences store old IDs, so restored widgets may lose their tracker associations. Store stable tracker UUIDs or rebind widgets by stable identity and refresh.
9. **Notification scheduling lacks clear reliability contract** (`Reminders.kt`): inexact `setAndAllowWhileIdle` alarms can be delayed; Android notification permission can be denied. Explain limitations in settings, expose permission state, test reboot/time-zone/DST and power saving.
10. **Editor disallows any label changes** (`MainActivity.kt`): level names are immutable even before any observations exist; this conflicts with flexible tracker setup. Allow edits if no history, or implement explicit historical scale versioning.
11. **UI hierarchy / navigation**: `Today` is improved, but a tracker page relies on dense small cells and row chips, without a clear enlarged date editor or accessible navigation state. Validate with real usability testing.
12. **Unbounded DB access during Compose rendering**: `remember(revision)` invokes synchronous SQLite reads for each tracker; measure startup and recomposition with many trackers.

### Positive findings

- Daily check-in now presents all trackers on one screen with immediate entry and completion count.
- JSON restore validates the payload before starting a database transaction; transactional replacement protects against partial database replacement in typical failure cases.
- CSV parser handles quoted commas, escaped quotes and embedded newlines.
- Tracker score range is validated, and deletion requires confirmation.
- Widget configuration supports per-widget tracker and layout selection.
- Data remains local-first with explicit user-managed backups.

## Acceptance gates before A++

- Clean offline/CI Gradle build and install on supported Android versions (API 26, 33, 35+).
- Automated JSON backup/restore tests: empty data, maximum sizes, malformed payloads, transactional rollback, widget binding preservation.
- Automated CSV tests: quotes/newlines/CRLF/BOM, collisions, duplicate dates, mismatched scales, preview and conflict handling.
- Performance benchmark with 500 trackers and 200,000 entries; responsive UI and no ANRs.
- Widget screenshot/resizing checks across three layouts, portrait/landscape and leap years.
- Alarm/notification tests for permission denied, reboot, time-zone change and DST.
- Accessibility checks (TalkBack, large text, contrast, 48dp interactive targets).
- Five-person minimum real-device moderated usability study of first-run, daily check-in, backfill, export and restore.

## Hand-back
Supervisor decision: **NOT APPROVED**. This is a reviewed source snapshot with a documented corrective-action backlog, not an A++ release. No functional changes are claimed in this review round.
