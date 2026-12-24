# Telekom MVP

[Delivery report](DELIVERY_REPORT.md) · [QA findings](qa/QA_REVIEW.md) · [Developer onboarding](GETTING_STARTED.md)

## Project overview

Two independent Spring Boot services assign a mobile package to a synthetic line and track data usage in whole megabytes for one billing period. Retrying a consumption event never charges the subscriber twice.

## Architecture

```mermaid
flowchart LR
    A[Client] -->|8081| S[subscription-service]
    A -->|8082| U[usage-service]
    U -->|HTTP GET on first initialization| S
    subgraph PostgreSQL 17
        SD[(subscription)]
        UD[(usage)]
    end
    S -->|subscription_app| SD
    U -->|usage_app| UD
```

## Technology stack

Java 21, Spring Boot 4.2.0, Spring MVC, Validation, Spring Data JPA, Hibernate, Spring JDBC, Flyway, Actuator, PostgreSQL 17, Maven Wrapper, JUnit, Testcontainers, Docker Compose and GitHub Actions.

## Clean installation

Install JDK 21, Docker Engine with Compose v2 or later, and PowerShell. On Windows, use Docker Desktop with Linux containers. Set JAVA_HOME to the JDK directory. The first build requires network access for Maven dependencies and Docker images. The wrapper supplies Maven.

Run the commands below in a fresh PowerShell session at the repository root. The unique project name creates an isolated PostgreSQL volume. Build both JARs before starting Compose, which mounts them read-only.

```powershell
$env:COMPOSE_PROJECT_NAME = 'telekom-' + [guid]::NewGuid().ToString('N').Substring(0,8)
foreach ($name in 'subscription-service','usage-service') {
    Push-Location "services/$name"
    try {
        if ($env:OS -eq 'Windows_NT') { .\mvnw.cmd -B -ntp clean verify }
        else { sh ./mvnw -B -ntp clean verify }
        if ($LASTEXITCODE) { throw "$name verify" }
    } finally { Pop-Location }
}
docker compose config -q
docker compose up -d
docker compose ps
```

The default host ports are 8081, 8082 and 55432. If they are busy, set SUBSCRIPTION_PORT, USAGE_PORT and POSTGRES_PORT to free ports before running the commands. The internal ports stay fixed. Keep the same environment for all checks. After rebuilding, run `docker compose up -d --force-recreate --no-deps subscription-service usage-service` to reload both JARs.

**Existing installations:** The English V1 baseline comment changes the Flyway checksum in both services. Use a fresh Compose project to test this revision. Before reusing an older volume, back up both databases and verify that only the comment changed in each V1 script. Review all migration checksums before applying Flyway repair separately to each affected database. Never disable validation or delete the original volume to bypass a mismatch.

## Tests

Run these scripts in order from the repository root using PowerShell 7. Windows PowerShell users can replace `pwsh -File` with `powershell.exe -NoProfile -ExecutionPolicy RemoteSigned -File` for local scripts.

```powershell
pwsh -File ./infra/check.ps1
pwsh -File ./infra/check-integration.ps1
pwsh -File ./qa/e2e.ps1
```

1. Check both Actuator endpoints, PostgreSQL connectivity, migrations V1 through V3 and database isolation in both directions.
2. Exercise all six API operations. Initialize 1024 MB, consume 100 MB, then verify that retries leave 924 MB.
3. Test concurrent requests and outage recovery. **Use an isolated environment.** This script temporarily stops the subscription service and restarts it. The tests create synthetic records.

Each service runs PostgreSQL Testcontainers during `clean verify`. Tests check rollback, stale customer updates and the single event row left after 20 concurrent retries. To build clean copies without changing local artifacts, run `pwsh -File ./qa/verify-isolated.ps1`. Switch to the printed workspace and use a separate project name and ports for Compose.

[GitHub Actions](.github/workflows/ci.yml) runs the builds, Compose checks and HTTP tests on Ubuntu for pushes, pull requests and manual runs. JUnit XML reports are retained for seven days. Inspect local logs with `docker compose logs --tail=120`. Stop the environment with `docker compose down` to preserve its named volume.

## API examples

[Subscription OpenAPI](contracts/subscription.yaml) · [Usage OpenAPI](contracts/usage.yaml) · [HTTP requests](contracts/examples.http)

The following PowerShell example uses the default ports. Adjust the URLs if you selected different ports.

```powershell
$s = 'http://127.0.0.1:8081'
$u = 'http://127.0.0.1:8082'
$json = 'application/json'
$line = 'DEMO_' + [guid]::NewGuid().ToString('N').Substring(0,12).ToUpperInvariant()
$body = @{lineCode=$line; packageId='DEMO_1024'} | ConvertTo-Json
$id = (Invoke-RestMethod "$s/subscriptions" -Method Post -ContentType $json -Body $body).subscriptionId
Invoke-RestMethod "$s/subscriptions/$id"
Invoke-RestMethod "$s/internal/subscriptions/$id/package"
Invoke-RestMethod "$u/subscriptions/$id/quota" -Method Put
$event = @{eventId=[guid]::NewGuid().ToString(); amountMb=100} | ConvertTo-Json
Invoke-RestMethod "$u/subscriptions/$id/consumptions" -Method Post -ContentType $json -Body $event
Invoke-RestMethod "$u/subscriptions/$id/balance"
```

Subscription creation returns 201. Other successful operations return 200. Available packages are DEMO_1024 and DEMO_100. Repeating the same consumption request returns the original result. Query the balance endpoint for the latest balance.

| HTTP | Meaning |
|---|---|
| 400 | Invalid identifier, body or amount |
| 404 | Subscription or quota not found |
| 409 | Line already registered or amount changed for an existing event |
| 422 | Insufficient quota |
| 503 | Package unavailable or inconsistent with its quota during initialization |

## Database design

[init.sql](infra/init.sql) runs only on an empty PostgreSQL data directory. Each application role connects only to its own database. Flyway V1 establishes the baseline and V2 creates the domain tables. Hibernate validates mappings with `ddl-auto=validate`.

| Database | Tables and constraints |
|---|---|
| subscription | A customer may own several mobile_lines. A unique line can have at most one subscription. The package ID and initial quota jointly reference tariffs. A trigger rejects subscription updates. |
| usage | quota is keyed by subscription_id. The balance must be between zero and the initial quota. usage_event uses (subscription_id, event_id) as its primary key and stores a positive amount, decision, resulting balance and timestamp. |

V3 initializes the version of existing customers to zero. In the usage database it assigns history_seq values to earlier events in timestamp and event ID order. New events use an identity column. Gaps are allowed.

## Transaction management

Creating a subscription also creates a synthetic customer and line in the same local transaction when needed. Neither service reads the other service's database. Initial quota creation fetches the package outside the write transaction. A failed lookup leaves no quota. Existing quotas work during subscription service outages.

The usage service expects 100 MB for DEMO_100 and 1024 MB for DEMO_1024. A mismatch returns 503 without creating a quota. Adding a package requires updating the contract, provider catalog and consumer validation together.

## Concurrency strategy

JPA `@Version` rejects stale customer updates and preserves the first committed change. Customer editing is internal to the service.

Consumption takes a `PESSIMISTIC_WRITE` lock on the subscription's quota row. Duplicate detection, the conditional JPQL debit and the event insert share a transaction. An insert failure rolls back the debit. Separate subscriptions use separate rows. Replays with the same key and amount return the first result. Insufficient quota decisions commit before the HTTP layer returns 422.

## Native SQL decisions

Call `history(id, null, 25)` for the first page. Pass the returned nextCursor for the same subscription to continue. A null result cursor marks the final page. The query follows the (subscription_id, history_seq) index. Page sizes range from 1 to 100 and the query reads at most one extra row to detect another page.

PostgreSQL `ON CONFLICT DO NOTHING` handles concurrent inserts without resetting balances. `INSERT ... RETURNING` returns the recorded event with its database timestamp in one statement. JDBC placeholders and named JPA parameters keep values separate from SQL text. These choices rely on PostgreSQL. See the [SQL notes](services/usage-service/SQL.md).

## Demo limitations

Use only synthetic data locally. Host ports bind to loopback. Demo passwords, detailed health responses and unauthenticated HTTP are unsuitable for production. Customer, line and tariff management and usage history are service-layer operations. Only the six documented business endpoints are exposed. Billing and period renewal are out of scope.
