CREATE TABLE quota (
    subscription_id uuid PRIMARY KEY,
    package_id text NOT NULL,
    initial_mb integer NOT NULL CHECK (initial_mb > 0),
    remaining_mb integer NOT NULL CHECK (remaining_mb BETWEEN 0 AND initial_mb)
);

CREATE TABLE usage_event (
    subscription_id uuid NOT NULL REFERENCES quota(subscription_id),
    event_id uuid NOT NULL,
    amount_mb integer NOT NULL CHECK (amount_mb > 0),
    accepted boolean NOT NULL,
    remaining_mb integer NOT NULL CHECK (remaining_mb >= 0),
    recorded_at timestamptz NOT NULL DEFAULT clock_timestamp(),
    PRIMARY KEY (subscription_id, event_id)
);

CREATE INDEX usage_history ON usage_event(subscription_id, recorded_at, event_id);
