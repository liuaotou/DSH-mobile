$ErrorActionPreference = 'Continue'
$tok = [IO.File]::ReadAllText('D:\keys\github-token.txt').Trim()
$id = [IO.File]::ReadAllText('D:\ds手机端\artifacts\dist\release-id.txt').Trim()
$repo = 'liuaotou/DSH-mobile'
$base = "https://uploads.github.com/repos/$repo/releases/$id/assets"
$files = @(
  @{ Path = 'D:\ds手机端\artifacts\dist\dshm-1.0.0-10000-release.apk'; Name = 'dshm-1.0.0-10000-release.apk'; Label = 'Android APK (signed)' },
  @{ Path = 'D:\ds手机端\artifacts\dist\guji-dsh-shell-win-x64.zip'; Name = 'guji-dsh-shell-win-x64.zip'; Label = 'PC thin shell (Windows x64)' },
  @{ Path = 'D:\ds手机端\artifacts\dist\SHA256SUMS.txt'; Name = 'SHA256SUMS.txt'; Label = 'SHA256 checksums' }
)
foreach ($f in $files) {
  if (-not (Test-Path $f.Path)) { Write-Output ("SKIP missing: " + $f.Path); continue }
  $size = [math]::Round((Get-Item $f.Path).Length / 1MB, 1)
  Write-Output ("UPLOAD start: " + $f.Name + " (" + $size + " MB)")
  $uri = $base + '?name=' + [uri]::EscapeDataString($f.Name) + '&label=' + [uri]::EscapeDataString($f.Label)
  $h = @{ Authorization = "Bearer $tok"; Accept = 'application/vnd.github+json'; 'X-GitHub-Api-Version' = '2022-11-28' }
  try {
    $r = Invoke-RestMethod -Uri $uri -Method Post -Headers $h -InFile $f.Path -ContentType 'application/octet-stream' -TimeoutSec 3600
    Write-Output ("UPLOAD ok: " + $r.name + " size=" + $r.size + " state=" + $r.state)
  } catch {
    Write-Output ("UPLOAD ERR: " + $f.Name + " : " + $_.Exception.Message)
  }
}
Write-Output 'DONE'
