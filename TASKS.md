# Phase 1 — Contracts and infrastructure

The lead session prepares two OpenAPI files, sample requests, error codes and two isolated databases on one PostgreSQL instance using Compose. Create separate Maven projects and health checks. Verify that both services start from scratch, connect to their databases and cannot access each other's databases.

# Phase 2 — Parallel development

Run subscription_dev and usage_dev in parallel. Keep the contracts fixed. Implement subscription creation and lookup, internal package lookup, quota initialization, consumption and balance lookup. Wait for both agents and run Maven verify separately for each service.

Use one billing period and integer MB. Quota initialization uses an idempotent PUT. Obtain the quota from the subscription service. If it is unavailable on first use, return 503 without creating a record. Existing quotas must support local consumption.

Identify each event by (subscription_id, event_id). For the same amount, return the original result. For a different amount, return 409. Record insufficient quota decisions too. Enforce positive amounts and nonnegative balances in the database.

# Phase 3 — Independent verification

Start qa_review. Initialize 1024 MB, debit 100 MB, replay the event and reopen the quota. Expect 924 MB. Changing the amount for the same key must return 409. Zero and negative amounts must return 400.

On a fresh 100 MB quota, submit two concurrent 80 MB requests with different IDs. Expect one success and 20 MB left. On another 100 MB quota, submit the same 10 MB event 20 times in parallel. Expect 90 MB left and one event row. Verify the row count in a service integration test. Test a subscription service outage.

# Phase 4 — Delivery

Assign findings to the responsible developers. Rerun both Maven builds, Compose checks and end-to-end tests. Include clean setup, example calls, architecture, SQL decisions and demo limitations in the delivery documentation and exercise the checks in CI. Use a fresh environment without deleting existing data.
