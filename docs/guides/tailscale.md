# Tailscale 接入（异地：手机不在同一 WiFi）

> 状态：**文档已写，未验证**（2026-11-28 凌晨，手机已拔）。第一次跑时把实际输出补回本文。
> 适用：手机用 4G、电脑在家里/公司内网，两边都能装 Tailscale 的场景。相关：T-37、`tls.md`。

## 0. 为什么用 Tailscale

- 不需要公网 IP、不需要端口映射（不用碰防火墙就能被另一台设备访问，前提是两端都在同一 tailnet）；
- `tailscale cert` 能拿到 **Let's Encrypt 签的证书**（域名 `<机器>.<tailnet>.ts.net`），手机系统天然信任 → 不用装自签 CA；
- 缺点：两端都必须装并登录同一 tailnet；国内网络下 DERP 中继可能较慢。

## 1. 两端安装与登录

1. 电脑：装 Tailscale → 登录 → 记 `tailscale ip -4`（例如 `100.101.102.103`）与机器名
   （`tailscale status --json` 里的 `DNSName`，形如 `mypc.tailxxxx.ts.net`）。
2. 手机：应用商店装 Tailscale → 登录**同一个账号** → 打开 VPN 开关（通知栏会出现钥匙图标）。
3. 互通验证：手机浏览器开 `http://100.101.102.103:3080/`（先不加密，确认链路通）。

## 2. 申请证书

```powershell
tailscale cert mypc.tailxxxx.ts.net
# 产物：mypc.tailxxxx.ts.net.crt / mypc.tailxxxx.ts.net.key（当前目录）
```

前提：tailnet 管理后台已开启 **HTTPS Certificates**（DNS 页面）；否则报 `HTTPS is not enabled`。

## 3. 起 Host（HTTPS + 域名）

```powershell
node artifacts\dsh-run\node_modules\@deepseek-ai\dsh\lib\bin.js web `
  --host 100.101.102.103 `
  --port 3443 `
  --tls-cert .\mypc.tailxxxx.ts.net.crt `
  --tls-key  .\mypc.tailxxxx.ts.net.key `
  --public-url https://mypc.tailxxxx.ts.net `
  --trusted-host mypc.tailxxxx.ts.net
```

- `--host` 只认具体 IP，`0.0.0.0` 会被拒（0.2.2 起）；
- `--trusted-host` 必填，否则 Host 头校验会拒掉域名访问；
- 打印的 URL 用**域名**那段（`https://mypc.tailxxxx.ts.net/?token=…`），手机端别用 IP —— 证书 SAN 只有域名。

## 4. 手机侧

1. 确认 Tailscale 在线（手机通知栏钥匙图标）；
2. App 连接页粘贴 `https://mypc.tailxxxx.ts.net/?token=…` → release 包也放行（HTTPS + SAN 匹配）；
3. `Set-Cookie` 应为 `Secure`。

## 5. 验收（未做）

- [ ] 手机关 WiFi、只用 4G，Tailscale 开启 → App 能进并对话；
- [ ] 断网 30 秒再恢复 → App 自动重连（T-71 的网络回调）；
- [ ] 延迟记录：`tailscale ping mypc` 的 RTT，与同 WiFi 对比。

## 6. 已知坑（经验 + 待验证）

| 现象 | 说明 |
|---|---|
| `tailscale cert` 报 HTTPS 未启用 | 管理后台 → DNS → 打开 HTTPS Certificates |
| 手机能 ping 通但打不开 | 检查 `--host` 是否写了 tailscale IP；`--trusted-host` 是否漏 |
| 速度慢/断流 | 走了 DERP 中继；`tailscale netcheck` 看是否 UDP 直连失败 |
| MagicDNS 名字解析失败 | 手机尾灯客户端里打开「Use Tailscale DNS」 |
| 证书 90 天过期 | Let's Encrypt 短期证书，需定期 `tailscale cert` 续；未做自动化 |
