ALTER TABLE usage_event ADD COLUMN history_seq bigint;

-- Preserve the original per-subscription order for events written before V3.
WITH ranked AS (
    SELECT subscription_id, event_id,
           row_number() OVER (ORDER BY recorded_at, event_id, subscription_id) AS seq
    FROM usage_event
)
UPDATE usage_event e SET history_seq = ranked.seq
FROM ranked
WHERE e.subscription_id = ranked.subscription_id AND e.event_id = ranked.event_id;

ALTER TABLE usage_event ALTER COLUMN history_seq SET NOT NULL;
ALTER TABLE usage_event ALTER COLUMN history_seq ADD GENERATED ALWAYS AS IDENTITY;
SELECT setval(pg_get_serial_sequence('usage_event', 'history_seq'),
              coalesce(max(history_seq), 0) + 1, false)
FROM usage_event;

CREATE UNIQUE INDEX usage_history_cursor ON usage_event(subscription_id, history_seq);
DROP INDEX usage_history;
