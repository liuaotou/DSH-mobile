/**
 * @dsh-mobile/host-pair —— T-32 电脑端配对页。
 *
 * 为什么不是挂在 Host 的 /pair 路由上：2026-11-14 实测，Host 只绑 LAN IP（`--host 10.211.105.190`），
 * 所以 `http://127.0.0.1:3080/pair` 根本连不上；而挂在 LAN IP 上谁能访问谁就能拿到 token。
 *
 * 做法：插件在 **127.0.0.1 上另起一个只监听回环的小 HTTP 服务**（端口由系统分配），
 * 只服务 `/pair`，页面里是当前进程带 token 的 LAN URL 二维码。手机上扫码即可连上。
 *
 * 安全边界（docs/06）：
 * - 配对页只在 127.0.0.1 上可达，且二维码只出现在电脑屏幕上，不通过网络发给手机；
 * - 页面 `cache-control: no-store`；服务只实现 GET /pair，其他一律 404；
 * - 插件 dispose 时关掉监听。
 *
 * 依据：
 * - `ctx.connection.authenticatedUrl(baseUrl)` 生成带 token 的 URL（dsh-client-connection/lib/index.js:374）；
 * - Host 的 host/port 从 `ctx.webServer.host` / `.port` 读（dsh-host-webserver/lib/index.js:164-169）。
 */
import { createServer, type Server } from 'node:http'
import type { AddressInfo } from 'node:net'
import { mkdirSync, writeFileSync, rmSync } from 'node:fs'
import { homedir, hostname } from 'node:os'
import { join } from 'node:path'
import QRCode from 'qrcode'
import { apply as applyDeviceAuth } from '../../device-auth/lib/index.js'

/** 发现文件：只写回环端口（**不写 token**），给薄壳/脚本用。 */
function discoveryFile(): string {
  return join(homedir(), '.dsh', 'pair.json')
}

/** Cordis 服务注入：connection 给 token URL，webServer 给绑定地址。 */
export const inject = ['connection', 'webServer']

interface WebServerLike {
  host: string
  port: number
}

interface ConnectionLike {
  authenticatedUrl(baseUrl: string): string
}

interface ApplyContext {
  webServer: WebServerLike
  connection: ConnectionLike
  effect(callback: () => () => void, label?: string): void
  logger: { info(message: string): void; warn(message: string | Error): void }
  get(name: string): any
}

/** 手机能访问的 Host 根地址（**不带 token**，token 已换成一次性 code）。 */
function connectUrl(ctx: ApplyContext): string {
  return `http://${ctx.webServer.host}:${ctx.webServer.port}`
}

function esc(value: string): string {
  return value
    .replaceAll('&', '&amp;')
    .replaceAll('<', '&lt;')
    .replaceAll('>', '&gt;')
    .replaceAll('"', '&quot;')
}

function page(url: string, code: string, qrDataUrl: string): string {
  return `<!doctype html>
<html lang="zh-CN"><head>
<meta charset="utf-8" />
<meta name="viewport" content="width=device-width, initial-scale=1" />
<meta name="color-scheme" content="light" />
<title>咕叽DSH · 手机连接</title>
<style>
  :root { color-scheme: light; }
  body { margin: 0; min-height: 100vh; display: grid; place-items: center;
         font: 15px/1.6 -apple-system, "Segoe UI", "Microsoft YaHei", sans-serif;
         background: #f6f7f9; color: #1a1a1a; }
  .card { background: #fff; border-radius: 18px; padding: 28px 32px; box-shadow: 0 8px 40px rgba(0,0,0,.08);
          max-width: 420px; text-align: center; }
  h1 { font-size: 20px; margin: 0 0 4px; letter-spacing: .5px; }
  .sub { color: #6b7280; font-size: 13px; margin: 0 0 18px; }
  img { width: 300px; height: 300px; image-rendering: pixelated; display: block; margin: 0 auto 14px; }
  .code { font: 600 20px/1.4 ui-monospace, Consolas, monospace; letter-spacing: 2px; margin: 4px 0 10px; }
  ol { text-align: left; margin: 0 0 6px; padding-left: 1.3em; color: #374151; font-size: 14px; }
  .url { font: 11px/1.4 ui-monospace, Consolas, monospace; color: #9ca3af; word-break: break-all; margin-top: 12px; }
</style></head>
<body><div class="card">
  <h1>咕叽DSH · 手机连接</h1>
  <p class="sub">手机 App 里点「扫码连接」，对准下面的二维码（5 分钟内有效，用一次作废）</p>
  <img alt="connect QR" src="${qrDataUrl}" />
  <div class="code">${esc(code)}</div>
  <ol>
    <li>手机打开咕叽DSH</li>
    <li>点「扫码连接」并允许相机</li>
    <li>扫这个码 → 配对成功后自动连上</li>
  </ol>
  <div class="url">${esc(url)}</div>
</div></body></html>`
}

/**
 * Host 插件入口。
 * @param ctx Cordis host 上下文（注入 connection / webServer）。
 */
export function apply(ctx: ApplyContext): void {
  // T-34：把 device-auth 装在同一条 Host 上（profile 是 link 到工作区的，不新增依赖行）。
  const deviceAuth = applyDeviceAuth(ctx as any, {})
  let server: Server | undefined

  const handle = (req: import('node:http').IncomingMessage, res: import('node:http').ServerResponse): void => {
    if (req.method !== 'GET' || (req.url ?? '/') !== '/pair') {
      res.writeHead(404, { 'content-type': 'text/plain; charset=utf-8' })
      res.end('not found')
      return
    }
    void (async () => {
      try {
        const issued = deviceAuth.issuePairCode()
        const base = connectUrl(ctx)
        // 二维码只放一次性 code，不放进程 token（T-34）。
        const payload = JSON.stringify({ v: 1, url: base, code: issued.code, name: hostname() })
        const qr = await QRCode.toDataURL(payload, { margin: 1, width: 600, errorCorrectionLevel: 'M' })
        res.writeHead(200, { 'content-type': 'text/html; charset=utf-8', 'cache-control': 'no-store' })
        res.end(page(base, issued.code, qr))
      } catch (error) {
        ctx.logger.warn(error instanceof Error ? error : new Error(String(error)))
        res.writeHead(500, { 'content-type': 'text/plain; charset=utf-8' })
        res.end('pair page failed\n' + (error instanceof Error ? (error.stack ?? error.message) : String(error)))
      }
    })()
  }

  ctx.effect(() => {
    server = createServer(handle)
    server.listen(0, '127.0.0.1', () => {
      const address = server?.address() as AddressInfo | null
      if (address !== null && typeof address === 'object') {
        try {
          mkdirSync(join(homedir(), '.dsh'), { recursive: true })
          writeFileSync(
            discoveryFile(),
            JSON.stringify({ port: address.port, host: '127.0.0.1', pid: process.pid, at: new Date().toISOString() }, null, 2),
            'utf8',
          )
        } catch (error) {
          ctx.logger.warn(error instanceof Error ? error : new Error(String(error)))
        }
        ctx.logger.info(`host-pair: 手机配对页 → http://127.0.0.1:${address.port}/pair （仅本机可开）`)
      }
    })
    return () => {
      server?.close()
      server = undefined
      try {
        rmSync(discoveryFile(), { force: true })
      } catch {}
    }
  }, 'host-pair: loopback pair page')
}
