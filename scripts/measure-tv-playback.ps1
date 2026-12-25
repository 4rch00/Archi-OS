[CmdletBinding()]
param(
    [Parameter(Mandatory)][string]$Serial,
    [string]$Adb = 'adb',
    [ValidateRange(1, 1440)][int]$DurationMinutes = 5,
    [string]$OutputDir = (Join-Path $PSScriptRoot "../out/tv-soak-$(Get-Date -Format yyyyMMdd-HHmmss)")
)
$ErrorActionPreference = 'Stop'
$package = 'app.onetube.tv'
New-Item -ItemType Directory -Path $OutputDir -ErrorAction Stop | Out-Null
function Read-TvShell([string[]]$Arguments) {
    $result = & $Adb -s $Serial shell @Arguments
    if ($LASTEXITCODE -ne 0) { throw "ADB command failed on $Serial" }
    return ($result -join [Environment]::NewLine)
}
function Get-MemoryField([string]$Dump, [string]$Pattern) {
    if ($Dump -match $Pattern) { return [long]$Matches[1] }
    return $null
}
$features = Read-TvShell @('pm','list','features')
if ($features -notmatch 'android.software.leanback|android.hardware.type.television') { throw 'Select an Android TV device.' }
$timer = [Diagnostics.Stopwatch]::StartNew()
$initial = $null
$samples = @(0,1,5,10,30,60,90,120,150,180) | Where-Object { $_ -lt $DurationMinutes }
foreach ($minute in (@($samples) + $DurationMinutes)) {
    while ($timer.Elapsed.TotalMinutes -lt $minute) { Start-Sleep -Seconds 1 }
    $processId = (Read-TvShell @('pidof',$package)).Trim()
    if ($processId -notmatch '^\d+$') { throw 'Expected one running main TV process.' }
    if (!$initial) { $initial = $processId }
    if ($processId -ne $initial) { throw "App restarted at minute $minute. Retain results and investigate." }
    $dump = Read-TvShell @('dumpsys','meminfo',$processId)
    $dump | Set-Content (Join-Path $OutputDir "mem-$minute.txt")
    $frames = Read-TvShell @('dumpsys','gfxinfo',$package)
    $frames | Set-Content (Join-Path $OutputDir "gfx-$minute.txt")
    $fd = $null
    try {
        $count = (Read-TvShell @("ls /proc/$processId/fd 2>/dev/null | wc -l")).Trim()
        if ($count -match '^[1-9]\d*$') { $fd = [int]$count }
    } catch { Write-Warning 'Descriptor count unavailable on this device.' }
    [pscustomobject]@{
        Minute = $minute
        Captured = (Get-Date).ToString('o')
        Process = $processId
        TotalPssKiB = Get-MemoryField $dump '(?m)^\s*TOTAL(?: PSS)?:?\s+(\d+)'
        JavaPssKiB = Get-MemoryField $dump '(?m)^\s*Java Heap:\s*(\d+)'
        NativePssKiB = Get-MemoryField $dump '(?m)^\s*Native Heap:\s*(\d+)'
        DalvikAllocatedKiB = Get-MemoryField $dump '(?m)^\s*Dalvik Heap\s+(?:\d+\s+){5}(\d+)\s+\d+\s*$'
        Descriptors = $fd
        JankyFrames = Get-MemoryField $frames '(?m)^\s*Janky frames:\s*(\d+)'
    } | Export-Csv -Append -NoTypeInformation -Path (Join-Path $OutputDir 'samples.csv')
    Write-Host "Recorded minute $minute in $OutputDir"
}
