param([Parameter(Mandatory)][string]$Output)
$ErrorActionPreference = 'Stop'
$ids = @(docker ps -q --filter label=com.docker.compose.project=distributed-systems-project)
$records = @()
foreach ($containerId in $ids) {
    $name = docker inspect --format '{{.Name}}' $containerId
    if ($name -notmatch '^/distributed-systems-project-node-\d+-1$') { continue }
    $snmp = @(docker exec $containerId cat /proc/net/snmp)
    if ($LASTEXITCODE -ne 0) { throw "Could not read network counters: $name" }
    $udpLines = @($snmp | Where-Object { $_ -like 'Udp:*' })
    $headers = $udpLines[0] -split '\s+'
    $values = $udpLines[1] -split '\s+'
    $record = [ordered]@{node=$name; container=$containerId}
    for ($i=1; $i -lt $headers.Length; $i++) { $record[$headers[$i]]=[long]$values[$i] }
    $records += [pscustomobject]$record
}
if ($records.Count -eq 0) { throw 'No running project nodes.' }
$records | ConvertTo-Json | Set-Content -LiteralPath $Output
Write-Host "Captured UDP kernel counters for $($records.Count) nodes -> $Output"
