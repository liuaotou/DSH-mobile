$ErrorActionPreference = 'Stop'
$tok = [IO.File]::ReadAllText('D:\keys\github-token.txt').Trim()
$h = @{
  Authorization       = "Bearer $tok"
  Accept              = 'application/vnd.github+json'
  'X-GitHub-Api-Version' = '2022-11-28'
}
$repo = 'liuaotou/DSH-mobile'

# 1) 仓库描述
$desc = 'DSH 手机端：把 DeepSeek Harness 装进 Android——一个 APK，支持「连电脑」与「手机本地跑 Host」双模式。'
$body = @{ description = $desc; has_issues = $true; has_wiki = $false } | ConvertTo-Json -Depth 3
$bytes = [Text.Encoding]::UTF8.GetBytes($body)
$r = Invoke-RestMethod -Uri "https://api.github.com/repos/$repo" -Method Patch -Headers $h -Body $bytes -ContentType 'application/json; charset=utf-8' -TimeoutSec 30
Write-Output ("PATCH ok desc=" + $r.description)

# 2) topics
$topics = @{ names = @('dsh','deepseek-harness','android','capacitor','apk','mobile','agent','llm') } | ConvertTo-Json -Depth 3
$tb = [Text.Encoding]::UTF8.GetBytes($topics)
$t = Invoke-RestMethod -Uri "https://api.github.com/repos/$repo/topics" -Method Put -Headers $h -Body $tb -ContentType 'application/json; charset=utf-8' -TimeoutSec 30
Write-Output ("TOPICS ok: " + ($t.names -join ','))

# 3) 创建 release
$notes = [IO.File]::ReadAllText('D:\ds手机端\docs\RELEASE-1.0.0.md', [Text.Encoding]::UTF8)
$payload = @{ tag_name = 'v1.0.0'; name = '咕叽DSH 1.0.0'; body = $notes; draft = $false; prerelease = $false } | ConvertTo-Json -Depth 4
$pb = [Text.Encoding]::UTF8.GetBytes($payload)
$rel = Invoke-RestMethod -Uri "https://api.github.com/repos/$repo/releases" -Method Post -Headers $h -Body $pb -ContentType 'application/json; charset=utf-8' -TimeoutSec 60
Write-Output ("RELEASE ok id=" + $rel.id + " url=" + $rel.html_url + " bodyLen=" + $rel.body.Length)
$rel.id | Set-Content 'D:\ds手机端\artifacts\dist\release-id.txt' -Encoding ASCII
