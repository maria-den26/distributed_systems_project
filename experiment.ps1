param(
    [string]$Algorithm = 'gossip-push',
    [ValidateRange(0,1)][double]$Loss = 0,
    [ValidateRange(0,0.999999)][double]$Failures = 0,
    [int]$Fanout = 3, [int]$Interval = 100, [int]$Delay = 0,
    [long]$Seed = 2026120700, [int]$Duration = 3000,
    [string[]]$Plan
)
$ErrorActionPreference = 'Stop'
Push-Location $PSScriptRoot
try {
    # Десятичная точка сохраняется при любой локали Windows.
    if (!$Plan) { $Plan = @("$Algorithm,$Loss,$Failures,$Seed,$Interval,$Fanout,$Delay") }
    $name = Get-Date -Format 'yyyyMMdd-HHmmss-fff'
    $Plan | Set-Content "results/$name.plan" -Encoding ascii
    docker compose run --rm runner run "/results/$name.csv" 1 $Duration plan "/results/$name.plan" | Out-Host
    if ($LASTEXITCODE) { throw 'Experiment failed' }
    $file = "results/$name.csv"
    Import-Csv $file | Format-Table algorithm,nodes,live,reached,coverage,t50_ms,t90_ms,t99_ms,messages,errors | Out-Host
    Write-Host $file
    $file
} finally { Pop-Location }
