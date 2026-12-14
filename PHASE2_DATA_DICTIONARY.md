# EveryDayTa Phase 2 data dictionary

The receiving form is a tidy, one-event-per-submission contract. `event_uuid` identifies the immutable submission. `record_uuid` identifies the logical observation across revisions. Audit events have `record_type=audit` and omit observation values.

| Field | Type | Observation meaning | Audit meaning | Requiredness |
|---|---|---|---|---|
| `record_uuid` | UUID text | Stable logical observation ID | Blank | Observation only |
| `event_uuid` | UUID text | Immutable create/update/delete event | Immutable audit event | Always |
| `record_type` | choice | `observation` | `audit` | Always |
| `event_type` | choice | `create`, `update`, `delete` | One of the audit action names | Always |
| `revision` | integer | Monotonic per `record_uuid` | Blank | Observation only |
| `tracker_uuid` | UUID text | Stable tracker identity | Optional for tracker-scoped audit | Observation only |
| `tracker` | text | Display-name snapshot | Blank | Observation only |
| `entity_uuid`, `entity_label` | UUID/text | Stable entity and label snapshot | Blank | Optional |
| `date` | date | Local observation date | Blank | Observation only |
| `slot`, `scheduled_time` | integer/time | Originating schedule metadata | Blank | Optional |
| `entry_type` | choice | `daily_score`, `course`, `measurement`, `multi_select` | Blank | Observation only |
| `score`, `label`, `level_index`, `scale_type` | decimal/text/integer/text | Full score snapshot, preserving zero and label semantics | Blank | Non-delete score events |
| `dose_label`, `status` | text/choice | Course metadata; score events use `observed` or automatic-miss `not_observed` | Blank | When applicable |
| `recorded_at` | dateTime | Original recording time, when known | Blank | Optional; never fabricated |
| `modified_at` | dateTime | Event/revision time | Audit event time | Always |
| `installation_uuid`, `user_uuid` | UUID text | Pseudonymous local identities | Same | Always |
| `participant_id` | 13-digit text | MOD97-10 code, leading zeros preserved | Same | Always |
| `study_id` | text | Configured study identifier | Same | Always |
| `enrolment_uuid` | UUID text | Participant-study-destination association | Same | Always |
| `connection_uuid` | UUID text | Destination association, never credentials | Same | Always |
| `consent_scope` | choice | `future_only` or `historical_backfill` | Optional technical audit metadata | Observation only |

The portable workbook is `outputs/phase2/everydayta_openrosa.xlsx`. It contains only the standard `survey`, `choices` and `settings` worksheets. The initial form contract is `form_id=everydayta`, root `everydayta`, version `2026120301`, with `meta/instanceID=uuid:<event_uuid>`.

`participant_id` is a validated pseudonymous research code, not proof of issuance, identity or authorisation. Server-side validation and access controls remain administrator responsibilities.
