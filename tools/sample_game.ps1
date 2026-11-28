param(
    [Parameter(Mandatory=$true)][string]$RecordingName,
    [Parameter(Mandatory=$true)][string]$OutputFile
)

# Read-only process sampling for one JFR-labelled dev game. No window, input,
# priority, game setting or other process is changed by this collector.
$ErrorActionPreference = 'Stop'
$gameSamplePath = [IO.Path]::GetFullPath($OutputFile)
if (Test-Path -LiteralPath $gameSamplePath) { throw "Preserve the existing sample file: $gameSamplePath" }
$gameSampleDeadline = [DateTime]::UtcNow.AddMinutes(3)
$gameSampleProcess = $null
while ([DateTime]::UtcNow -lt $gameSampleDeadline -and $null -eq $gameSampleProcess) {
    $gameSampleMatch = Get-CimInstance Win32_Process -Filter "Name='java.exe' OR Name='javaw.exe'" |
        Where-Object { $_.CommandLine -like '*-XX:StartFlightRecording=*' -and
            $_.CommandLine.IndexOf($RecordingName, [StringComparison]::OrdinalIgnoreCase) -ge 0 } |
        Select-Object -First 1
    if ($null -ne $gameSampleMatch) {
        $gameSampleProcess = Get-Process -Id $gameSampleMatch.ProcessId -ErrorAction SilentlyContinue
    }
    if ($null -eq $gameSampleProcess) { Start-Sleep -Milliseconds 1000 }
}
if ($null -eq $gameSampleProcess) { throw "The dev game with recording $RecordingName did not start within three minutes." }

$gameSampleStart = $gameSampleProcess.StartTime
$gameSampleId = $gameSampleProcess.Id
$gameSampleWatch = [Diagnostics.Stopwatch]::StartNew()
$gameSamplePreviousMs = 0.0
$gameSamplePreviousCpu = $gameSampleProcess.TotalProcessorTime.TotalMilliseconds
$gameSampleCulture = [Globalization.CultureInfo]::InvariantCulture
$gameSampleWriter = [IO.StreamWriter]::new($gameSamplePath, $false, [Text.UTF8Encoding]::new($false))
$gameSampleCount = 0
try {
    $gameSampleWriter.WriteLine('utc,process_id,cpu_one_core_percent,working_set_bytes,private_bytes,peak_working_set_bytes,priority')
    while ($gameSampleWatch.Elapsed.TotalMinutes -lt 150) {
        $gameSampleProcess = Get-Process -Id $gameSampleId -ErrorAction SilentlyContinue
        if ($null -eq $gameSampleProcess) { break }
        try {
            if ($gameSampleProcess.StartTime -ne $gameSampleStart) { break }
            $gameSampleMs = $gameSampleWatch.Elapsed.TotalMilliseconds
            $gameSampleCpu = $gameSampleProcess.TotalProcessorTime.TotalMilliseconds
            $gameSampleElapsed = $gameSampleMs - $gameSamplePreviousMs
            $gameSamplePercent = if ($gameSampleCount -eq 0 -or $gameSampleElapsed -le 0) { 0.0 }
                else { [Math]::Max(0, 100 * ($gameSampleCpu - $gameSamplePreviousCpu) / $gameSampleElapsed) }
            $gameSampleWriter.WriteLine(('{0},{1},{2},{3},{4},{5},{6}' -f
                [DateTime]::UtcNow.ToString('o'), $gameSampleId, $gameSamplePercent.ToString('F3',$gameSampleCulture),
                $gameSampleProcess.WorkingSet64, $gameSampleProcess.PrivateMemorySize64,
                $gameSampleProcess.PeakWorkingSet64, $gameSampleProcess.PriorityClass))
            $gameSamplePreviousMs = $gameSampleMs
            $gameSamplePreviousCpu = $gameSampleCpu
            $gameSampleCount++
            if ($gameSampleCount % 5 -eq 0) { $gameSampleWriter.Flush() }
        } catch [InvalidOperationException] { break }
        Start-Sleep -Milliseconds 1000
    }
} finally { $gameSampleWriter.Dispose() }
Write-Output "Saved $gameSampleCount samples for dev game $gameSampleId to $gameSamplePath (CPU: 100% = one fully occupied core)."
