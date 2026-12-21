-- Travel Buddy Analytics Metric Views (PostgreSQL 16 + TimescaleDB 2.32.x)
-- Every product metric is defined once here so dashboards and exports share one definition.
-- Every percentage/rate exposes its denominator sample count (sample_size_n) alongside it
-- per the small-numbers caveat (10-30 active users).

-- 1. Weekly active users (distinct pseudonymous actors per UTC week across server + browser events).
CREATE OR REPLACE VIEW weekly_active_users AS
SELECT
    date_trunc('week', occurred_at_adjusted)::date AS week,
    count(DISTINCT actor_ref)                      AS active_users,
    count(*)                                       AS total_events
FROM raw_events
WHERE actor_ref IS NOT NULL
GROUP BY 1
ORDER BY 1 DESC;

-- 2. North Star: trips planned together per month.
-- Trips reaching ONGOING (started_at) in a month with at least 2 distinct actors across their trip events.
CREATE OR REPLACE VIEW trips_planned_together AS
WITH trip_actors AS (
    SELECT
        trip_id,
        count(DISTINCT actor_ref) AS distinct_actors
    FROM raw_server_events
    WHERE trip_id IS NOT NULL
      AND actor_ref IS NOT NULL
    GROUP BY trip_id
)
SELECT
    date_trunc('month', tl.started_at)::date                                    AS month,
    count(*)                                                                     AS started_trips_n,
    count(*) FILTER (WHERE coalesce(ta.distinct_actors, 0) >= 2)                AS collaborative_trips,
    round(
        100.0 * count(*) FILTER (WHERE coalesce(ta.distinct_actors, 0) >= 2)
        / NULLIF(count(*), 0),
        1
    )                                                                            AS collaborative_pct
FROM trip_lifecycle tl
LEFT JOIN trip_actors ta ON ta.trip_id = tl.trip_id
WHERE tl.started_at IS NOT NULL
GROUP BY 1
ORDER BY 1 DESC;

-- 3. Invite acceptance rate and median hours to accept, grouped by invite month.
-- Pending invites are excluded from the acceptance rate denominator and reported separately.
CREATE OR REPLACE VIEW invite_acceptance AS
WITH invited AS (
    SELECT
        data->>'invitationId' AS invitation_id,
        occurred_at_adjusted  AS invited_at
    FROM raw_server_events
    WHERE event_type = 'MemberInvited'
      AND data ? 'invitationId'
),
responses AS (
    SELECT
        data->>'invitationId' AS invitation_id,
        event_type,
        occurred_at_adjusted  AS responded_at
    FROM raw_server_events
    WHERE event_type IN ('InvitationAccepted', 'InvitationDeclined')
      AND data ? 'invitationId'
)
SELECT
    date_trunc('month', i.invited_at)::date                                               AS invite_month,
    count(*) FILTER (WHERE r.event_type = 'InvitationAccepted')                           AS accepted,
    count(*) FILTER (WHERE r.event_type = 'InvitationDeclined')                           AS declined,
    count(*) FILTER (WHERE r.event_type IS NULL)                                          AS pending,
    count(*) FILTER (WHERE r.event_type IN ('InvitationAccepted', 'InvitationDeclined'))  AS sample_size_n,
    round(
        100.0 * count(*) FILTER (WHERE r.event_type = 'InvitationAccepted')
        / NULLIF(count(*) FILTER (WHERE r.event_type IN ('InvitationAccepted', 'InvitationDeclined')), 0),
        1
    )                                                                                      AS acceptance_pct,
    round(
        (percentile_cont(0.5) WITHIN GROUP (
            ORDER BY extract(epoch FROM (r.responded_at - i.invited_at)) / 3600.0
        ) FILTER (WHERE r.event_type = 'InvitationAccepted'))::numeric,
        2
    )                                                                                      AS median_hours_to_accept
FROM invited i
LEFT JOIN responses r ON r.invitation_id = i.invitation_id
GROUP BY 1
ORDER BY 1 DESC;

-- 4. Planning funnel by trip creation month, reading the trip_lifecycle accumulating snapshot.
CREATE OR REPLACE VIEW planning_funnel AS
SELECT
    date_trunc('month', created_at)::date                                           AS creation_month,
    count(*)                                                                         AS created_n,
    count(*) FILTER (WHERE dated_at IS NOT NULL)                                     AS dated,
    count(*) FILTER (WHERE first_stop_at IS NOT NULL)                                AS first_stop,
    count(*) FILTER (WHERE first_invite_at IS NOT NULL)                              AS first_invite,
    count(*) FILTER (WHERE second_member_at IS NOT NULL)                             AS second_member,
    count(*) FILTER (WHERE started_at IS NOT NULL)                                   AS started,
    round(100.0 * count(*) FILTER (WHERE dated_at IS NOT NULL) / NULLIF(count(*), 0), 1)         AS dated_pct,
    round(100.0 * count(*) FILTER (WHERE first_stop_at IS NOT NULL) / NULLIF(count(*), 0), 1)    AS first_stop_pct,
    round(100.0 * count(*) FILTER (WHERE first_invite_at IS NOT NULL) / NULLIF(count(*), 0), 1)  AS first_invite_pct,
    round(100.0 * count(*) FILTER (WHERE second_member_at IS NOT NULL) / NULLIF(count(*), 0), 1) AS second_member_pct,
    round(100.0 * count(*) FILTER (WHERE started_at IS NOT NULL) / NULLIF(count(*), 0), 1)       AS started_pct
FROM trip_lifecycle
WHERE created_at IS NOT NULL
GROUP BY 1
ORDER BY 1 DESC;

-- 5. Suggestion acceptance rate by decision month.
CREATE OR REPLACE VIEW suggestion_acceptance AS
SELECT
    date_trunc('month', occurred_at_adjusted)::date                                    AS month,
    count(*) FILTER (WHERE event_type = 'SuggestionAccepted')                          AS accepted,
    count(*) FILTER (WHERE event_type = 'SuggestionRejected')                          AS rejected,
    count(*)                                                                           AS sample_size_n,
    round(
        100.0 * count(*) FILTER (WHERE event_type = 'SuggestionAccepted')
        / NULLIF(count(*), 0),
        1
    )                                                                                  AS acceptance_pct
FROM raw_server_events
WHERE event_type IN ('SuggestionAccepted', 'SuggestionRejected')
GROUP BY 1
ORDER BY 1 DESC;

-- 6. Share of added stops originating from AI drafts vs manual/suggestion actions.
CREATE OR REPLACE VIEW ai_share_of_stops AS
SELECT
    date_trunc('month', occurred_at_adjusted)::date                                    AS month,
    count(*) FILTER (WHERE data->>'origin' = 'AI_DRAFT')                               AS ai_stops,
    count(*)                                                                           AS sample_size_n,
    round(
        100.0 * count(*) FILTER (WHERE data->>'origin' = 'AI_DRAFT')
        / NULLIF(count(*), 0),
        1
    )                                                                                  AS ai_share_pct
FROM raw_server_events
WHERE event_type = 'StopAdded'
GROUP BY 1
ORDER BY 1 DESC;

-- 7. Weekly retention cohorts: users registered in week W who have any activity in week W+k.
CREATE OR REPLACE VIEW retention_cohorts AS
WITH signups AS (
    SELECT
        actor_ref,
        date_trunc('week', min(occurred_at_adjusted))::date AS cohort_week
    FROM raw_server_events
    WHERE event_type = 'UserRegistered'
      AND actor_ref IS NOT NULL
    GROUP BY actor_ref
),
cohort_sizes AS (
    SELECT cohort_week, count(*) AS cohort_size_n
    FROM signups
    GROUP BY cohort_week
),
active_weeks AS (
    SELECT DISTINCT
        actor_ref,
        date_trunc('week', activity_day)::date AS active_week
    FROM user_day_activity
)
SELECT
    s.cohort_week,
    cs.cohort_size_n,
    ((aw.active_week - s.cohort_week) / 7)::int                                        AS week_offset,
    count(DISTINCT aw.actor_ref)                                                       AS active_users,
    round(100.0 * count(DISTINCT aw.actor_ref) / NULLIF(cs.cohort_size_n, 0), 1)       AS retention_pct
FROM signups s
JOIN cohort_sizes cs ON cs.cohort_week = s.cohort_week
JOIN active_weeks aw ON aw.actor_ref = s.actor_ref
WHERE aw.active_week >= s.cohort_week
GROUP BY s.cohort_week, cs.cohort_size_n, week_offset
ORDER BY s.cohort_week DESC, week_offset ASC;

-- 8. Browser feature usage over the last 28 days (reads raw_browser_events directly so distincts stay exact).
CREATE OR REPLACE VIEW feature_usage_28d AS
SELECT
    event_type,
    coalesce(data->>'route', data->>'panel', data->>'filter', data->>'kind', '(none)') AS feature_key,
    count(*)                                                                           AS events,
    count(DISTINCT actor_ref)                                                          AS distinct_users
FROM raw_browser_events
WHERE occurred_at_adjusted >= now() - INTERVAL '28 days'
GROUP BY 1, 2
ORDER BY distinct_users DESC, events DESC;
