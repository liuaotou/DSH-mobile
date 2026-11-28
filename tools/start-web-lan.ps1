# start-web-lan.ps1 — 在「具体 LAN IP」上启动一个实验用 dsh web，并把手机要打开的 URL 打印出来
#
# 背景：dsh >= 0.2.2 拒绝 0.0.0.0（通配符）绑定，只接受本机某块网卡的具体 IPv4/IPv6；
#       同时 Host/Origin 围栏天然接受「监听地址本身」，所以不需要额外 --trusted-host。
#
# 用法：
#   powershell -NoProfile -ExecutionPolicy Bypass -File tools\start-web-lan.ps1
#   ... -Port 3080 -Profile web-lan -Ip 192.168.1.10
#   ... -Stop          # 停掉上一次启动的实例
#
# 产物：artifacts\web-lan.log（stdout/stderr）、artifacts\web-lan.pid

param(
  [int]    $Port = 3080,
  [string] $Profile = 'web-lan',
  [string] $Ip = '',
  [string] $Bin = '',
  [switch] $Stop,
  [int]    $TimeoutSeconds = 120
)

$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
$logDir = Join-Path $root 'artifacts'
$logFile = Join-Path $logDir 'web-lan.log'
$pidFile = Join-Path $logDir 'web-lan.pid'
if (-not (Test-Path $logDir)) { New-Item -ItemType Directory -Force $logDir | Out-Null }

function Get-PidOnPort([int] $p) {
  $c = Get-NetTCPConnection -LocalPort $p -State Listen -ErrorAction SilentlyContinue
  if ($c) { return ($c | Select-Object -First 1).OwningProcess }
  return 0
}

# ── 停止模式 ─────────────────────────────────────────────
if ($Stop) {
  # pid 文件格式：cmd=<启动器PID> / node=<Host进程PID> / port=<端口>
  # 只杀 cmd 会留下 node 子进程（2026-11-14 实测：-Stop 后 3081 仍被 node 监听）→ 两个都杀，并按记录的端口兜底。
  $saved = @{}
  if (Test-Path $pidFile) {
    foreach ($line in (Get-Content $pidFile -ErrorAction SilentlyContinue)) {
      if ($line -match '^\s*(\w+)\s*=\s*(\d+)\s*$') { $saved[$Matches[1]] = [int]$Matches[2] }
      elseif ($line -match '^\s*(\d+)\s*$' -and -not $saved.ContainsKey('cmd')) { $saved['cmd'] = [int]$Matches[1] }
    }
  }
  $stopPort = $Port
  if ($saved.ContainsKey('port')) { $stopPort = $saved['port'] }
  $stopped = @()
  foreach ($key in @('node', 'cmd')) {
    if ($saved.ContainsKey($key)) {
      Stop-Process -Id $saved[$key] -Force -ErrorAction SilentlyContinue
      $stopped += "pid $($saved[$key]) ($key)"
    }
  }
  Remove-Item $pidFile -Force -ErrorAction SilentlyContinue
  $onPort = Get-PidOnPort $stopPort
  if ($onPort) { Stop-Process -Id $onPort -Force -ErrorAction SilentlyContinue; $stopped += "pid $onPort (port $stopPort)" }
  if ($stopped) { Write-Host "[停止] $($stopped -join ', ')" } else { Write-Host "[停止] 没有找到运行中的实例" }
  # R9：必须证明端口真的释放了，不能只打印「已停止」
  Start-Sleep -Milliseconds 600
  $still = Get-PidOnPort $stopPort
  if ($still) {
    Write-Host "[失败] 端口 $stopPort 仍被 PID $still 监听，请手动检查"
    exit 1
  }
  Write-Host "[验证] 端口 $stopPort 已释放（无 Listen）"
  exit 0
}

# ── 选 IP ───────────────────────────────────────────────
if (-not $Ip) {
  $candidates = @()
  # 优先：默认路由所在网卡的 IPv4
  $route = Get-NetRoute -DestinationPrefix '0.0.0.0/0' -ErrorAction SilentlyContinue |
    Sort-Object -Property RouteMetric | Select-Object -First 1
  if ($route) {
    $candidates = @(Get-NetIPAddress -AddressFamily IPv4 -InterfaceIndex $route.ifIndex -ErrorAction SilentlyContinue |
      Where-Object { $_.IPAddress -notlike '127.*' -and $_.IPAddress -notlike '169.254.*' } |
      Select-Object -ExpandProperty IPAddress)
  }
  if (-not $candidates) {
    $candidates = @(Get-NetIPAddress -AddressFamily IPv4 -ErrorAction SilentlyContinue |
      Where-Object { $_.IPAddress -notlike '127.*' -and $_.IPAddress -notlike '169.254.*' } |
      Select-Object -ExpandProperty IPAddress)
  }
  if (-not $candidates) { Write-Host '[失败] 找不到局域网 IPv4 地址，请先用 -Ip 指定'; exit 1 }
  $Ip = $candidates[0]
  if ($candidates.Count -gt 1) { Write-Host "[提示] 检测到多个地址：$($candidates -join ', ')，使用 $Ip（可用 -Ip 覆盖）" }
}
Write-Host "[信息] 绑定地址: $Ip : $Port    profile: $Profile"

# ── 端口检查 ────────────────────────────────────────────
$busy = Get-PidOnPort $Port
if ($busy) { Write-Host "[失败] 端口 $Port 已被 PID $busy 占用，先运行本脚本 -Stop 或换端口"; exit 1 }

# ── 找 CLI ──────────────────────────────────────────────
if (-not $Bin) { $Bin = Join-Path $root 'artifacts\dsh-run\node_modules\@deepseek-ai\dsh\lib\bin.js' }
if (-not (Test-Path $Bin)) { Write-Host "[失败] 找不到 dsh CLI: $Bin（先做 docs/05 的 T-03）"; exit 1 }

# ── 启动（cmd 负责重定向，避免 PowerShell 5.1 的 Start-Process 环境重复问题）──
if (Test-Path $logFile) { Remove-Item $logFile -Force -ErrorAction SilentlyContinue }
$cmdline = 'node "' + $Bin + '" --profile ' + $Profile + ' --no-open --host ' + $Ip + ' --port ' + $Port + ' > "' + $logFile + '" 2>&1'
$proc = Start-Process -FilePath 'cmd.exe' -ArgumentList '/c', $cmdline -PassThru -WindowStyle Hidden
"cmd=$($proc.Id)`nport=$Port" | Set-Content -Path $pidFile -Encoding ASCII

# ── 等待 URL 出现 ───────────────────────────────────────
$deadline = (Get-Date).AddSeconds($TimeoutSeconds)
$url = $null
function Read-LogShared([string] $path) {
  # cmd 的重定向会独占文件；必须用 FileShare.ReadWrite 打开
  try {
    $fs = [System.IO.File]::Open($path, [System.IO.FileMode]::Open, [System.IO.FileAccess]::Read, [System.IO.FileShare]::ReadWrite)
    try {
      $sr = New-Object System.IO.StreamReader($fs)
      return $sr.ReadToEnd()
    } finally { $fs.Dispose() }
  } catch { return '' }
}
while ((Get-Date) -lt $deadline) {
  Start-Sleep -Milliseconds 800
  $txt = Read-LogShared $logFile
  if ($txt) {
    $m = [regex]::Match($txt, 'http://[^\s]*token=[A-Za-z0-9_\-]+')
    if ($m.Success) { $url = $m.Value; break }
    if ($txt -match '(?i)error|失败|EADDR|not supported|Cannot find') {
      Write-Host '[失败] 启动过程报错，日志如下：'
      Write-Host $txt
      exit 1
    }
  }
}

if (-not $url) {
  Write-Host "[失败] ${TimeoutSeconds}s 内没拿到带 token 的 URL，看日志：$logFile"
  if (Test-Path $logFile) { Get-Content $logFile | Select-Object -Last 30 }
  exit 1
}

# ── 输出结果 ────────────────────────────────────────────
$listen = Get-PidOnPort $Port
"cmd=$($proc.Id)`nnode=$listen`nport=$Port" | Set-Content -Path $pidFile -Encoding ASCII
Write-Host ''
Write-Host '[成功] dsh web 已启动'
Write-Host ("  监听: {0}:{1}  (PID {2})" -f $Ip, $Port, $listen)
Write-Host ("  日志: {0}" -f $logFile)
Write-Host ''
Write-Host '  手机浏览器打开下面这个 URL（含 token，只在本进程生命周期内有效）：'
Write-Host ("  {0}" -f $url)
Write-Host ''

# 手机配对页（host-pair 插件在 127.0.0.1 上另起的只监听回环的小服务）
$pair = Get-NetTCPConnection -State Listen -ErrorAction SilentlyContinue |
  Where-Object { $_.OwningProcess -eq $listen -and $_.LocalAddress -eq '127.0.0.1' -and $_.LocalPort -ne $Port } |
  Select-Object -First 1
if ($pair) {
  Write-Host ("  手机配对页（在电脑上打开，手机 App 里点「扫码连接」）: http://127.0.0.1:{0}/pair" -f $pair.LocalPort)
  Write-Host ''
}
Write-Host '  同一 WiFi 才能访问；用完后运行：'
Write-Host ("  powershell -NoProfile -ExecutionPolicy Bypass -File tools\start-web-lan.ps1 -Stop")
