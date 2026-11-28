# env-check.ps1 — DSH 手机端环境自检
# 用法（PowerShell 5.1）：
#   powershell -NoProfile -ExecutionPolicy Bypass -File tools\env-check.ps1
#   powershell -NoProfile -ExecutionPolicy Bypass -File tools\env-check.ps1 | Tee-Object artifacts\env-report.txt
#
# 只读检查，不修改任何系统设置。

$ErrorActionPreference = 'Continue'
$ok = 0; $warn = 0; $bad = 0

function Line($state, $name, $detail) {
  $tag = switch ($state) { 'OK' { 'OK  ' } 'WARN' { 'WARN' } default { 'FAIL' } }
  Write-Host ("[{0}] {1,-28} {2}" -f $tag, $name, $detail)
  Set-Variable -Name $script:ok  -Value $script:ok   -Scope Script
  if ($state -eq 'OK')   { $script:ok++ }
  if ($state -eq 'WARN') { $script:warn++ }
  if ($state -eq 'FAIL') { $script:bad++ }
}

Write-Host "=== DSH 手机端环境自检 ==="
Write-Host ("时间: " + (Get-Date -Format 'yyyy-MM-dd HH:mm:ss'))
Write-Host ""

# --- 工作区 ---
$root = Split-Path -Parent $PSScriptRoot
Line 'OK' '工作区' $root

# --- PowerShell ---
Line 'OK' 'PowerShell 版本' $PSVersionTable.PSVersion.ToString()

# --- Node ---
$node = Get-Command node -ErrorAction SilentlyContinue
if ($node) {
  $v = (& node -v) 2>$null
  $major = 0
  if ($v -match '^v(\d+)\.') { $major = [int]$Matches[1] }
  if ($major -ge 24) { Line 'OK' 'Node 版本' "$v ($($node.Source))" }
  else { Line 'WARN' 'Node 版本' "$v 低于 24，dsh 可能需要 24" }
} else {
  Line 'FAIL' 'Node' '未安装或不在 PATH'
}

# --- npm registry ---
$npmOut = cmd /c "npm view @deepseek-ai/dsh version 2>&1"
if ($LASTEXITCODE -eq 0 -and $npmOut -match '^\d') {
  Line 'OK' 'npm registry' ("@deepseek-ai/dsh 最新 " + ($npmOut | Select-Object -Last 1))
} else {
  Line 'WARN' 'npm registry' ("不可达或返回异常: " + ($npmOut | Select-Object -First 1))
}

# --- 端口 ---
foreach ($p in 3080, 19387) {
  $c = Get-NetTCPConnection -LocalPort $p -State Listen -ErrorAction SilentlyContinue
  if ($c) {
    $procId = ($c | Select-Object -First 1).OwningProcess
    $pn = (Get-Process -Id $procId -ErrorAction SilentlyContinue).ProcessName
    Line 'WARN' "端口 $p" "已被占用（PID $procId $pn）"
  } else {
    Line 'OK' "端口 $p" '空闲'
  }
}

# --- 桌面端 ---
if (Test-Path 'D:\dsh\resources\app.asar') {
  $sz = [math]::Round((Get-Item 'D:\dsh\resources\app.asar').Length / 1MB, 1)
  Line 'OK' 'dsh 安装' "D:\dsh\resources\app.asar ($sz MB)"
} else {
  Line 'WARN' 'dsh 安装' '未找到 D:\dsh\resources\app.asar'
}

# --- DSH_HOME ---
if (Test-Path "$env:USERPROFILE\.dsh\profiles") {
  $names = (Get-ChildItem "$env:USERPROFILE\.dsh\profiles" -Directory | Select-Object -ExpandProperty Name) -join ', '
  Line 'OK' 'profiles' $names
} else {
  Line 'WARN' 'profiles' '尚未初始化（首次运行 dsh 会创建）'
}

# --- 网络地址 ---
$ips = Get-NetIPAddress -AddressFamily IPv4 -ErrorAction SilentlyContinue |
  Where-Object { $_.IPAddress -notlike '127.*' -and $_.IPAddress -notlike '169.254.*' } |
  Select-Object -ExpandProperty IPAddress
if ($ips) { Line 'OK' 'LAN IP' ($ips -join ', ') } else { Line 'WARN' 'LAN IP' '未找到局域网地址' }

# --- 磁盘 ---
$drive = (Get-Item $root).PSDrive.Name
$free = [math]::Round((Get-PSDrive $drive).Free / 1GB, 1)
if ($free -ge 5) { Line 'OK' "磁盘 $drive 可用" "$free GB" } else { Line 'WARN' "磁盘 $drive 可用" "$free GB（建议 ≥ 5GB）" }

# --- adb ---
$adb = Get-Command adb -ErrorAction SilentlyContinue
if ($adb) {
  $devs = (cmd /c "adb devices 2>&1" | Select-Object -Skip 1 | Where-Object { $_ -match '\tdevice$' })
  if ($devs) { Line 'OK' 'adb 设备' (($devs | ForEach-Object { ($_ -split "`t")[0] }) -join ', ') }
  else { Line 'WARN' 'adb 设备' '已安装 adb，但没有已授权设备' }
} else {
  Line 'WARN' 'adb' '未安装（M2 之后才需要）'
}

Write-Host ""
Write-Host ("=== 汇总: OK {0} / WARN {1} / FAIL {2} ===" -f $ok, $warn, $bad)
if ($bad -gt 0) { exit 1 } else { exit 0 }
