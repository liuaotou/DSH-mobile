$ErrorActionPreference = 'Stop'
$tok = [IO.File]::ReadAllText('D:\keys\github-token.txt').Trim()
$id = '461462749'
$repo = 'liuaotou/DSH-mobile'
$h = @{ Authorization = "Bearer $tok"; Accept = 'application/vnd.github+json'; 'X-GitHub-Api-Version' = '2022-11-28' }

# 1) 重新生成校验文件
$zip = 'D:\ds手机端\artifacts\dist\guji-dsh-shell-win-x64.zip'
$apk = 'D:\ds手机端\artifacts\dist\dshm-1.0.0-10000-release.apk'
$h1 = (Get-FileHash $apk -Algorithm SHA256).Hash
$h2 = (Get-FileHash $zip -Algorithm SHA256).Hash
@("$h1  dshm-1.0.0-10000-release.apk", "$h2  guji-dsh-shell-win-x64.zip") |
  Set-Content 'D:\ds手机端\artifacts\dist\SHA256SUMS.txt' -Encoding ASCII
Write-Output ("APK  sha256=" + $h1)
Write-Output ("ZIP  sha256=" + $h2)

# 2) 删掉旧附件
$assets = Invoke-RestMethod -Uri "https://api.github.com/repos/$repo/releases/$id/assets" -Headers $h -TimeoutSec 30
foreach ($a in $assets) {
  if ($a.name -in @('guji-dsh-shell-win-x64.zip', 'SHA256SUMS.txt')) {
    Write-Output ("DELETE old asset: " + $a.name)
    Invoke-RestMethod -Uri "https://api.github.com/repos/$repo/releases/assets/$($a.id)" -Method Delete -Headers $h -TimeoutSec 30 | Out-Null
  }
}

# 3) 上传新附件
$files = @(
  @{ Path = $zip; Name = 'guji-dsh-shell-win-x64.zip'; Label = 'PC thin shell (Windows x64)' },
  @{ Path = 'D:\ds手机端\artifacts\dist\SHA256SUMS.txt'; Name = 'SHA256SUMS.txt'; Label = 'SHA256 checksums' }
)
foreach ($f in $files) {
  $uri = "https://uploads.github.com/repos/$repo/releases/$id/assets?name=" + [uri]::EscapeDataString($f.Name) + '&label=' + [uri]::EscapeDataString($f.Label)
  $size = [math]::Round((Get-Item $f.Path).Length / 1MB, 1)
  Write-Output ("UPLOAD start: " + $f.Name + " (" + $size + " MB)")
  $r = Invoke-RestMethod -Uri $uri -Method Post -Headers $h -InFile $f.Path -ContentType 'application/octet-stream' -TimeoutSec 3600
  Write-Output ("UPLOAD ok: " + $r.name + " size=" + $r.size + " state=" + $r.state)
}
Write-Output 'DONE'
