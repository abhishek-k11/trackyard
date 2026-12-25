# Measures how fast Trackyard is on this computer. Takes about 5 minutes.
#   powershell -ExecutionPolicy Bypass -File loadtest\run.ps1
# It uses a temporary database and removes it afterwards. Your own data is not touched.
param([int]$Jobs = 20000)

$ErrorActionPreference = 'Stop'
$composeFile = Join-Path $PSScriptRoot 'compose.yml'
$results = Join-Path $PSScriptRoot 'results'

function Compose {
    docker compose --progress quiet -f $composeFile @args
    if ($LASTEXITCODE -ne 0) { throw "This step failed: docker compose $args" }
}

function Sql($query) {
    Compose exec -T db psql -U trackyard -At -c $query
}

function SqlFile($name) {
    # The answer is one line such as 20000|20000|1500|900
    (Compose exec -T db psql -U trackyard -At -f "/loadtest/$name") -split '\|'
}

function Add-Jobs($mode) {
    Compose run --rm -T -e "MODE=$mode" -e "JOBS=$Jobs" k6 |
        Out-File -Encoding utf8 (Join-Path $results "k6-$mode.txt")
}

function Wait-UntilDone {
    $deadline = (Get-Date).AddMinutes(10)
    do {
        if ((Get-Date) -gt $deadline) { throw 'The jobs did not finish within 10 minutes' }
        Start-Sleep -Seconds 2
        $left = Sql "SELECT count(*) FROM jobs WHERE status IN ('PENDING', 'RUNNING')"
    } while ([int]$left -gt 0)
}

if (-not (docker images -q trackyard)) {
    Write-Host 'Build Trackyard first: docker compose build'
    exit 1
}
New-Item -ItemType Directory -Force $results | Out-Null

try {
    Compose down -v
    Compose up -d --wait db
    Compose up -d api

    $cpu = (Get-CimInstance Win32_Processor | Select-Object -First 1).Name.Trim()
    $lines = @(
        "Date: $(Get-Date -Format 'yyyy-MM-dd HH:mm')",
        "Computer: $cpu, $(docker info --format '{{.NCPU}}') CPUs for Docker",
        "Jobs per round: $Jobs",
        '',
        '| Workers | Jobs added per second | Jobs finished per second | Completed | Ran exactly once |',
        '|---|---|---|---|---|'
    )

    foreach ($workers in 1, 2, 4) {
        Write-Host "Round with $workers worker(s): adding $Jobs jobs..."
        Add-Jobs 'fill'
        Write-Host '  running them...'
        Compose up -d --no-recreate --scale "worker=$workers" worker
        Wait-UntilDone
        $done, $once, $added, $finished = SqlFile 'speed.sql'
        Write-Host "  $finished jobs per second"
        $lines += "| $workers | $added | $finished | $done | $once |"
        Compose rm --stop --force worker
        Sql 'TRUNCATE jobs CASCADE' | Out-Null
    }

    Write-Host 'Waiting time with 2 workers and 100 new jobs per second...'
    Compose up -d --no-recreate --scale worker=2 worker
    Start-Sleep -Seconds 10
    Add-Jobs 'steady'
    Wait-UntilDone
    $median, $p95, $p99, $longest = SqlFile 'waiting.sql'
    $lines += '', '| Waiting time before a job starts | ms |', '|---|---|'
    $lines += "| Median | $median |", "| 95% start within | $p95 |", "| 99% start within | $p99 |", "| Longest | $longest |"

    $lines | Out-File -Encoding ascii (Join-Path $results 'results.md')
    Write-Host ''
    $lines | ForEach-Object { Write-Host $_ }
} finally {
    docker compose --progress quiet -f $composeFile down -v
}
