-- Travel Buddy Analytics Schema (PostgreSQL 16 + TimescaleDB 2.32.x Community Edition)
-- Two separate hypertables are used because TimescaleDB retention policies drop whole chunks:
-- server events are kept indefinitely while browser events are dropped after 13 months.

CREATE EXTENSION IF NOT EXISTS timescaledb;

-- Pseudonymous identity map (AN7). Every other table stores only actor_ref.
-- Deleting a user's single row here anonymizes their entire analytics history without rewriting raw rows.
CREATE TABLE IF NOT EXISTS actor_map (
    actor_ref   uuid        PRIMARY KEY,
    user_id     uuid        NOT NULL UNIQUE,
    created_at  timestamptz NOT NULL DEFAULT now()
);

-- Raw server domain events (kept indefinitely).
-- Every unique constraint on a TimescaleDB hypertable must include the time partitioning column.
CREATE TABLE IF NOT EXISTS raw_server_events (
    event_id             uuid        NOT NULL,
    occurred_at          timestamptz NOT NULL,
    occurred_at_adjusted timestamptz NOT NULL,
    received_at          timestamptz NOT NULL,
    event_type           text        NOT NULL,
    schema_version       int         NOT NULL,
    actor_ref            uuid,
    trip_id              uuid,
    seq                  bigint,
    correlation_id       text,
    producer             text,
    session_id           uuid,
    app_version          text,
    data                 jsonb       NOT NULL,
    UNIQUE (event_id, occurred_at)
);
SELECT create_hypertable('raw_server_events', by_range('occurred_at', INTERVAL '1 month'), if_not_exists => TRUE);

-- Raw browser activity events (dropped after 13 months via retention policy).
CREATE TABLE IF NOT EXISTS raw_browser_events (
    event_id             uuid        NOT NULL,
    occurred_at          timestamptz NOT NULL,
    occurred_at_adjusted timestamptz NOT NULL,
    received_at          timestamptz NOT NULL,
    event_type           text        NOT NULL,
    schema_version       int         NOT NULL,
    actor_ref            uuid,
    trip_id              uuid,
    seq                  bigint,
    correlation_id       text,
    producer             text,
    session_id           uuid,
    app_version          text,
    data                 jsonb       NOT NULL,
    UNIQUE (event_id, occurred_at)
);
SELECT create_hypertable('raw_browser_events', by_range('occurred_at', INTERVAL '1 month'), if_not_exists => TRUE);

-- Unified read view across both retention tiers.
CREATE OR REPLACE VIEW raw_events AS
    SELECT 'server'::text AS source, * FROM raw_server_events
    UNION ALL
    SELECT 'browser'::text AS source, * FROM raw_browser_events;

-- Schema-rejected or undecodable events kept aside for inspection and replay instead of silent drops.
CREATE TABLE IF NOT EXISTS quarantine (
    id           uuid        PRIMARY KEY,
    received_at  timestamptz NOT NULL DEFAULT now(),
    topic        text,
    event_type   text,
    reason       text        NOT NULL,
    payload      jsonb,
    replayed_at  timestamptz
);

-- Accumulating-snapshot fact table: one row per trip tracking planning milestones and per-trip seq.
CREATE TABLE IF NOT EXISTS trip_lifecycle (
    trip_id              uuid        PRIMARY KEY,
    last_seq             bigint      NOT NULL DEFAULT 0,
    created_at           timestamptz,
    dated_at             timestamptz,
    first_stop_at        timestamptz,
    first_invite_at      timestamptz,
    second_member_at     timestamptz,
    started_at           timestamptz,
    completed_at         timestamptz,
    deleted_at           timestamptz,
    stop_count           int         NOT NULL DEFAULT 0,
    ai_stop_count        int         NOT NULL DEFAULT 0,
    member_count         int         NOT NULL DEFAULT 1,
    collaboration_mode   text,
    destination_country  text,
    updated_at           timestamptz NOT NULL DEFAULT now()
);

-- One row per pseudonymous person per active UTC day (used for WAU and retention cohorts).
CREATE TABLE IF NOT EXISTS user_day_activity (
    actor_ref      uuid        NOT NULL,
    activity_day   date        NOT NULL,
    event_count    int         NOT NULL DEFAULT 0,
    session_count  int         NOT NULL DEFAULT 0,
    first_event_at timestamptz NOT NULL,
    PRIMARY KEY (actor_ref, activity_day)
);

-- Daily counts per event type. Real-time aggregation stays off (default since TimescaleDB 2.13);
-- time_bucket must reference the hypertable's primary time dimension (occurred_at), which equals
-- occurred_at_adjusted for server events. Trailing 3-day refresh absorbs late arrivals.
CREATE MATERIALIZED VIEW IF NOT EXISTS daily_event_counts
WITH (timescaledb.continuous) AS
SELECT
    time_bucket(INTERVAL '1 day', occurred_at) AS day,
    event_type,
    count(*) AS events
FROM raw_server_events
GROUP BY day, event_type
WITH NO DATA;

SELECT add_continuous_aggregate_policy(
    'daily_event_counts',
    start_offset      => INTERVAL '3 days',
    end_offset        => INTERVAL '1 hour',
    schedule_interval => INTERVAL '15 minutes',
    if_not_exists     => TRUE
);

-- Drop raw browser event chunks older than 13 months; server events remain indefinitely.
SELECT add_retention_policy(
    'raw_browser_events',
    drop_after    => INTERVAL '13 months',
    if_not_exists => TRUE
);
