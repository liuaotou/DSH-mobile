# t62-device-test.ps1 -- T-62 on-device check: install APK, start local Host, verify landing + bash probe.
# ASCII only (PS 5.1 + non-ASCII needs UTF-8 BOM; keep it simple).
param(
    [string]$Apk = 'D:\ds手机端\app\android\app\build\outputs\apk\debug\app-debug.apk',
    [int]$CdpPort = 9223
)
$ErrorActionPreference = 'Stop'
$adb = 'adb'

$devices = & $adb devices | Select-String 'device$'
if (-not $devices) { Write-Host '[FAIL] no adb device attached'; exit 1 }
Write-Host ("[0/5] device: " + $devices)

Write-Host '[1/5] install (138 MB, may take a while)'
& $adb install -r $Apk
if ($LASTEXITCODE -ne 0) { Write-Host '[FAIL] install failed'; exit 1 }

Write-Host '[2/5] launch app'
& $adb shell am force-stop com.deepseek.dshmobile | Out-Null
& $adb shell am start -n com.deepseek.dshmobile/.MainActivity | Out-Null
Start-Sleep -Seconds 4
$appPid = (& $adb shell pidof com.deepseek.dshmobile).Trim()
if (-not $appPid) { Write-Host '[FAIL] app process not running'; exit 1 }
Write-Host "      pid=$appPid"

Write-Host '[3/5] adb forward webview devtools'
& $adb forward --remove ("tcp:" + $CdpPort) 2>$null | Out-Null
$sockets = & $adb shell cat /proc/net/unix | Select-String 'webview_devtools_remote'
Write-Host ("      sockets: " + (($sockets | ForEach-Object { $_.ToString().Trim() }) -join ' | '))
& $adb forward ("tcp:" + $CdpPort) ("localabstract:webview_devtools_remote_" + $appPid)
Start-Sleep -Seconds 1

Write-Host '[4/5] CDP verification'
node artifacts\t62\phone-t62.mjs
$nodeExit = $LASTEXITCODE

Write-Host '[5/5] logcat (Dshm tags)'
& $adb logcat -d -s DshmLocal:D DshmLocalSvc:D Dshm:D DshmM5:D '*:S' | Select-Object -Last 80

Write-Host ("[done] node exit=" + $nodeExit)
exit $nodeExit
