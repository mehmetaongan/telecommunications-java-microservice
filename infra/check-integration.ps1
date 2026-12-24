# Run after check.ps1. Each run creates one unique synthetic line.
$ErrorActionPreference = 'Stop'
$subPort = if ($env:SUBSCRIPTION_PORT) { $env:SUBSCRIPTION_PORT } else { 8081 }
$usagePort = if ($env:USAGE_PORT) { $env:USAGE_PORT } else { 8082 }
$subscriptions = "http://127.0.0.1:$subPort/subscriptions"
$line = 'TEST_' + [guid]::NewGuid().ToString('N').Substring(0, 20).ToUpperInvariant()
$body = @{lineCode=$line; packageId='DEMO_1024'} | ConvertTo-Json
$created = Invoke-RestMethod $subscriptions -Method Post -ContentType application/json -Body $body
$id = [guid]$created.subscriptionId
$record = Invoke-RestMethod "$subscriptions/$id"
if ($record.subscriptionId -ne "$id" -or $record.lineCode -ne $line -or $record.packageId -ne 'DEMO_1024') {
    throw "Unexpected subscription for $line"
}

$package = Invoke-RestMethod "http://127.0.0.1:$subPort/internal/subscriptions/$id/package"
if ($package.initialQuotaMb -ne 1024 -or $package.packageId -ne $record.packageId) {
    throw "Unexpected package for $id"
}

$usage = "http://127.0.0.1:$usagePort/subscriptions/$id"
$opened = Invoke-RestMethod "$usage/quota" -Method Put
if ($opened.subscriptionId -ne "$id" -or $opened.remainingMb -ne $package.initialQuotaMb) {
    throw "Quota does not match package for $id"
}

$eventId = [guid]::NewGuid().ToString()
$event = @{eventId=$eventId; amountMb=100} | ConvertTo-Json
foreach ($attempt in 1,2) {
    $result = Invoke-RestMethod "$usage/consumptions" -Method Post -ContentType application/json -Body $event
    if ($result.eventId -ne $eventId -or $result.amountMb -ne 100 -or $result.remainingMb -ne 924) {
        throw "Unexpected consumption result on attempt $attempt for $id"
    }
}
$reopened = Invoke-RestMethod "$usage/quota" -Method Put
$balance = Invoke-RestMethod "$usage/balance"
if ($reopened.remainingMb -ne 924 -or $balance.subscriptionId -ne "$id" -or $balance.remainingMb -ne 924) {
    throw "Unexpected final balance for $id"
}
Write-Output "$line ($id) 1024 MB -> 924 MB, replay and quota reopen OK"
