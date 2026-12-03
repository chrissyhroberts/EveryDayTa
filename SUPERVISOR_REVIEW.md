# DayGrid — strict supervisor re-review, round 3
Date: 2026-10-17

## Review scope and changes
- **Core/data integrity:** reject edits to nonexistent trackers; enforce tracker-name length on ordinary saves. Preserve immutable score semantics.
- **CSV:** replaced permissive parser with a stateful quoted-field parser that rejects trailing junk after closing quotes, supports escaped quotes and embedded newlines. Refuse name-based CSV merging when existing tracker names are ambiguous.
- **UX:** moved Android 13+ notification permission prompt from first launch to enabling reminders. Increased scoring controls to 48 dp high and added descriptive semantics.
- **Widget:** enlarged rendering bitmap height to prevent cropping of the calendar's lower rows.
- **Privacy:** disabled automatic Android backup, avoiding an uncontrolled secondary backup channel. User-initiated JSON backups remain available.

## Independent supervisor findings — still open
1. **BLOCKER:** no clean Gradle compile or device/emulator test executed; toolchain unavailable. Kotlin/Compose compatibility unverified.
2. **BLOCKER:** backup round-trip, CSV parser edge cases and database rollback lack executable automated regression tests.
3. **BLOCKER:** widget rendering, resize and multiple launcher instances not device-verified; fixed bitmap still scales poorly.
4. **MAJOR:** 12-month calendar day targets remain far below recommended accessible touch target dimensions. Larger text and TalkBack need testing.
5. **MAJOR:** CSV import is not a full-fidelity backup. It cannot recover unused levels, palette, schedules or tracker IDs; JSON is canonical.
6. **MAJOR:** reminders across device manufacturers and daylight-saving changes need real-device verification.
7. **MAJOR:** large backups/imports are processed on the UI thread, risking stalls.
8. **MINOR:** no formal database schema migration and restore compatibility test matrix.

## Supervisor verdict
**NOT A++ APPROVED.** Source corrections made and packaged, but release approval requires a successful Android build, regression tests and accessibility/device verification. No tests are represented as passed without execution.
