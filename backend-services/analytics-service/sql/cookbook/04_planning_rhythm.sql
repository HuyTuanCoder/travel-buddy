-- Weekday x hour planning rhythm heatmap (replace 'UTC' with your reporting timezone if desired).
SELECT
    extract(isodow FROM occurred_at_adjusted AT TIME ZONE 'UTC')::int AS iso_weekday,
    extract(hour FROM occurred_at_adjusted AT TIME ZONE 'UTC')::int   AS hour_of_day,
    count(*)                                                          AS events
FROM raw_events
WHERE occurred_at_adjusted >= now() - INTERVAL '90 days'
GROUP BY 1, 2
ORDER BY 1, 2;
