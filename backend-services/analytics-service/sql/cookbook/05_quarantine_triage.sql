-- Un-replayed quarantine rows grouped by rejection reason for triage and replay.
SELECT
    topic,
    event_type,
    reason,
    count(*)         AS rejected_count,
    min(received_at) AS first_seen,
    max(received_at) AS last_seen
FROM quarantine
WHERE replayed_at IS NULL
GROUP BY 1, 2, 3
ORDER BY rejected_count DESC, last_seen DESC;
