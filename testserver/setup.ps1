<#
SmartBuilder local test server (Stage 4)
========================================
Sets up a Paper 1.21.1 server on this PC with the GrimAC anti-cheat plugin. GrimAC is used here as a CHECKER: it knows the vanilla rules
for movement, turning and reaching. If it reports something while SmartBuilder builds, then SmartBuilder did something a normal
player cannot do, and that is a bug to fix in SmartBuilder.

How to run it (plain steps):
  1. Open PowerShell in the project folder (D:\Tools\lipriv2).
  2. Type:   powershell -ExecutionPolicy Bypass -File .\testserver\setup.ps1
  3. Wait until it says "SETUP DONE". It downloads about 60 MB the first time.
  4. Start the server with:   powershell -ExecutionPolicy Bypass -File .\testserver\start.ps1

What this script does:
  - looks up the newest STABLE Paper build for Minecraft 1.21.1 on PaperMC's download service and downloads it (checks its SHA-256);
  - looks up the newest RELEASE of GrimAC for 1.21.1 on Modrinth and downloads it (checks its SHA-512);
  - writes eula.txt with eula=true  (by running this script you accept the Minecraft EULA: https://aka.ms/MinecraftEULA);
  - writes server.properties (flat world, survival, offline mode so it works from any launcher, no flying allowed, no spawn protection);
  - installs our GrimAC settings (alerts printed in the console, no kicks or bans: it only REPORTS);
  - writes start.ps1 and versions.txt (the exact versions, for VERSIONS.md).
Nothing outside the testserver folder is touched. Run it again with -Force to download everything again.

Optional:  -Op YourMinecraftName   makes that player an operator (so you can use /gamemode, /tp, /give, /fill in the test world).
           Example:  powershell -ExecutionPolicy Bypass -File .\testserver\setup.ps1 -Op YourMinecraftName
           (You can also type   op YourMinecraftName   in the server window while the server runs.)
#>
param([switch]$Force, [string]$Op = '')

$ErrorActionPreference = 'Stop'
[Net.ServicePointManager]::SecurityProtocol = [Net.SecurityProtocolType]::Tls12
$ua = 'SmartBuilder-testserver-setup/1.0 (local development)'

$root = Split-Path -Parent $MyInvocation.MyCommand.Path
$server = Join-Path $root 'server'
$plugins = Join-Path $server 'plugins'
New-Item -ItemType Directory -Force -Path $server, $plugins | Out-Null

function Write-Utf8NoBom([string]$path, [string]$text) {
    [System.IO.File]::WriteAllText($path, $text, (New-Object System.Text.UTF8Encoding($false)))
}

function Download([string]$url, [string]$dest) {
    Write-Host "  downloading $url"
    Invoke-WebRequest -UseBasicParsing -Uri $url -OutFile $dest -UserAgent $ua
}

# ---------------------------------------------------------------------------------------------------------------- Java check
# (java -version prints to the error stream; cmd /c keeps Windows PowerShell 5.1 from treating that as an error)
$javaVersion = $null
try { $javaVersion = (& cmd /c 'java -version 2>&1' | Select-Object -First 1) } catch { }
if (-not $javaVersion -or ($javaVersion -notmatch 'version')) {
    throw 'Java was not found. Install a JDK 21 (Temurin) and open a new PowerShell window.'
}
Write-Host "Java: $javaVersion"

# ---------------------------------------------------------------------------------------------------------------- Paper
Write-Host 'Looking up Paper for Minecraft 1.21.1 ...'
$builds = Invoke-RestMethod -UseBasicParsing -Uri 'https://fill.papermc.io/v3/projects/paper/versions/1.21.1/builds' -UserAgent $ua
$stable = @($builds | Where-Object { $_.channel -eq 'STABLE' })
if ($stable.Count -eq 0) { throw 'PaperMC lists no STABLE build for 1.21.1.' }
$best = $stable | Sort-Object { [int]$_.id } -Descending | Select-Object -First 1
$paperDl = $best.downloads.'server:default'
$paperJar = Join-Path $server $paperDl.name
$needPaper = $Force -or -not (Test-Path $paperJar)
if (-not $needPaper) {
    $have = (Get-FileHash -Algorithm SHA256 $paperJar).Hash.ToLower()
    if ($have -ne $paperDl.checksums.sha256) { $needPaper = $true }
}
if ($needPaper) {
    Download $paperDl.url $paperJar
    $got = (Get-FileHash -Algorithm SHA256 $paperJar).Hash.ToLower()
    if ($got -ne $paperDl.checksums.sha256) { Remove-Item $paperJar; throw "Paper download is damaged (SHA-256 $got, expected $($paperDl.checksums.sha256))." }
}
Write-Host "Paper 1.21.1 build $($best.id) ($($paperDl.name), $($paperDl.size) bytes, sha256 $($paperDl.checksums.sha256)) is ready."

# ---------------------------------------------------------------------------------------------------------------- GrimAC
Write-Host 'Looking up GrimAC for Minecraft 1.21.1 ...'
$gv = [uri]::EscapeDataString('["1.21.1"]')
$gl = [uri]::EscapeDataString('["paper"]')
$versions = Invoke-RestMethod -UseBasicParsing -Uri "https://api.modrinth.com/v2/project/grimac/version?game_versions=$gv&loaders=$gl" -UserAgent $ua
$releases = @($versions | Where-Object { $_.version_type -eq 'release' })
if ($releases.Count -eq 0) { throw 'Modrinth lists no GrimAC release for 1.21.1 on Paper.' }
$grim = $releases | Sort-Object { [datetime]$_.date_published } -Descending | Select-Object -First 1
$grimFile = $grim.files | Where-Object { $_.primary } | Select-Object -First 1
if (-not $grimFile) { $grimFile = $grim.files | Select-Object -First 1 }
$grimJar = Join-Path $plugins $grimFile.filename
$needGrim = $Force -or -not (Test-Path $grimJar)
if (-not $needGrim) {
    $have = (Get-FileHash -Algorithm SHA512 $grimJar).Hash.ToLower()
    if ($have -ne $grimFile.hashes.sha512) { $needGrim = $true }
}
Get-ChildItem $plugins -Filter 'grimac-*.jar' | Where-Object { $_.Name -ne $grimFile.filename } | Remove-Item -Force
if ($needGrim) {
    Download $grimFile.url $grimJar
    $got = (Get-FileHash -Algorithm SHA512 $grimJar).Hash.ToLower()
    if ($got -ne $grimFile.hashes.sha512) { Remove-Item $grimJar; throw "GrimAC download is damaged (SHA-512 $got, expected $($grimFile.hashes.sha512))." }
}
Write-Host "GrimAC $($grim.version_number) ($($grimFile.filename), $($grimFile.size) bytes, published $($grim.date_published.Substring(0,10))) is ready."

# ---------------------------------------------------------------------------------------------------------------- EULA, properties
Write-Utf8NoBom (Join-Path $server 'eula.txt') "# Accepted by running SmartBuilder's testserver\setup.ps1 (https://aka.ms/MinecraftEULA)`r`neula=true`r`n"

$propsPath = Join-Path $server 'server.properties'
if ($Force -or -not (Test-Path $propsPath)) {
    $props = @'
# SmartBuilder test server: a flat survival world on this PC, to check that SmartBuilder plays by the vanilla rules.
motd=SmartBuilder test server (Paper 1.21.1 + GrimAC)
server-port=25565
online-mode=false
enforce-secure-profile=false
gamemode=survival
force-gamemode=true
difficulty=peaceful
level-name=world
level-type=minecraft:flat
generate-structures=false
spawn-monsters=false
spawn-animals=false
spawn-npcs=false
spawn-protection=0
allow-flight=false
allow-nether=false
pvp=false
max-players=4
view-distance=3
simulation-distance=3
white-list=false
enable-command-block=false
hide-online-players=false
'@
    Write-Utf8NoBom $propsPath ($props -replace "`r?`n", "`r`n")
}

# ---------------------------------------------------------------------------------------------------------------- operators
# An offline-mode server gives every player the UUID of the name "OfflinePlayer:<name>" (MD5, version 3), so the ops list can be
# written before the player ever joins.
function Get-OfflineUuid([string]$name) {
    $md5 = [System.Security.Cryptography.MD5]::Create()
    $h = $md5.ComputeHash([System.Text.Encoding]::UTF8.GetBytes("OfflinePlayer:$name"))
    $h[6] = ($h[6] -band 0x0f) -bor 0x30
    $h[8] = ($h[8] -band 0x3f) -bor 0x80
    $hex = ($h | ForEach-Object { $_.ToString('x2') }) -join ''
    return "$($hex.Substring(0,8))-$($hex.Substring(8,4))-$($hex.Substring(12,4))-$($hex.Substring(16,4))-$($hex.Substring(20,12))"
}
if ($Op -ne '') {
    $entry = '{{"uuid": "{0}", "name": "{1}", "level": 4, "bypassesPlayerLimit": false}}' -f (Get-OfflineUuid $Op), $Op
    Write-Utf8NoBom (Join-Path $server 'ops.json') "[$entry]"
    Write-Host "$Op is an operator on the test server."
}

# ---------------------------------------------------------------------------------------------------------------- Grim settings
$grimCfgSource = Join-Path $root 'grim-config'
if (Test-Path $grimCfgSource) {
    $grimDir = Join-Path $plugins 'GrimAC'
    New-Item -ItemType Directory -Force -Path $grimDir | Out-Null
    Get-ChildItem $grimCfgSource -File | ForEach-Object { Copy-Item $_.FullName (Join-Path $grimDir $_.Name) -Force }
    Write-Host 'Installed our GrimAC settings (report only, no kicks).'
}

# ---------------------------------------------------------------------------------------------------------------- start.ps1, versions.txt
$jarName = $paperDl.name
$start = @"
# Starts the SmartBuilder test server (Paper 1.21.1 + GrimAC). Stop it by typing  stop  in this window.
`$here = Split-Path -Parent `$MyInvocation.MyCommand.Path
Set-Location (Join-Path `$here 'server')
Write-Host 'Starting the test server. Join it from Minecraft 1.21.1 (Multiplayer -> Direct Connection -> localhost).'
Write-Host 'GrimAC reports appear in this window as lines like:  Grim » YourName failed Simulation (x1) ...'
& java -Xms256m -Xmx1024m -XX:ActiveProcessorCount=2 -jar '$jarName' --nogui
"@
Write-Utf8NoBom (Join-Path $root 'start.ps1') ($start -replace "`r?`n", "`r`n")

$ver = @"
Paper 1.21.1 build $($best.id) ($($paperDl.name)) channel $($best.channel) built $($best.time) size $($paperDl.size) sha256 $($paperDl.checksums.sha256)
  $($paperDl.url)
GrimAC $($grim.version_number) ($($grimFile.filename)) type $($grim.version_type) published $($grim.date_published) size $($grimFile.size) sha512 $($grimFile.hashes.sha512)
  $($grimFile.url)
set up on $(Get-Date -Format 'yyyy-MM-dd HH:mm')
"@
Write-Utf8NoBom (Join-Path $root 'versions.txt') ($ver -replace "`r?`n", "`r`n")

Write-Host ''
Write-Host 'SETUP DONE.'
Write-Host 'Start the server:  powershell -ExecutionPolicy Bypass -File .\testserver\start.ps1'
Write-Host 'Exact versions are in testserver\versions.txt'
