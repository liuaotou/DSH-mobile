# T-81 / T-54: soak & power measurement helper (needs the phone plugged in).
# Usage:
#   powershell -NoProfile -ExecutionPolicy Bypass -File tools\soak-test.ps1 -Mode launch -Count 50
#   powershell -NoProfile -ExecutionPolicy Bypass -File tools\soak-test.ps1 -Mode memory -Seconds 300
#   powershell -NoProfile -ExecutionPolicy Bypass -File tools\soak-test.ps1 -Mode power  -Seconds 600
# Outputs a CSV + a short summary; result files go to artifacts\soak\<timestamp>-<mode>.csv
# Nothing is installed or uninstalled; the app must already be installed.
param(
    [ValidateSet("launch", "memory", "power", "smoke")]
    [string]$Mode = "smoke",
    [int]$Count = 30,
    [int]$Seconds = 120,
    [string]$Package = "com.deepseek.dshmobile",
    [string]$OutDir = "artifacts\soak"
)

$ErrorActionPreference = "Stop"
$stamp = Get-Date -Format "yyyyMMdd-HHmmss"
New-Item -ItemType Directory -Force $OutDir | Out-Null
$csv = Join-Path $OutDir "$stamp-$Mode.csv"

function Adb([string[]]$args_) {
    $out = & adb @args_ 2>&1
    return ($out | Out-String).Trim()
}

$devices = Adb @("devices")
if ($devices -notmatch "\tdevice") {
    throw "No adb device in 'device' state. Plug the phone in and authorize USB debugging.`n$devices"
}
Write-Host "device: $((Adb @('shell','getprop','ro.product.model')) -join '')" -ForegroundColor Cyan

switch ($Mode) {
    "smoke" {
        $rows = @()
        $rows += [pscustomobject]@{ metric = "app_pid"; value = (Adb @("shell", "pidof", $Package)) }
        $rows += [pscustomobject]@{ metric = "tree_version"; value = (Adb @("shell", "run-as", $Package, "cat", "files/home/.dsh/dshm-tree-version")) }
        $rows += [pscustomobject]@{ metric = "crashes_since_boot"; value = (Adb @("logcat", "-b", "crash", "-d", "-s", "$Package")) }
        $rows | Format-Table -AutoSize | Out-String | Write-Host
        $rows | Export-Csv -Path $csv -NoTypeInformation -Encoding UTF8
        return
    }
    "launch" {
        # Cold start N times: force-stop between runs so each one is a real cold start.
        & adb logcat -c | Out-Null
        $rows = @()
        for ($i = 1; $i -le $Count; $i++) {
            & adb shell am force-stop $Package | Out-Null
            Start-Sleep -Milliseconds 400
            $t0 = Get-Date
            & adb shell am start -W -n "$Package/.MainActivity" | Out-Null
            $ms = [int]((Get-Date) - $t0).TotalMilliseconds
            $crashes = (Adb @("logcat", "-b", "crash", "-d", "-s", "$Package"))
            $rows += [pscustomobject]@{ run = $i; start_ms = $ms; crashed = [bool]($crashes -match "FATAL EXCEPTION") }
            Write-Host ("run {0}/{1}: {2} ms{3}" -f $i, $Count, $ms, $(if ($crashes -match "FATAL EXCEPTION") { "  CRASH" } else { "" }))
        }
        $rows | Export-Csv -Path $csv -NoTypeInformation -Encoding UTF8
        $fail = @($rows | Where-Object { $_.crashed }).Count
        $avg = [int](($rows | Measure-Object start_ms -Average).Average)
        Write-Host ("cold-start avg={0} ms, crashes={1}/{2} -> {3}" -f $avg, $fail, $Count, $csv) -ForegroundColor Green
    }
    "memory" {
        $rows = @()
        $deadline = (Get-Date).AddSeconds($Seconds)
        while ((Get-Date) -lt $deadline) {
            $raw = Adb @("shell", "dumpsys", "meminfo", $Package)
            $total = $null
            foreach ($line in ($raw -split "`r?`n")) {
                if ($line -match "TOTAL\s+(?<kb>\d+)") { $total = [int]$matches['kb']; break }
            }
            $rows += [pscustomobject]@{ at = (Get-Date -Format "HH:mm:ss"); total_mb = [math]::Round(($total / 1024), 1) }
            Write-Host ("mem: {0} MB" -f [math]::Round(($total / 1024), 1))
            Start-Sleep -Seconds 5
        }
        $rows | Export-Csv -Path $csv -NoTypeInformation -Encoding UTF8
        $peak = ($rows | Measure-Object total_mb -Maximum).Maximum
        Write-Host ("peak={0} MB (limit 300 MB) -> {1}" -f $peak, $csv) -ForegroundColor Green
    }
    "power" {
        # Reset stats, wait, then print the charged-since-unplug battery drain of our uid.
        & adb shell dumpsys batterystats --reset | Out-Null
        Write-Host "batterystats reset; measure for $Seconds s (keep the screen OFF to test Doze)" -ForegroundColor Cyan
        $start = Adb @("shell", "dumpsys", "battery")
        Start-Sleep -Seconds $Seconds
        $end = Adb @("shell", "dumpsys", "battery")
        $level = { param($s) if ($s -match "level:\s*(\d+)") { [int]$matches[1] } else { $null } }
        $a = & $level $start
        $b = & $level $end
        $drain = if ($a -ne $null -and $b -ne $null) { $a - $b } else { "n/a" }
        $uid = (Adb @("shell", "dumpsys", "package", $Package)) -replace "(?s).*userId=(\d+).*", '$1'
        $detail = Adb @("shell", "dumpsys", "batterystats", "--charged", $Package)
        $detail | Out-File -FilePath (Join-Path $OutDir "$stamp-power-detail.txt") -Encoding UTF8
        Write-Host "battery level: $a -> $b (drain $drain%)" -ForegroundColor Green
        Write-Host "uid: $uid"
        Write-Host "detail: $(Join-Path $OutDir "$stamp-power-detail.txt")"
        Write-Host "thermal:" -ForegroundColor Cyan
        Adb @("shell", "dumpsys", "thermalservice") | Select-String -Pattern "Temperature|mStatus" | Select-Object -First 8 | ForEach-Object { $_.Line.Trim() }
    }
}

Write-Host "csv: $csv" -ForegroundColor Green
