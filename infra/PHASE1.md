# Local infrastructure check

Set JAVA_HOME to JDK 21 and start Docker Desktop with Linux containers. Run the following commands in PowerShell at the repository root.

```powershell
foreach ($service in 'subscription-service','usage-service') {
    Push-Location "services/$service"
    try {
        .\mvnw.cmd -B -ntp verify
        if ($LASTEXITCODE -ne 0) { throw "$service verify" }
    } finally { Pop-Location }
}
docker compose up -d
powershell.exe -NoProfile -ExecutionPolicy RemoteSigned -File .\infra\check.ps1
```

Compose mounts the JARs produced during verify as read-only files. Recreate the application containers when the JARs change. For a fresh environment, set a unique COMPOSE_PROJECT_NAME before starting and make sure ports 8081, 8082 and 55432 are free. PostgreSQL runs init.sql only when the data directory is empty. Each application role can create objects in its own public schema for Flyway migrations.

V1 checks connectivity and the Flyway baseline. JDBC tests bind the version value using a question mark placeholder. Bound parameters keep data separate from SQL and prevent input from altering the query structure. The initial DDL statements are static.

Demo passwords and detailed Actuator responses are for local use only. During Phase 1 the contracts describe the business endpoints. Phase 2 implements them.
