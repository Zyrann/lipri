param(
    [Parameter(Mandatory = $true)][ValidatePattern('^[a-zA-Z0-9_-]+$')][string]$Label,
    [ValidateRange(1, 50)][int]$Runs = 10,
    [ValidateRange(0, 600)][int]$SettleSeconds = 180,
    [string]$Only = 'bone+bottem',
    [ValidateRange(1, 65535)][int]$ServerPort = 25565,
    [switch]$ProfileGame,
    [switch]$PredictionDebug
)

# The server must already be running. All game launches are visible, with no focus or mouse grab.
# Each run keeps its own result, server log slice, output and trace. Any flag or missing artifact ends the series.
$ErrorActionPreference = 'Stop'
$sbRoot = Split-Path -Parent $PSScriptRoot
$sbServerLog = Join-Path $sbRoot 'testserver\server\logs\latest.log'
$sbResult = Join-Path $sbRoot 'run-servertest\smartbuilder\servertest-result.txt'
$sbSummary = Join-Path $sbRoot "build\grim-$Label-summary.txt"
if (-not (Test-Path -LiteralPath $sbServerLog)) { throw 'Start the Grim test server before running this script.' }
if (Test-Path -LiteralPath $sbSummary) { throw "This series already exists: $sbSummary. Choose a new label to preserve its evidence." }
Set-Location -LiteralPath $sbRoot
"Series $Label started $(Get-Date -Format 'yyyy-MM-dd HH:mm:ss'); runs=$Runs; settle=$SettleSeconds seconds; only=$Only; port=$ServerPort" |
    Set-Content -LiteralPath $sbSummary
Start-Sleep -Seconds $SettleSeconds

for ($sbRun = 1; $sbRun -le $Runs; $sbRun++) {
    if (-not (Get-NetTCPConnection -LocalPort $ServerPort -State Listen -ErrorAction SilentlyContinue)) {
        throw "No test server or jitter proxy is listening on port $ServerPort. Start it before launching Minecraft."
    }
    $sbPrefix = Join-Path $sbRoot "build\grim-$Label-$sbRun"
    # Windows file metadata can lag while Paper still has the log open.
    $sbStartStream = [IO.File]::Open($sbServerLog, [IO.FileMode]::Open, [IO.FileAccess]::Read, [IO.FileShare]::ReadWrite)
    try { $sbOffset = $sbStartStream.Length } finally { $sbStartStream.Dispose() }
    $sbStarted = Get-Date
    Write-Output "Starting run $sbRun of $Runs."
    # Full prediction dumps are diagnostic only; normal acceptance still checks every Grim flag and records every client tick.
    $sbDebug = if ($PredictionDebug) { 'true' } else { 'false' }
    $sbGradleArgs = @('runServertest', '-Pvisible=true', "-Ponly=$Only", "-PtestServerPort=$ServerPort", "-Pgrimdebug=$sbDebug", '--console=plain', '--offline', '-x', 'downloadAssets',
        '--no-daemon', '-Dorg.gradle.jvmargs=-Xmx512m -XX:ActiveProcessorCount=2', '--max-workers=1')
    if ($ProfileGame) { $sbGradleArgs += "-PgameJfr=$sbPrefix.jfr" }
    & .\gradlew.bat @sbGradleArgs *> "$sbPrefix.out"
    $sbExit = $LASTEXITCODE

    $sbStream = [IO.File]::Open($sbServerLog, [IO.FileMode]::Open, [IO.FileAccess]::Read, [IO.FileShare]::ReadWrite)
    try {
        if ($sbStream.Length -lt $sbOffset) { throw 'The server log rotated or the server restarted during the run; this run cannot count.' }
        [void]$sbStream.Seek($sbOffset, [IO.SeekOrigin]::Begin)
        $sbReader = [IO.StreamReader]::new($sbStream)
        try { $sbLines = $sbReader.ReadToEnd() } finally { $sbReader.Dispose() }
    } finally { $sbStream.Dispose() }
    $sbLines | Set-Content -LiteralPath "$sbPrefix.server.log" -Encoding utf8
    $sbFlags = ([regex]::Matches($sbLines, 'Grim.*SBTester failed ')).Count
    $sbSimulation = ([regex]::Matches($sbLines, 'Grim.*SBTester failed Simulation')).Count

    $sbFreshResult = (Test-Path -LiteralPath $sbResult) -and (Get-Item -LiteralPath $sbResult).LastWriteTime -ge $sbStarted
    $sbResultLine = 'RESULT MISSING'
    if ($sbFreshResult) {
        Copy-Item -LiteralPath $sbResult -Destination "$sbPrefix.result.txt"
        $sbResultLine = Get-Content -LiteralPath $sbResult -TotalCount 1
    }
    $sbTrace = Get-ChildItem -LiteralPath (Join-Path $sbRoot 'run-servertest\smartbuilder\logs') -Filter 'trace-*.csv' |
        Where-Object { $_.LastWriteTime -ge $sbStarted } | Sort-Object LastWriteTime -Descending | Select-Object -First 1
    if ($null -ne $sbTrace) { Copy-Item -LiteralPath $sbTrace.FullName -Destination "$sbPrefix.trace.csv" }
    $sbLine = "Run ${sbRun}: exit=$sbExit, flags=$sbFlags (Simulation=$sbSimulation), $sbResultLine, $(Get-Date -Format 'yyyy-MM-dd HH:mm:ss')"
    $sbLine | Add-Content -LiteralPath $sbSummary
    Write-Output $sbLine
    if ($sbExit -ne 0 -or $sbFlags -ne 0 -or $sbResultLine -ne 'SERVERTEST RESULT: PASS' -or $null -eq $sbTrace) {
        throw "Series stopped at run $sbRun. Read $sbPrefix.out and $sbPrefix.server.log; this series does not meet acceptance."
    }
    if ($sbRun -lt $Runs) { Start-Sleep -Seconds 20 }
}
"Series completed: $Runs consecutive PASS runs with zero Grim flags." | Add-Content -LiteralPath $sbSummary
