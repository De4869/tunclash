# Benchmark Wi-Fi <-> Cellular switch recovery time via ADB + Mihomo local controller.
# Usage: .\scripts\bench-net-switch.ps1 [-Cycles 5] [-AdbPath "D:\AndroidSdk\platform-tools\adb.exe"]
param(
    [int]$Cycles = 5,
    [string]$AdbPath = "D:\AndroidSdk\platform-tools\adb.exe"
)

$ErrorActionPreference = "Stop"

$devices = & $AdbPath devices | Select-String "\tdevice$"
if (-not $devices) {
    Write-Error "No connected ADB device found."
}

$secret = (& $AdbPath shell "su -c `"sed -n 's/^secret:[[:space:]]*//p' /data/adb/mihomo_tproxy/data/config.yaml | head -n 1 | tr -d '\''\\\"\r'`"").Trim()
if (-not $secret) { $secret = "mihomo-tproxy" }

& $AdbPath forward tcp:19090 tcp:9090 | Out-Null

function Probe-Once {
    param([string]$Group)
    $enc = [Uri]::EscapeDataString($Group)
    $url = "http://127.0.0.1:19090/group/$enc/delay?timeout=2000&url=http%3A%2F%2Fwww.gstatic.com%2Fgenerate_204"
    try {
        $resp = Invoke-RestMethod -Uri $url -Headers @{ Authorization = "Bearer $secret" } -TimeoutSec 3
        foreach ($p in $resp.PSObject.Properties) {
            if ([int]$p.Value -gt 0) { return [int]$p.Value }
        }
    } catch { }
    return 0
}

$proxies = Invoke-RestMethod -Uri "http://127.0.0.1:19090/proxies" -Headers @{ Authorization = "Bearer $secret" } -TimeoutSec 4
$targetGroup = $proxies.proxies.PSObject.Properties |
    Where-Object { $_.Value.type -in @("URLTest", "Selector") -and $_.Name -ne "GLOBAL" } |
    Select-Object -First 1 -ExpandProperty Name
Write-Host "Benchmarking recovery on group: $targetGroup ($Cycles cycles)"

$results = @()
for ($i = 1; $i -le $Cycles; $i++) {
    foreach ($action in @("disable", "enable")) {
        $label = if ($action -eq "disable") { "Wi-Fi -> Cellular" } else { "Cellular -> Wi-Fi" }
        & $AdbPath shell "svc wifi $action" | Out-Null
        $sw = [System.Diagnostics.Stopwatch]::StartNew()
        $delayMs = 0
        while ($sw.ElapsedMilliseconds -lt 60000) {
            Start-Sleep -Milliseconds 200
            $delayMs = Probe-Once -Group $targetGroup
            if ($delayMs -gt 0) { break }
        }
        $sw.Stop()
        $recMs = $sw.ElapsedMilliseconds
        $results += [PSCustomObject]@{ Cycle = $i; Transition = $label; RecoveryMs = $recMs; NodeDelayMs = $delayMs }
        Write-Host ("  [{0}/{1}] {2,-18} recovery={3,5}ms  nodeDelay={4}ms" -f $i, $Cycles, $label, $recMs, $delayMs)
        Start-Sleep -Seconds 3
    }
}

& $AdbPath forward --remove tcp:19090 | Out-Null

$sorted = $results | Sort-Object RecoveryMs
$min = $sorted[0].RecoveryMs
$med = $sorted[[int]($sorted.Count / 2)].RecoveryMs
$max = $sorted[-1].RecoveryMs
Write-Host ""
Write-Host ("Summary ({0} transitions): min={1}ms  median={2}ms  max={3}ms" -f $results.Count, $min, $med, $max)
