param([ValidateRange(2,200)][int]$Nodes = 100)
$ErrorActionPreference = 'Stop'
Push-Location $PSScriptRoot
try {
    $running = docker compose ps -q
    if ($LASTEXITCODE -or $running) { throw 'Check Docker and stop the current stack first (docker compose down).' }
    New-Item -ItemType Directory -Force results | Out-Null
    ./scripts/New-Compose.ps1 -Nodes $Nodes
    docker build -q -t distributed-systems-lab:local .
    if ($LASTEXITCODE) { throw 'Build failed' }
    docker compose up -d
    if ($LASTEXITCODE) { throw 'Startup failed' }
    ./scripts/Prepare-Network.ps1
} finally { Pop-Location }
