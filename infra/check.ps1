# Run from the project root after docker compose up -d.
$ErrorActionPreference = 'Stop'
$ports = @(8081,8082)
if ($env:SUBSCRIPTION_PORT) { $ports[0] = $env:SUBSCRIPTION_PORT }
if ($env:USAGE_PORT) { $ports[1] = $env:USAGE_PORT }
foreach ($port in $ports) {
    $deadline = (Get-Date).AddSeconds(90)
    do {
        try {
            $health = Invoke-RestMethod "http://127.0.0.1:$port/actuator/health" -TimeoutSec 5
            if ($health.status -eq 'UP' -and $health.components.db.status -eq 'UP' -and
                $health.components.db.details.database -eq 'PostgreSQL') { break }
        } catch {
            if ((Get-Date) -ge $deadline) { throw }
        }
        if ((Get-Date) -ge $deadline) { throw "Database health failed on $port" }
        Start-Sleep -Seconds 2
    } while ($true)
    Write-Output "$port UP / PostgreSQL UP"
}

foreach ($service in 'subscription','usage') {
    foreach ($database in 'subscription','usage') {
        $user = "${service}_app"
        $ErrorActionPreference = 'Continue'
        $result = docker compose exec -T -e PGPASSWORD=demo_$service postgres psql -h 127.0.0.1 -U $user -d $database -Atc "SELECT current_user, current_database(), count(distinct version) FROM flyway_schema_history WHERE version IN ('1','2','3') AND success" 2>&1
        $ErrorActionPreference = 'Stop'
        if ($database -eq $service) {
            if ($LASTEXITCODE -ne 0 -or "$result" -ne "$user|$database|3") { throw "$result" }
            Write-Output "$user -> $database OK / V1 + V2 + V3 OK"
        } else {
            if ($LASTEXITCODE -eq 0 -or "$result" -notmatch 'permission denied for database') {
                throw "Unexpected result for $user -> $database ($result)"
            }
            Write-Output "$user -> $database DENIED"
        }
    }
}
