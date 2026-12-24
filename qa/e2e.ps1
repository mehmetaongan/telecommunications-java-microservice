# Run from the repository root against an isolated Compose project.
[CmdletBinding()]
param([switch]$SkipOutage)

$ErrorActionPreference = 'Stop'
Add-Type -AssemblyName System.Net.Http
$subscriptionPort = if ($env:SUBSCRIPTION_PORT) { [int]$env:SUBSCRIPTION_PORT } else { 8081 }
$usagePort = if ($env:USAGE_PORT) { [int]$env:USAGE_PORT } else { 8082 }
$subscriptions = "http://127.0.0.1:$subscriptionPort/subscriptions"
$usage = "http://127.0.0.1:$usagePort/subscriptions"
$project = $env:COMPOSE_PROJECT_NAME
if (!$SkipOutage) {
    if (!$project) { throw 'Set COMPOSE_PROJECT_NAME to an isolated test project.' }
    foreach ($name in 'subscription','usage') {
        $containerPort = if ($name -eq 'subscription') { 8081 } else { 8082 }
        $hostPort = if ($name -eq 'subscription') { $subscriptionPort } else { $usagePort }
        $published = docker compose -p $project port "$name-service" $containerPort
        if ($LASTEXITCODE -ne 0 -or "$published" -ne "127.0.0.1:$hostPort") {
            throw "Check project and port for $name-service before running outage test."
        }
    }
}

$handler = [System.Net.Http.HttpClientHandler]::new()
$handler.MaxConnectionsPerServer = 24
$handler.UseProxy = $false
$client = [System.Net.Http.HttpClient]::new($handler)
$client.Timeout = [TimeSpan]::FromSeconds(20)

function Start-ApiCall($method, $url, $body) {
    $request = [System.Net.Http.HttpRequestMessage]::new([System.Net.Http.HttpMethod]::new($method), $url)
    if ($null -ne $body) {
        $request.Content = [System.Net.Http.StringContent]::new(
            ($body | ConvertTo-Json -Compress), [Text.Encoding]::UTF8, 'application/json')
    }
    $client.SendAsync($request)
}

function Read-ApiCall($task, [int[]]$allowed, $code) {
    $response = $task.GetAwaiter().GetResult()
    try {
        $status = [int]$response.StatusCode
        $raw = $response.Content.ReadAsStringAsync().GetAwaiter().GetResult()
        $url = $response.RequestMessage.RequestUri
        if ($status -notin $allowed) { throw "$url expected $allowed, got $status $raw" }
        $data = $raw | ConvertFrom-Json
        if ($code -and ($data.code -cne $code -or !$data.message)) { throw "$url expected $code, got $raw" }
        [pscustomobject]@{Status=$status; Data=$data}
    } finally {
        $response.RequestMessage.Dispose()
        $response.Dispose()
    }
}

function Invoke-ApiCall($method, $url, $body, $status, $code) {
    (Read-ApiCall (Start-ApiCall $method $url $body) $status $code).Data
}

function Assert-Balance($data, $expected) {
    if ($data.remainingMb -ne $expected) { throw "Expected $expected MB, got $($data.remainingMb)" }
}

function New-TestLine($mb) {
    $line = [guid]::NewGuid().ToString('N').ToUpperInvariant()
    $body = @{lineCode=$line; packageId="DEMO_$mb"}
    $created = Invoke-ApiCall POST $subscriptions $body 201
    $id = [guid]$created.subscriptionId
    $record = Invoke-ApiCall GET "$subscriptions/$id" $null 200
    if ($record.lineCode -cne $line -or $record.packageId -cne $body.packageId) { throw "Invalid subscription $id" }
    "$usage/$id"
}

function Test-ParallelConsumption([bool]$duplicate) {
    $url = New-TestLine 100
    Assert-Balance (Invoke-ApiCall PUT "$url/quota" $null 200) 100
    $count = if ($duplicate) { 20 } else { 2 }
    $amount = if ($duplicate) { 10 } else { 80 }
    $eventId = [guid]::NewGuid().ToString()
    # Dispatch all requests before awaiting any HTTP response.
    $tasks = foreach ($i in 1..$count) {
        if (!$duplicate) { $eventId = [guid]::NewGuid().ToString() }
        Start-ApiCall POST "$url/consumptions" @{eventId=$eventId;amountMb=$amount}
    }
    $accepted = 0
    foreach ($task in $tasks) {
        $reply = Read-ApiCall $task @(200,422)
        if ($reply.Status -eq 200) {
            $accepted++
            Assert-Balance $reply.Data (100 - $amount)
        } elseif ($reply.Data.code -cne 'INSUFFICIENT_QUOTA') { throw 'Wrong rejection code' }
    }
    $expected = if ($duplicate) { 20 } else { 1 }
    if ($accepted -ne $expected) { throw "Expected $expected successful responses, got $accepted" }
    Assert-Balance (Invoke-ApiCall GET "$url/balance" $null 200) (100 - $amount)
    Write-Host "PASS parallel $count x $amount MB, $accepted HTTP 200, balance $(100 - $amount) MB"
}

function Test-RacesAndRejections {
    $body = @{lineCode=[guid]::NewGuid().ToString('N').ToUpperInvariant();packageId='DEMO_100'}
    $calls = foreach ($i in 1..6) { Start-ApiCall POST $subscriptions $body }
    $created = @()
    foreach ($call in $calls) {
        $reply = Read-ApiCall $call @(201,409)
        if ($reply.Status -eq 201) { $created += $reply.Data.subscriptionId }
        elseif ($reply.Data.code -cne 'LINE_ALREADY_EXISTS') { throw 'Wrong duplicate line error' }
    }
    if ($created.Count -ne 1) { throw 'Same line created more or less than once' }
    $url = "$usage/$($created[0])"
    $opens = foreach ($i in 1..8) { Start-ApiCall PUT "$url/quota" }
    foreach ($call in $opens) { Assert-Balance (Read-ApiCall $call 200).Data 100 }

    $event = @{eventId=[guid]::NewGuid().ToString();amountMb=101}
    foreach ($i in 1,2) {
        $null = Invoke-ApiCall POST "$url/consumptions" $event 422 INSUFFICIENT_QUOTA
    }
    $event.amountMb = 1
    $null = Invoke-ApiCall POST "$url/consumptions" $event 409 EVENT_AMOUNT_CONFLICT
    foreach ($amount in 1.5,'10',2147483648) {
        $null = Invoke-ApiCall POST "$url/consumptions" @{eventId=[guid]::NewGuid().ToString();amountMb=$amount} 400 INVALID_REQUEST
    }
    Assert-Balance (Invoke-ApiCall GET "$url/balance" $null 200) 100
    $final = @{eventId=[guid]::NewGuid().ToString();amountMb=100}
    Assert-Balance (Invoke-ApiCall POST "$url/consumptions" $final 200) 0
    $final.eventId = [guid]::NewGuid().ToString()
    $null = Invoke-ApiCall POST "$url/consumptions" $final 422 INSUFFICIENT_QUOTA
    Assert-Balance (Invoke-ApiCall GET "$url/balance" $null 200) 0
    Write-Host 'PASS line and quota races, replayed rejection, invalid amounts and zero floor'
}

function Test-Outage {
    $fresh = New-TestLine 100
    $existing = New-TestLine 100
    Assert-Balance (Invoke-ApiCall PUT "$existing/quota" $null 200) 100
    try {
        docker compose -p $project stop subscription-service
        if ($LASTEXITCODE) { throw 'Could not stop subscription service' }
        $null = Invoke-ApiCall PUT "$fresh/quota" $null 503 SUBSCRIPTION_UNAVAILABLE
        $null = Invoke-ApiCall GET "$fresh/balance" $null 404 QUOTA_NOT_FOUND
        $event = @{eventId=[guid]::NewGuid().ToString();amountMb=10}
        Assert-Balance (Invoke-ApiCall POST "$existing/consumptions" $event 200) 90
        Assert-Balance (Invoke-ApiCall PUT "$existing/quota" $null 200) 90
    } finally {
        docker compose -p $project start subscription-service
        if ($LASTEXITCODE) { throw 'Failed to restart subscription-service' }
        $deadline = [datetime]::UtcNow.AddSeconds(90)
        do {
            try {
                $health = Invoke-RestMethod "http://127.0.0.1:$subscriptionPort/actuator/health" -TimeoutSec 3
                if ($health.status -eq 'UP') { break }
            } catch { if ([datetime]::UtcNow -ge $deadline) { throw } }
            if ([datetime]::UtcNow -ge $deadline) { throw 'Subscription service did not recover' }
            Start-Sleep -Seconds 2
        } while ($true)
    }
    Assert-Balance (Invoke-ApiCall PUT "$fresh/quota" $null 200) 100
    Write-Host 'PASS outage, local consumption and recovery'
}

try {
    $url = New-TestLine 1024
    Assert-Balance (Invoke-ApiCall PUT "$url/quota" $null 200) 1024
    $event = @{eventId=[guid]::NewGuid().ToString();amountMb=100}
    foreach ($i in 1,2) {
        Assert-Balance (Invoke-ApiCall POST "$url/consumptions" $event 200) 924
    }
    Assert-Balance (Invoke-ApiCall PUT "$url/quota" $null 200) 924
    $event.amountMb = 101
    $null = Invoke-ApiCall POST "$url/consumptions" $event 409 EVENT_AMOUNT_CONFLICT
    foreach ($value in 0,-1) {
        $event.amountMb = $value
        $null = Invoke-ApiCall POST "$url/consumptions" $event 400 INVALID_REQUEST
    }
    Assert-Balance (Invoke-ApiCall GET "$url/balance" $null 200) 924
    Write-Host 'PASS replay, quota reopen, 409 and 400, balance 924 MB'
    Test-ParallelConsumption $false
    Test-ParallelConsumption $true
    Test-RacesAndRejections
    $null = Invoke-ApiCall GET "$subscriptions/1-1-1-1-1" $null 400 INVALID_REQUEST
    $null = Invoke-ApiCall GET "$usage/1-1-1-1-1/balance" $null 400 INVALID_REQUEST
    $null = Invoke-ApiCall POST $subscriptions @{lineCode=[datetime]::UtcNow.Ticks;packageId='DEMO_100'} 400 INVALID_REQUEST
    Write-Host 'PASS malformed UUID and numeric line validation'
    if (!$SkipOutage) { Test-Outage } else { Write-Host 'SKIP outage' }
} finally {
    $client.Dispose()
}
