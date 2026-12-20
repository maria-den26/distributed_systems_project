# Make neighbour resolution deterministic without changing Docker VM sysctls.
# A short-lived helper gets NET_ADMIN only in each project's node network namespace.
param()
$ErrorActionPreference = 'Stop'
$projectRoot = Split-Path $PSScriptRoot -Parent
$networkName = 'distributed-systems-project_default'
$networkJson = docker network inspect $networkName
if ($LASTEXITCODE -ne 0) { throw 'Start the Compose stack first.' }
$network = ($networkJson | ConvertFrom-Json)[0]
$nodes = @($network.Containers.PSObject.Properties | Where-Object { $_.Value.Name -match '^distributed-systems-project-node-\d+-1$' })
if ($nodes.Count -lt 2) { throw 'Expected at least two project nodes.' }
$commands = @('set -eu')
foreach ($node in $nodes) {
    $ip = ($node.Value.IPv4Address -split '/')[0]
    $mac = $node.Value.MacAddress
    if ($ip -notmatch '^\d+\.\d+\.\d+\.\d+$' -or $mac -notmatch '^([0-9a-f]{2}:){5}[0-9a-f]{2}$') { throw 'Unexpected endpoint address.' }
    $commands += "arp -i eth0 -s $ip $mac"
}
$setupPath = Join-Path $projectRoot 'results/neighbors.sh'
[System.IO.File]::WriteAllText($setupPath, ($commands -join "`n") + "`n", [System.Text.UTF8Encoding]::new($false))
$completed = 0
foreach ($node in $nodes) {
    docker run --rm --cap-add NET_ADMIN --network "container:$($node.Name)" --entrypoint sh --mount "type=bind,source=$setupPath,target=/neighbors.sh,readonly" distributed-systems-lab:local /neighbors.sh
    if ($LASTEXITCODE -ne 0) { throw "Neighbour setup failed: $($node.Value.Name)" }
    $completed++
    if ($completed % 10 -eq 0) { Write-Host "Prepared $completed / $($nodes.Count) node namespaces" }
}
Write-Host 'Static neighbours installed. Re-run after every Compose recreation.'
