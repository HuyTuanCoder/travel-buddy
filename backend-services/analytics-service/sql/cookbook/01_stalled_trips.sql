-- Trips created more than 7 days ago that still have zero stops and were never deleted.
SELECT
    trip_id,
    destination_country,
    collaboration_mode,
    created_at,
    dated_at
FROM trip_lifecycle
WHERE deleted_at IS NULL
  AND first_stop_at IS NULL
  AND created_at < now() - INTERVAL '7 days'
ORDER BY created_at ASC;
