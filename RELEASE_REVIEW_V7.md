# DayGrid v0.4.0 — Supervisor handback

## Implemented
- Tracker UUID is preserved when editing a tracker. Previously the editor generated a new UUID, silently disconnecting widgets and exports.
- Store now rejects attempts to mutate an existing tracker's UUID.
- JSON validation rejects duplicate UUIDs before restore confirmation.
- CSV exports stable tracker UUIDs in a five-column schema; import accepts both five-column and historical four-column CSV.
- Five-column CSV resolves existing trackers by UUID even when renamed, rejects conflicting identities and retains UUIDs for newly created trackers.
- Main tracker listing, Today scores and tracker detail entries now load on an IO dispatcher using Compose produceState.
- Added instrumentation tests for immutable identity, duplicate backup UUIDs and five-column CSV round trip.

## Important limitations and release gates
- **No Android SDK or Gradle installed here.** No compilation or Android instrumentation tests have run. This is not a release certification.
- Synchronous database writes still occur in interactive score/edit callbacks and scheduler/widget paths; these require repository refactoring and concurrency testing.
- CSV preview is still not a transaction-bound snapshot. Commit-time import revalidates its data, but the counts may differ from the preview if data changed meanwhile.
- Legacy four-column CSV remains name-based; JSON is still the only complete configuration backup.
- Device tests are still needed for widgets, reminder delivery, accessibility, font scaling and resize behaviour.
- Need a verified Gradle wrapper and reproducible build on a provisioned Android SDK environment.

## Supervisor decision
**Not A++ approved.** Source changes are substantive; compilation, performance and device validation are still outstanding.
