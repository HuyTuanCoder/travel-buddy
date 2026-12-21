-- H2 (PostgreSQL compatibility mode) mirror of V1__analytics_schema.sql for fast unit/integration tests
-- without TimescaleDB extension, hypertables, continuous aggregates, or retention policies.

CREATE TABLE IF NOT EXISTS actor_map (
    actor_ref   uuid                     PRIMARY KEY,
    user_id     uuid                     NOT NULL UNIQUE,
    created_at  timestamp with time zone NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE TABLE IF NOT EXISTS raw_server_events (
    event_id             uuid                     NOT NULL,
    occurred_at          timestamp with time zone NOT NULL,
    occurred_at_adjusted timestamp with time zone NOT NULL,
    received_at          timestamp with time zone NOT NULL,
    event_type           varchar(128)             NOT NULL,
    schema_version       int                      NOT NULL,
    actor_ref            uuid,
    trip_id              uuid,
    seq                  bigint,
    correlation_id       varchar(128),
    producer             varchar(64),
    session_id           uuid,
    app_version          varchar(64),
    data                 jsonb                    NOT NULL,
    UNIQUE (event_id, occurred_at)
);

CREATE TABLE IF NOT EXISTS raw_browser_events (
    event_id             uuid                     NOT NULL,
    occurred_at          timestamp with time zone NOT NULL,
    occurred_at_adjusted timestamp with time zone NOT NULL,
    received_at          timestamp with time zone NOT NULL,
    event_type           varchar(128)             NOT NULL,
    schema_version       int                      NOT NULL,
    actor_ref            uuid,
    trip_id              uuid,
    seq                  bigint,
    correlation_id       varchar(128),
    producer             varchar(64),
    session_id           uuid,
    app_version          varchar(64),
    data                 jsonb                    NOT NULL,
    UNIQUE (event_id, occurred_at)
);

CREATE TABLE IF NOT EXISTS quarantine (
    id           uuid                     PRIMARY KEY,
    received_at  timestamp with time zone NOT NULL DEFAULT CURRENT_TIMESTAMP,
    topic        varchar(128),
    event_type   varchar(128),
    reason       text                     NOT NULL,
    payload      jsonb,
    replayed_at  timestamp with time zone
);

CREATE TABLE IF NOT EXISTS trip_lifecycle (
    trip_id              uuid                     PRIMARY KEY,
    last_seq             bigint                   NOT NULL DEFAULT 0,
    created_at           timestamp with time zone,
    dated_at             timestamp with time zone,
    first_stop_at        timestamp with time zone,
    first_invite_at      timestamp with time zone,
    second_member_at     timestamp with time zone,
    started_at           timestamp with time zone,
    completed_at         timestamp with time zone,
    deleted_at           timestamp with time zone,
    stop_count           int                      NOT NULL DEFAULT 0,
    ai_stop_count        int                      NOT NULL DEFAULT 0,
    member_count         int                      NOT NULL DEFAULT 1,
    collaboration_mode   varchar(32),
    destination_country  varchar(8),
    updated_at           timestamp with time zone NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE TABLE IF NOT EXISTS user_day_activity (
    actor_ref      uuid                     NOT NULL,
    activity_day   date                     NOT NULL,
    event_count    int                      NOT NULL DEFAULT 0,
    session_count  int                      NOT NULL DEFAULT 0,
    first_event_at timestamp with time zone NOT NULL,
    PRIMARY KEY (actor_ref, activity_day)
);
