CREATE TABLE customers (
    id uuid PRIMARY KEY,
    alias varchar(64) NOT NULL CHECK (btrim(alias) <> '')
);
CREATE TABLE mobile_lines (
    line_code varchar(32) PRIMARY KEY CHECK (line_code ~ '^[A-Z0-9_-]{1,32}$'),
    customer_id uuid NOT NULL REFERENCES customers
);
CREATE INDEX lines_customer ON mobile_lines(customer_id);
CREATE TABLE tariffs (
    package_id varchar(32) PRIMARY KEY,
    initial_quota_mb integer NOT NULL CHECK (initial_quota_mb > 0),
    active boolean NOT NULL DEFAULT true,
    UNIQUE (package_id, initial_quota_mb)
);
INSERT INTO tariffs(package_id, initial_quota_mb) VALUES ('DEMO_1024',1024), ('DEMO_100',100);

CREATE TABLE subscriptions (
    id uuid PRIMARY KEY,
    line_code varchar(32) NOT NULL UNIQUE REFERENCES mobile_lines,
    package_id varchar(32) NOT NULL,
    initial_quota_mb integer NOT NULL,
    FOREIGN KEY (package_id, initial_quota_mb) REFERENCES tariffs(package_id, initial_quota_mb)
);
CREATE FUNCTION reject_subscription_update() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    RAISE EXCEPTION 'Subscription is immutable' USING ERRCODE = '23514';
END;
$$;
CREATE TRIGGER immutable_subscription BEFORE UPDATE ON subscriptions
FOR EACH ROW EXECUTE FUNCTION reject_subscription_update();
