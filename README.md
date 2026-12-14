# EveryDayTa

**A local-first Android tool for everyday self-monitoring and structured longitudinal research.**

EveryDayTa helps people record repeated observations quickly, see patterns over time, and retain control of their data. The same core workflow can support personal tracking—such as wellbeing, symptoms, habits, routines or activities—and research studies that need consistent, time-stamped participant observations.

The project is designed as a bridge between an accessible participant-facing app and established research-data workflows. It uses stable identifiers, explicit observation schemas, portable exports and an OpenRosa/ODK-compatible synchronisation pathway, while keeping ordinary use local and account-free.

> **Status:** active beta development · **Platform:** Android (minimum API 26 / Android 8.0) · **Application ID:** `com.everydayta.app`

## Why EveryDayTa?

For participants and individual users, EveryDayTa offers a fast, understandable way to record what matters and review it in context. For researchers and institutions, it provides a foundation for repeated-measures and ecological momentary assessment workflows without requiring the participant to interact with a complex research system during everyday use.

The app is intended to support:

- participant-facing daily scores, check-ins, event logs and scheduled measurements;
- flexible scales, named tracked items and recurrence rules;
- local-first operation when connectivity is unavailable or undesirable;
- portable, inspectable data through JSON backups and analysis-oriented CSV exports;
- stable tracker and record identities suitable for longitudinal reconciliation;
- privacy-conscious, consent-aware sharing of selected observations; and
- integration with institutional data workflows through OpenRosa/ODK-compatible structures.

EveryDayTa is not itself a clinical system, electronic health record, medication verifier or replacement for institutional governance, ethics review, data-management planning or validated clinical tooling.

## User-facing capabilities

- **Create flexible trackers** with a name, colour palette and scoring scale:
  - **Done / Not done**, where an unanswered observation remains distinct from “Not done”;
  - **Five-point Likert**, from Very bad to Very good;
  - **0–10**, with correctly labelled values from 0 through 10; and
  - **Custom**, with 2–11 configurable levels and labels.
- **Record multiple named items** for one occurrence. Item names remain stable across Today, history, calendars, backups and CSV exports.
- **Record measurements and events** using scheduled or ad-hoc workflows, including numeric measurements, counters and event loggers.
- **Check in quickly** from the Today screen, a tracker calendar or a focused notification workflow.
- **Visualise history** as a week-aligned year heatmap, continuous year block or twelve-month wall calendar.
- **Use Android home-screen widgets** for individual trackers and groups of trackers.
- **Organise trackers into groups** with one reminder or multiple named reminder slots, such as AM and PM routines.
- **Choose recurrence rules** including daily, selected weekdays, every N days, selected dates each month, ordinal weekdays and selected weekdays every N weeks.
- **Pause and resume** trackers or groups without removing their settings, associations or history.
- **Use accessibility options**, including adjustable text size, colour-vision-friendly palettes and labels that remain available alongside colours.
- **Share or retain data** as a PNG visualisation, CSV observation export/import or complete JSON backup/restore.

## Research and data-integration capabilities

EveryDayTa separates the participant experience from the receiving and analysis environment. The app can produce structured records that preserve the context needed for longitudinal analysis, including:

- stable UUIDs for trackers and observations;
- dates, scheduled times and recorded times;
- displayed scores, internal level indices and scale type;
- snapshots of tracker and item names;
- entry type, including daily score, multi-select, course and measurement records;
- revision and event metadata for synchronisation workflows; and
- pseudonymous participant, study, enrolment and installation identifiers where an institution has configured them.

The integration direction is intentionally standards-oriented:

- **OpenRosa/ODK-compatible form structures** can describe the receiving data contract;
- **ODK Central** is the primary verified target for the current synchronisation preview;
- **KoboToolbox and other OpenRosa-compatible systems** are considered integration targets where their deployment-specific submission and authentication routes can be verified;
- data can be exported as CSV for statistical analysis, data review and archival workflows; and
- queued events are designed to support offline collection followed by controlled dispatch when connectivity is available.

The current development workspace includes a portable receiving XLSForm, an OpenRosa event model, participant-code utilities, synthetic XML fixtures, a data dictionary and a manual integration test plan. These artifacts are intended to make the boundary between the Android app and an institutional receiving system inspectable and testable.

### Current synchronisation status

The current development branch contains a guarded synchronisation preview for ordinary score, multi-select and fixed-course records. It includes restricted ODK Central App User credential handling, device authentication before enabling sharing, immutable OpenRosa event queuing and manual/automatic dispatch controls.

This is **not yet a production synchronisation release**. Before institutional deployment, the project still requires end-to-end provider testing, a reviewed secure-database migration, transactional coupling between local writes and event creation, a production-grade background dispatcher, provider-specific Kobo verification, QR rendering review and institutional security review. Measurement variable-value synchronisation is also outside the current ordinary-record preview.

See [Phase 2 progress](PHASE2_PROGRESS.md), [security notes](PHASE2_SECURITY_NOTES.md), the [data dictionary](PHASE2_DATA_DICTIONARY.md), [reconstruction example](PHASE2_RECONSTRUCTION.md) and [manual test plan](PHASE2_MANUAL_TEST_PLAN.md) before using the integration artifacts with real participant data.

## Quick start

1. Open EveryDayTa and choose **+ New** to create a tracker.
2. Select a scale, palette and—if needed—a recording schedule and reminder time.
3. Record today’s value on **Today**, or open the tracker’s calendar to review and edit permitted dates.
4. Optionally create a group, assign its members and configure one or more reminder slots.
5. Add a widget from the Android launcher’s widget picker.

For research deployments, configure the receiving form, participant identifiers, consent scope and tracker-sharing permissions only after completing the institution’s required governance and security checks.

## Data, privacy and portability

EveryDayTa stores ordinary tracker records locally on the Android device. Normal personal use does not require an account, internet connection or server. Android automatic backup is disabled in the app configuration; export a backup before changing phones, uninstalling the app or clearing storage.

| Feature | Contains | Important behaviour |
| --- | --- | --- |
| **JSON backup** | Trackers, levels, colours, observations, measurements, groups and reminder settings | Restore replaces the existing database after validation and confirmation. Save a separate backup first. |
| **CSV export** | Analysis-oriented observation rows with UUIDs, dates, displayed values, level indices, labels and scale metadata | Portable for analysis and review; not a complete configuration backup. |
| **CSV import** | Observations with preview and validation | May add or update observations; inspect conflicts before confirming. |
| **OpenRosa/ODK event pathway** | Structured observation and audit events for configured destinations | Experimental/preview capability; requires provider, security and governance validation before deployment. |
| **Share image** | PNG of a selected tracker and visualisation period | Review the image before sending it. |

Credentials used by the synchronisation preview are kept separate from ordinary tracker data and protected with Android Keystore mechanisms. The current main database is not yet an encrypted database, and CSV/backups are plaintext exports unless the user or institution protects them separately.

## Important safety and interpretation notes

- A recorded response represents what the user selected; it does not independently verify that an event occurred.
- EveryDayTa is not a medication-administration verifier or medical device.
- Reminders may be delayed by Android battery, notification and exact-alarm policies.
- Participant identifiers and exported records must be handled according to the institution’s approved data-management and access-control procedures.
- Do not use the current synchronisation preview with real participant data until the open security and provider-validation work has been completed and approved.

## Build from source

### Requirements

- Android Studio with an Android SDK supporting **compile SDK 35**;
- Java 17; and
- the Gradle wrapper and Android Gradle Plugin/Kotlin Compose tooling included or resolved by the project.

The `app/` module uses Kotlin, Jetpack Compose, local SQLite, Android `AlarmManager`, notifications, widgets and optional biometric/device-credential authentication. Keep the application ID **`com.everydayta.app`** unchanged when upgrading an existing installation so on-device data remains associated with the app.

From the repository root:

```bash
./gradlew :app:testDebugUnitTest :app:assembleDebug
```

With a connected emulator or device:

```bash
./gradlew :app:connectedDebugAndroidTest
```

The debug APK is produced at `app/build/outputs/apk/debug/app-debug.apk`. A publicly distributed APK must be a properly signed release build, not a debug APK.

## Testing and deployment status

The project includes JVM tests, Android instrumented tests, migration logic, synthetic OpenRosa fixtures and manual integration documentation. Device coverage remains an explicit gate: test notification delivery, widgets, backup/restore, multi-select history, CSV import, participant-code handling and provider submission on representative institutional devices before distribution.

## Project layout

```text
app/src/main/java/com/everydayta/app/  Kotlin app, persistence, sync, reminders and widgets
app/src/main/res/                      Manifest resources, icons and widget layouts
app/src/test/                          JVM unit tests
app/src/androidTest/                   Android instrumented tests
phase2/                                Integration fixtures and participant-code utilities
outputs/phase2/                        Portable receiving XLSForm and inspection outputs
docs/                                  Project and research documentation
```

## Licence

No software licence is currently specified in this repository. Add an explicit `LICENSE` file before institutional redistribution or inviting external reuse.
