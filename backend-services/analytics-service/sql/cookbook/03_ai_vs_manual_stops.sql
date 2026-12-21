-- Breakdown of added stops by origin (MANUAL / AI_DRAFT / SUGGESTION) and stop type.
SELECT
    data->>'origin'   AS origin,
    data->>'stopType' AS stop_type,
    count(*)          AS stops,
    round(100.0 * count(*) / NULLIF(sum(count(*)) OVER (), 0), 1) AS share_pct
FROM raw_server_events
WHERE event_type = 'StopAdded'
  AND occurred_at_adjusted >= now() - INTERVAL '90 days'
GROUP BY 1, 2
ORDER BY stops DESC;
