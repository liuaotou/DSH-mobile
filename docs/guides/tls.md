# TLS 接入指引（手机通过 HTTPS 连电脑 Host）

> 状态：**文档已写，未按本文从零复现过**（2026-11-28 凌晨）。凡标「未验证」的步骤，明早第一次跑时要顺手记结果。
> 相关：T-36（本文）、T-37（异地场景见 `tailscale.md`）、T-38（release 只允许 HTTPS）。

## 0. 为什么必须 HTTPS

- release 包从 T-38 起**拒绝 http://**（`ConnectionPolicy` 拦截，只有 `127.0.0.1`/debug 包例外）；
- dsh 的登录 cookie 在 `Secure` 下才带得出去；http 下手机和电脑不同源，cookie 也容易丢。

两条路，**优先第一条**（不需要域名、不引第三方进程）。

## 1. 内建 TLS（首选）

### 1.1 一键生成自签证书（含手机实际访问地址的 SAN）

```powershell
# 先把电脑的 LAN IP 填进 -DnsName（IP 也要写进去，手机是用 IP 访问的）
powershell -NoProfile -ExecutionPolicy Bypass -File tools\gen-dev-cert.ps1 `
  -CommonName dshm-local -DnsName "10.230.58.72" -OutDir artifacts\certs
```

产物：
- `artifacts\certs\dshm-local.pem`（证书，给 node `--tls-cert`）
- `artifacts\certs\dshm-local-key.pem`（私钥，给 node `--tls-key`）
- `artifacts\certs\dshm-local.pfx`（给手机装根证书用，口令在脚本输出里）

脚本优先用 `openssl`（Git for Windows 自带）；没有 openssl 时退化到 `New-SelfSignedCertificate` + `certutil` 导出，
并在屏幕上说明要补哪一步。**私钥不要进仓库**（`artifacts\certs` 已在工作区，提交前确认没被拷到别处）。

### 1.2 起 Host

`tools\start-web-lan.ps1` 目前是 http；要 https 时手动跑（参数以 `dsh web --help` 输出为准）：

```powershell
node artifacts\dsh-run\node_modules\@deepseek-ai\dsh\lib\bin.js web `
  --host 10.230.58.72 `
  --port 3443 `
  --tls-cert artifacts\certs\dshm-local.pem `
  --tls-key  artifacts\certs\dshm-local-key.pem
```

- 0.2.2 起 `--host 0.0.0.0` 被 schema 拒绝，**只能写具体网卡 IP**（写对了手机就天然被信任围栏接受，不需要 `--trusted-host`）。
- 打印出来的 URL 会是 `https://10.230.58.72:3443/?token=…`。

### 1.3 手机侧信任自签证书

WebView 不认自签证书，必须先装根证书：

1. 把 `dshm-local.pfx`（或 `.cer`）传到手机；
2. 设置 → 安全 → 加密与凭据 → 安装证书 → **CA 证书** → 选文件（有的 ROM 在「安装未知应用」里）；
3. 装完在「受信任的凭据 → 用户」里能看到 `dshm-local`。

> `TODO(待验证)`：Android 7+ 用户证书对 WebView 默认**不被信任**（app 需 `networkSecurityConfig` 声明）。
> 我们已在 `res\xml\network_security_config.xml` 里放开用户 CA（T-38 时加过），但**没有用自签 https 实测过**。
> 若手机仍报证书错误：改用 Caddy（§2）或 Tailscale（T-37，证书由 Let's Encrypt 签，系统天然信任）。

### 1.4 验收（未做）

- 手机浏览器先开 `https://<IP>:3443/?token=…` → 无证书警告（或已信任）；
- App 里粘贴 URL → 能进；
- `Set-Cookie` 带 `Secure`（电脑侧 curl `-k -i` 看响应头）。

## 2. Caddy 反代（有域名时）

需要域名 + 能解析到这台电脑（内网用 hosts 或内网 DNS）。

`Caddyfile`：

```
dsh.example.com {
    reverse_proxy 10.230.58.72:3080
}
```

```powershell
caddy run --config Caddyfile
node ...\bin.js web --host 10.230.58.72 --port 3080 `
  --public-url https://dsh.example.com `
  --trusted-host dsh.example.com
```

- `--public-url`：Host 生成的回调/静态资源地址用它；
- `--trusted-host`：信任围栏额外放行的 Host 头（反代后 Host 头变成域名，不放行会被拒）；
- Caddy 自动签证书（需要 80/443 可达；内网域名签不了就走 `tls internal` + 手动信任，等于回到 §1.3）。

**不要**把 3080/3443 映射到公网（`docs\06` 红线）。

## 3. 常见坑

| 现象 | 原因 | 处理 |
|---|---|---|
| `--host 0.0.0.0` 报 schema 错 | 0.2.2 起禁止 | 写具体 IP |
| 手机连上就 401 | 用了裸地址/旧 cookie | 用带 token 的完整 URL；App 侧先清 cookie 再导航 |
| 证书错误 `ERR_CERT_AUTHORITY_INVALID` | 自签未装信任 | §1.3；或换 Let's Encrypt |
| `curl` 502 | 本机 `HTTP_PROXY=127.0.0.1:7897` | 加 `--noproxy '*'` |
| 装完 CA 仍不信任 | 用户证书没被 WebView 采纳 | 见 §1.3 的 TODO；退 Caddy/Tailscale |

## 4. 未做

- **本机没有 openssl**（2026-11-28 实测 `Get-Command openssl` 为空）：`tools\gen-dev-cert.ps1` 会走
  `New-SelfSignedCertificate` 分支，只能产出「证书 PEM + PFX」，**导不出 PEM 私钥**（.NET Framework 无 PKCS#8 写出）。
  想走内建 TLS：装 Git for Windows（带 openssl）后重跑，或改用 Caddy（自动签）/ Tailscale（Let's Encrypt）。
- 脚本尚未在「有 openssl」的机器上完整跑通；
- 没有把 https 集成进 `tools\start-web-lan.ps1`（现在是 http，属已知缺口，写进 `docs\05` T-36）；
- 自签证书在 Android WebView 下的信任行为未实测（见 §1.3 的 TODO）。
