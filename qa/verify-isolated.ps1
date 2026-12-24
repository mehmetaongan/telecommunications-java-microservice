$ErrorActionPreference='Stop'
$stage = Join-Path $PWD ('target/telekomqa' + [guid]::NewGuid().ToString('N').Substring(0,8))
Write-Host "QA workspace $stage"
New-Item -ItemType Directory "$stage\services" | Out-Null
Copy-Item compose.yaml,infra,contracts,qa $stage -Recurse
foreach($name in 'subscription-service','usage-service'){
    $dir="$stage\services\$name"
    New-Item -ItemType Directory $dir | Out-Null
    foreach ($file in 'pom.xml','mvnw','mvnw.cmd','src','.mvn') {
        Copy-Item "services\$name\$file" $dir -Recurse -Force
    }
}
Set-Location $stage
$ErrorActionPreference='Continue'
$failed=0
foreach($name in 'subscription-service','usage-service'){
    Push-Location "services\$name"
    if ($env:OS -eq 'Windows_NT') { .\mvnw.cmd -B -ntp clean verify *> verify.log }
    else { sh ./mvnw -B -ntp clean verify *> verify.log }
    if($LASTEXITCODE){$failed=1}
    Select-String -Path verify.log -Pattern 'BUILD |Tests run:|\[ERROR\]' | Select-Object -Last 8
    Pop-Location
}
exit $failed
