-- Individual invite response times (hours) for spotting slow or pending invitations.
WITH invited AS (
    SELECT
        trip_id,
        data->>'invitationId' AS invitation_id,
        data->>'method'       AS method,
        occurred_at_adjusted  AS invited_at
    FROM raw_server_events
    WHERE event_type = 'MemberInvited'
),
answered AS (
    SELECT
        data->>'invitationId' AS invitation_id,
        event_type            AS outcome,
        occurred_at_adjusted  AS answered_at
    FROM raw_server_events
    WHERE event_type IN ('InvitationAccepted', 'InvitationDeclined')
)
SELECT
    i.trip_id,
    i.method,
    coalesce(a.outcome, 'PENDING')                                          AS outcome,
    i.invited_at,
    round(extract(epoch FROM (a.answered_at - i.invited_at)) / 3600.0, 2)   AS hours_to_answer
FROM invited i
LEFT JOIN answered a ON a.invitation_id = i.invitation_id
ORDER BY i.invited_at DESC
LIMIT 100;
