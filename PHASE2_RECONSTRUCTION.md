# Latest-revision reconstruction

Every observation write is a complete immutable snapshot. Retries reuse the same `event_uuid` and XML payload. Corrections create a new event with the same `record_uuid` and a higher `revision`. Deletes create a tombstone with no measurement values.

For a receiving database with one row per submission, the analytical observation dataset can be reconstructed with:

```sql
WITH ranked AS (
  SELECT
    e.*,
    ROW_NUMBER() OVER (
      PARTITION BY e.record_uuid
      ORDER BY e.revision DESC, e.modified_at DESC, e.event_uuid DESC
    ) AS row_rank
  FROM submissions e
  WHERE e.record_type = 'observation'
    AND e.record_uuid IS NOT NULL
)
SELECT *
FROM ranked
WHERE row_rank = 1
  AND event_type <> 'delete';
```

Audit rows are queried separately:

```sql
SELECT *
FROM submissions
WHERE record_type = 'audit'
ORDER BY modified_at, event_uuid;
```

The ordering tie-breaker is defensive. A valid writer must already enforce one revision per logical record and should reject a conflicting duplicate event. A `409` or other ambiguous response is not an acknowledgement unless the provider fixture proves that the identical submission was accepted.
