# Benchmark Wi-Fi <-> Cellular switch recovery time via ADB.
# Measures real end-to-end HTTP recovery through Mihomo's local mixed-port (7890)
# after toggling Wi-Fi, then restores the device's original Wi-Fi state.
param(
    [int]$Cycles = 3,
    [string]$AdbPath = "D:\AndroidSdk\platform-tools\adb.exe"
)

$ErrorActionPreference = "Stop"

$devices = & $AdbPath devices | Select-String "\tdevice$"
if (-not $devices) {
    Write-Error "No connected ADB device found."
}

$wifiInit = (& $AdbPath shell "settings get global wifi_on").Trim()
Write-Host "Initial wifi_on=$wifiInit"

& $AdbPath forward tcp:17890 tcp:7890 | Out-Null

function Test-ProxyReachable {
    # Fresh HTTP 204 request routed through Mihomo mixed-port on the phone
    $code = curl.exe -sS -o NUL -w "%{http_code}" --max-time 3 -x http://127.0.0.1:17890 "http://www.gstatic.com/generate_204" 2>$null
    return ($code -eq "204" -or $code -eq "200")
}

function Get-DefaultTransport {
    $out = (& $AdbPath shell "dumpsys connectivity | grep -m1 'Active default network:'") -join ""
    $id = if ($out -match '(\d+)') { $Matches[1] } else { "" }
    if (-not $id) { return "NONE" }
    $info = (& $AdbPath shell "dumpsys connectivity | grep -m1 'network{$id}'") -join ""
    if ($info -match 'WIFI') { return "WIFI($id)" }
    if ($info -match 'MOBILE') { return "CELL($id)" }
    return "NET($id)"
}

Write-Host "Current default network: $(Get-DefaultTransport)"
Write-Host "Pre-check proxy reachable: $(Test-ProxyReachable)"

$transitions = if ($wifiInit -eq "1") { @("disable", "enable") } else { @("enable", "disable") }
$results = @()

try {
    for ($i = 1; $i -le $Cycles; $i++) {
        foreach ($action in $transitions) {
            $before = Get-DefaultTransport
            & $AdbPath shell "svc wifi $action" | Out-Null
            $sw = [System.Diagnostics.Stopwatch]::StartNew()
            $after = $before
            # Wait up to 12s for Android to actually change the default network (e.g. Wi-Fi assoc)
            while ($sw.ElapsedMilliseconds -lt 12000) {
                Start-Sleep -Milliseconds 250
                $cur = Get-DefaultTransport
                if ($cur -ne $before -and $cur -ne "NONE") {
                    $after = $cur
                    break
                }
            }
            $netChangedMs = $sw.ElapsedMilliseconds
            if ($after -eq $before) {
                Write-Host ("  [{0}/{1}] svc wifi {2,-7} no network switch observed (stayed {3}), skipping" -f $i, $Cycles, $action, $before)
                continue
            }

            # Now measure time from OS network switch until proxy serves HTTP 204
            $proxySw = [System.Diagnostics.Stopwatch]::StartNew()
            $ok = $false
            while ($proxySw.ElapsedMilliseconds -lt 30000) {
                if (Test-ProxyReachable) { $ok = $true; break }
                Start-Sleep -Milliseconds 200
            }
            $proxySw.Stop()
            $sw.Stop()
            $recMs = $proxySw.ElapsedMilliseconds
            $label = "$before -> $after"
            $results += [PSCustomObject]@{
                Cycle = $i
                Transition = $label
                OsSwitchMs = $netChangedMs
                ProxyRecoveryMs = if ($ok) { $recMs } else { -1 }
            }
            Write-Host ("  [{0}/{1}] {2,-24} osSwitch={3,5}ms  proxyRecovery={4,5}ms  ok={5}" -f $i, $Cycles, $label, $netChangedMs, $recMs, $ok)
            Start-Sleep -Seconds 3
        }
    }
} finally {
    # Restore original Wi-Fi state
    $restoreAction = if ($wifiInit -eq "1") { "enable" } else { "disable" }
    & $AdbPath shell "svc wifi $restoreAction" | Out-Null
    & $AdbPath forward --remove tcp:17890 | Out-Null
}

if ($results.Count -gt 0) {
    $okRuns = $results | Where-Object { $_.ProxyRecoveryMs -ge 0 } | Sort-Object ProxyRecoveryMs
    if ($okRuns.Count -gt 0) {
        $min = $okRuns[0].ProxyRecoveryMs
        $med = $okRuns[[int]($okRuns.Count / 2)].ProxyRecoveryMs
        $max = $okRuns[-1].ProxyRecoveryMs
        Write-Host ""
        Write-Host ("Summary ({0}/{1} succeeded): min={2}ms  median={3}ms  max={4}ms" -f $okRuns.Count, $results.Count, $min, $med, $max)
    } else {
        Write-Host "Summary: 0/$($results.Count) succeeded"
    }
} else {
    Write-Host "No network transitions occurred (check if a saved Wi-Fi AP is in range)."
}
