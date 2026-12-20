param([switch]$Demo, [switch]$Preview, [int]$Nodes = 0)
$ErrorActionPreference = 'Stop'
Push-Location $PSScriptRoot
try {
    $cfg = Get-Content study.json -Raw | ConvertFrom-Json
    $sizes = @($cfg.sizes)
    if ($Demo) { $sizes = @(100) }
    if ($Nodes) { $sizes = @($sizes | Where-Object { $_ -eq $Nodes }) }
    if (!$sizes.Count) { throw 'Unknown network size' }
    foreach ($size in $sizes) {
        # На дополнительных размерах повторяем только базовый сценарий.
        $plan = @(
            foreach ($seed in $cfg.seeds) {
                foreach ($pair in $cfg.scenarios) {
                    $loss, $failure = $pair
                    if ($size -ne 100 -and ($loss -or $failure)) { continue }
                    if ($Demo -and ($loss -or $failure) -and !($loss -eq 0.1 -and $failure -eq 0.1)) { continue }
                    foreach ($a in $cfg.algorithms) {
                        "$a,$loss,$failure,$seed,$($cfg.interval),3,0"
                    }
                }
                if ($Demo) { break }
                if ($size -eq 100) {
                    foreach ($k in $cfg.fanouts) {
                        foreach ($a in $cfg.algorithms) {
                            if ($a -like 'gossip-*') { "$a,0,0,$seed,$($cfg.interval),$k,0" }
                        }
                    }
                }
            }
        )
        Write-Host "$size nodes / $($plan.Count) runs"
        if ($Preview) { $plan; continue }
        $python = '.\.venv\Scripts\python.exe'
        if (!(Test-Path $python)) { throw 'Install Python dependencies first (README)' }
        $existing = docker compose ps -q
        if ($LASTEXITCODE -or $existing) { throw 'Check Docker and stop existing stack first' }
        try {
            ./start.ps1 -Nodes $size
            # Прогрев не включаем в выборку исследования.
            $warmup = ./experiment.ps1 -Plan $plan[0..5] -Duration $cfg.duration
            $tag = Get-Date -Format 'yyyyMMdd-HHmmss'
            ./scripts/Capture-Network.ps1 -Output "results/$tag-before.json"
            $file = ./experiment.ps1 -Plan $plan -Duration $cfg.duration
            ./scripts/Capture-Network.ps1 -Output "results/$tag-after.json"
            & $python scripts/check_network.py "results/$tag-before.json" "results/$tag-after.json"
            if ($LASTEXITCODE) { throw 'UDP errors' }
            & $python scripts/analyze.py $file
            if ($LASTEXITCODE) { throw 'Analysis failed' }
        } finally {
            docker compose down
            if ($LASTEXITCODE) { throw 'Check Docker cleanup' }
        }
    }
} finally { Pop-Location }
