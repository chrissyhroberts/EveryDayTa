# DayGrid v0.3.0 — engineering changes and supervisor gates

Implemented:
- Persistent tracker UUID, schema v3 migration from v2, JSON backup format v2 and backward compatibility with v1.
- Widget configuration now stores UUID and resolves widget binding by UUID after JSON restore. Legacy numeric widget bindings are upgraded on refresh.
- Twelve-month overview has a month selector and larger date buttons for accessible date selection and editing.
- Added Android instrumented tests for backup/restore, malformed restore, CSV import preview and duplicate UUID rejection.

Important limitations:
- Tests are authored but **not executed**; Android SDK, emulator and Gradle are not installed in this environment.
- Widget bitmap still fixed-size; resizing and launcher testing outstanding.
- SQLite reads for Today and tracker pages still execute on main thread; 500 tracker / 200,000 row benchmark outstanding.
- Reminder behaviour (DST, reboot, notification permissions, OEM restrictions) requires device testing.
- Month overview itself still has tiny colour cells; use month selector for larger touch targets. TalkBack and font scaling not tested.
- Legacy JSON v1 restores cannot retain widget associations because UUIDs did not exist in those backups.

Supervisor status: NOT A++ approved pending actual compilation, test execution and device verification.
