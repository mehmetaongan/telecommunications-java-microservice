# Phase 3 independent review

**Phase 4 update.** The findings below describe the original implementation. See the [delivery report](../DELIVERY_REPORT.md) for the fixes. The two characterization tests now reject the previous behavior. History uses cursor pagination and rollback tests run during Maven verify.

The qa_review agent independently inspected Java sources, migrations and tests for both services. The lead session used isolated tests to check the findings. The local demo had no Critical or High findings, two Medium findings and two Low findings. The QA suite closed one coverage gap during this review. Production code was unchanged during Phase 3.

## QA-01 · Medium · Inconsistent package and quota

**Files** — [SubscriptionClient.java](../services/usage-service/src/main/java/demo/telekom/usage/SubscriptionClient.java) and [UsageService.java](../services/usage-service/src/main/java/demo/telekom/usage/UsageService.java).

The client checked the package code and positive amount independently. A provider returning 1024 MB for DEMO_100 could create a persistent incorrect balance. Reopening a quota preserves its current balance.

**Reproduction.** Configure the UsageIntegrationTests HTTP stub to return HTTP 200 and `{"packageId":"DEMO_100","initialQuotaMb":1024}` for a new subscription. Open the quota and query its balance.

**Evidence.** The [client test](../services/usage-service/src/test/java/demo/telekom/usage/UsageRollbackTests.java) confirmed acceptance of the invalid response. Persistence was inferred from the code path. The real provider's initial tariffs were consistent.

**Recommendation.** Validate the package and amount together. Return 503 without storing a quota when they disagree. Test both tariff mappings.

## QA-02 · Medium · Concurrent customer updates

**Files** — [Customer.java](../services/subscription-service/src/main/java/demo/telekom/subscription/Customer.java) and [CustomerService.java](../services/subscription-service/src/main/java/demo/telekom/subscription/CustomerService.java).

Customer alias changes did not check the record version. Two transactions reading the same state could silently overwrite each other. This operation is internal.

**Reproduction and evidence.** The [PostgreSQL test](../services/subscription-service/src/test/java/demo/telekom/subscription/SubscriptionRollbackTests.java) read INITIAL in two overlapping transactions. One committed FIRST_COMMIT. The other saved STALE_WRITE using the earlier read. Both succeeded and the first change was lost.

**Recommendation.** Add a version column and JPA @Version to reject stale writes. Verify the first committed value survives. If last-writer-wins is intentional, document that policy.

## QA-03 · Low · Unbounded usage history

**File** — [UsageService.java](../services/usage-service/src/main/java/demo/telekom/usage/UsageService.java).

The history method loaded all accepted and rejected events in one query. Even an exhausted quota can accumulate new rejection events.

**Reproduction.** Use Testcontainers to create increasing numbers of rejected events with distinct IDs for one subscription. Compare the returned list size and memory consumption.

**Evidence.** The SQL lacked a limit. Memory impact was not benchmarked. The method had no public HTTP endpoint.

**Recommendation.** Use bounded pages with a stable indexed cursor. Phase 4 introduced a sequence-based cursor.

## QA-04 · Low · Missing rollback coverage after a debit

**Files** — [UsageService.java](../services/usage-service/src/main/java/demo/telekom/usage/UsageService.java) and [UsageIntegrationTests.java](../services/usage-service/src/test/java/demo/telekom/usage/UsageIntegrationTests.java).

The existing tests rejected isolated SQL operations without checking whether a failed JDBC event insert also rolled back the JPA debit.

**Reproduction and evidence.** On a temporary database, a constraint rejected a 17 MB event. The balance remained 100 MB and history was empty. Retrying the same ID with an allowed 10 MB amount left 90 MB. Failing the final subscription write also rolled back the customer and line.

**Recommendation.** Keep both failure injection tests in the standard Maven suite. Never add these constraints to persistent databases.

## Additional checks

- The service locks the quota before reading events. The composite key, conditional update and database constraints protect against duplicate debits and negative balances. Rejections commit before HTTP 422.
- A unique index and conflict handling protect concurrent line registrations. Subscription and synthetic customer creation share a transaction.
- Static review found no N+1 loop or missing index required by active queries. Query plans and load performance were not measured.
- The package request runs outside the write transaction with connection and read timeouts. A missing subscription maps to 404. Other client failures map to 503. Local consumption needs no remote call.
- Earlier short UUID and numeric line-code issues were covered by validation and regression tests.

## Reproduce the checks

From the repository root, use Windows PowerShell, JDK 21 with JAVA_HOME and a running Docker engine. The script creates a clean copy under target and runs Maven Wrapper clean verify separately in each service.

```powershell
powershell.exe -NoProfile -ExecutionPolicy RemoteSigned -File qa/verify-isolated.ps1
if ($LASTEXITCODE) { throw 'verify' }
$stage = Read-Host 'Enter the full path printed on the QA workspace line'
Push-Location $stage
try {
    $env:COMPOSE_PROJECT_NAME = Split-Path $stage -Leaf
    $env:SUBSCRIPTION_PORT = '28081'
    $env:USAGE_PORT = '28082'
    $env:POSTGRES_PORT = '55434'
    docker compose config -q
    if ($LASTEXITCODE) { throw 'compose config' }
    docker compose up -d
    if ($LASTEXITCODE) { throw 'compose up' }
    foreach ($test in 'infra/check.ps1','infra/check-integration.ps1','qa/e2e.ps1') {
        powershell.exe -NoProfile -ExecutionPolicy RemoteSigned -File $test
        if ($LASTEXITCODE) { throw $test }
    }
} finally {
    docker compose stop
    Pop-Location
}
```

In Phase 3, each service ran ten tests. Sixteen existing tests and two rollback checks passed. Two characterization tests reproduced QA-01 and QA-02. Their assertions changed in Phase 4.

Compose checks confirmed database isolation, migrations and health. Replay left 924 MB. Two competing 80 MB events left 20 MB. Twenty parallel retries of a single 10 MB event left 90 MB and one row. One of six concurrent line creations succeeded. Eight concurrent quota requests returned 100 MB. Rejection replay, conflicts, invalid inputs and zero balance checks passed. During the outage, initialization returned 503 and balance lookup returned 404. Existing quotas remained usable and new initialization succeeded after recovery.
