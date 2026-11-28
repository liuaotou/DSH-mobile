# @dsh-mobile/device-auth

T-34 的 Host 侧插件：设备配对 + 长期设备令牌（90 天、滑动续期、可吊销），让手机在电脑 Host 重启后不用重新扫码。

## 解决什么问题

dsh 自带的 `?token=` 是进程启动令牌，Host 一重启就换一把。手机重新连接就得重新扫码。
这个插件给手机发一把**设备令牌**；Host 重启后手机用 `POST /pair/session`（Bearer）换一条
当次进程的登录 URL，重新建立登录 cookie 即可。

## 路由

| 方法 | 路径 | 鉴权 | 说明 |
|---|---|---|---|
| POST | `/pair` | 一次性 code | `{code,deviceName,platform,appVersion}` → `{deviceId,token,hostName,hostVersion,loginUrl}` |
| POST | `/pair/session` | Bearer | Host 重启后换新 `loginUrl`，返回 `{deviceId,url,expiresAt}` |
| POST | `/pair/code` | **仅 loopback** | 配对页/薄壳生成二维码用：`{code,expiresAt}` |
| GET | `/pair/me` | Bearer | 当前设备信息；吊销后 401 |
| GET | `/pair/devices` | loopback 或 Bearer | 设备列表（不含 token） |
| DELETE | `/pair/devices/<deviceId>` | loopback 或 Bearer | 吊销，立即生效 |

错误码：`code_invalid` / `code_expired` / `code_locked`(429) / `already_paired_max`(409) / `device_revoked`(401) / `tls_required`(426)。

## 数据与安全

- `$DSH_HOME/devices.json`，只存 `sha256(token)`；pairingCode 只在内存，重启失效。
- 令牌 32 字节随机 base64url；比较用常量时间。
- 同一客户端连续错 5 次锁 10 分钟；code 5 分钟、用后即焚（建设备成功后才烧）。
- 最多 5 台未吊销设备。
- 非 loopback 默认要求 TLS；开发期 `allowInsecure: true`（T-38 收紧）。

## 导出什么

- `apply(ctx, config)`：Cordis 插件入口。
- `DeviceStore` / `PairingCodes` / `AttemptLimiter`：可单测的纯逻辑。
- `hashToken` / `newToken` / `tokenMatches`。
- `DeviceAuthService`：通过 `ctx.provide('deviceAuth', …)` 暴露给配对页插件。

## 本地跑

```powershell
& web-mobile\node_modules\.bin\tsc.cmd -p packages\device-auth\tsconfig.json
node --test packages\device-auth\test\device-auth.test.mjs
```

curl（Host 监听 127.0.0.1:3199）：

```powershell
$code = (curl.exe -s -X POST http://127.0.0.1:3199/pair/code | ConvertFrom-Json).code
$body = @{code=$code;deviceName='Pixel';platform='android';appVersion='0.1'} | ConvertTo-Json -Compress
$pair = curl.exe -s -X POST http://127.0.0.1:3199/pair -H 'content-type: application/json' -d $body | ConvertFrom-Json
curl.exe -s -H "Authorization: Bearer $($pair.token)" http://127.0.0.1:3199/pair/me
curl.exe -s -X DELETE -H "Authorization: Bearer $($pair.token)" "http://127.0.0.1:3199/pair/devices/$($pair.deviceId)"
```

> 注意：PowerShell 5.1 下 `curl -d` 传中文/引号容易变形，建议把 body 写进临时文件再 `--data-binary "@file"`。

## 还没做的

- 手机端存取令牌（T-35 Keystore）与扫码后走 `/pair` 的流程（T-33 改造）；
- 电脑端「已连接的手机」列表 UI（T-40 之后）。
