# Telekom MVP · Phase 4 delivery report

Both services passed their Maven suites and end-to-end checks on an isolated Compose environment. The four [independent review findings](qa/QA_REVIEW.md) have fixes and regression coverage.

## Findings and ownership

| Finding | Owner | Resolution |
|---|---|---|
| QA-01 · Medium | usage_dev | SubscriptionClient accepts 100 MB for DEMO_100 and 1024 MB for DEMO_1024. Both mismatches returned 503 and created zero quota records in HTTP integration tests. |
| QA-02 · Medium | subscription_dev | JPA versioning and migration V3 protect Customer. A stale update failed and the first committed change survived. |
| QA-03 · Low | usage_dev | UsageService returns 1–100 events per page. Tests cover empty history, interleaved events, ordering, duplicates and invalid limits. |
| QA-04 · Low | Lead session | The standard Maven suite now verifies rollback of customer and line creation and quota debits when PostgreSQL rejects the final write. |

The former QA-01 and QA-02 characterization tests now fail if either issue returns. Endpoint paths, request fields, response schemas and error codes are unchanged.

## Changed files

- Subscription service: Customer.java, [V3 migration](services/subscription-service/src/main/resources/db/migration/V3__customer_version.sql) and [SubscriptionRollbackTests.java](services/subscription-service/src/test/java/demo/telekom/subscription/SubscriptionRollbackTests.java).
- Usage service: SubscriptionClient.java, UsageService.java, [V3 migration](services/usage-service/src/main/resources/db/migration/V3__history_cursor.sql), UsageIntegrationTests.java and [UsageRollbackTests.java](services/usage-service/src/test/java/demo/telekom/usage/UsageRollbackTests.java).
- Shared files include [CI](.github/workflows/ci.yml), [README](README.md), [isolated verification](qa/verify-isolated.ps1), [migration and permission checks](infra/check.ps1), the QA review and this report.

## Build and database checks

From the project root, run `powershell.exe -NoProfile -ExecutionPolicy RemoteSigned -File qa/verify-isolated.ps1`. The verified source and POM copies matched the workspace. No previous target output was used. Maven and Docker caches were retained.

| Service | Command | Passed | Failed | Skipped |
|---|---|---:|---:|---:|
| subscription-service | `mvnw.cmd -B -ntp clean verify` | 10 | 0 | 0 |
| usage-service | `mvnw.cmd -B -ntp clean verify` | 12 | 0 | 0 |

Flyway applied V1 through V3 to empty databases. A separate PostgreSQL 17 instance ran V2 SQL, synthetic inserts and V3 SQL through psql. The existing customer retained its alias and started at version zero. Two older events inserted in reverse timestamp order and a new event appeared in the expected sequence. The test used a small dataset. V3 migration duration on large histories was not measured.

## Compose and end-to-end results

The local delivery run used a new network and an empty volume. Commands included `docker compose config -q`, `docker compose up -d`, `infra/check.ps1`, `infra/check-integration.ps1`, `qa/e2e.ps1` and `docker compose ps`.

- Both Actuator endpoints and PostgreSQL connections were UP. Both cross-database connections were denied.
- Consuming 100 MB from 1024 MB, retrying and reopening left 924 MB.
- Only one of two concurrent 80 MB requests succeeded on a 100 MB quota. The balance was 20 MB. Twenty retries of a single 10 MB event left 90 MB. An internal PostgreSQL test confirmed a single event row.
- One of six simultaneous registrations succeeded. Eight simultaneous initializations returned the same 100 MB balance. Invalid input, conflicting amounts and insufficient quota returned 400, 409 and 422 respectively.
- With the subscription container stopped, initial quota creation returned 503 and balance lookup returned 404. Local consumption and reopening returned 90 MB. A new quota opened with 100 MB after recovery.

## Environment and limitations

The original local delivery environment used Compose project `telekomqa0b7f3c90` under `target/telekomqa0b7f3c90`, with loopback ports 28081, 28082 and 55434. To stop that project without removing data, run `docker compose -p telekomqa0b7f3c90 stop`. Follow the [clean installation instructions](README.md#clean-installation) for a new revision.

GitHub Actions runs both Maven builds, Compose checks and HTTP tests. JUnit reports are available for seven days. The workflow uses upload-artifact v7 on Node.js 24. See the repository's Actions tab for current results. The project is a local demo with synthetic data. No production deployment is included.
