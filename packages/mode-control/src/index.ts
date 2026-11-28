/**
 * @dsh-mobile/mode-control —— 本机 Host 的「模式切换」控制面（T-69）。
 *
 * 解决什么问题：
 *   手机上从「本机模式」切到「电脑模式」时，本机 Host 不能立刻被杀掉 —— 当前这一轮
 *   可能正跑到一半。App（Java 前台服务）需要知道「现在有没有一轮在跑」，并在跑完后
 *   让 Host 自己优雅退出（先落盘会话，再退进程）。
 *
 * 对外路由（只监听 127.0.0.1，且必须带 X-Dshm-Control 头）：
 *   GET  /dshm/turn-state → { running, sessionId, startedAt, active: [...] }
 *   GET  /dshm/health     → { ok: true, plugin, version }（App 用来确认插件真的加载了）
 *   POST /dshm/shutdown   → 204/202；当前有轮次在跑时返回 409 + { running: true }
 *
 * 一轮开始/结束的事实来源（0.2.2-rc.3 实测源码，不是猜的）：
 *   - `agent/status` 事件：payload { agent, status }，status 取 'idle' | 'running'
 *     （`dsh-agent-loop/lib/index.js` 的 `setPhase()` 只在状态变化时 emit）；
 *   - `agent.id` 就是 session id（`dsh-api-session-controller` 用 `ctx.sessions.get(agent.id)`
 *     判断是否同一个 session）。
 *   子 agent 也会发 `agent/status`；只要还有任意一个 agent 在 running，就认为「本轮未结束」，
 *   这是更保守、也更安全的判据（主 agent 等子 agent 时本来也仍是 running）。
 *
 * 退出方式：
 *   走 dsh 自己的 SIGTERM 处理（`dsh/lib/profile-boot-*.js`：SIGTERM → 有界 dispose，
 *   5 秒上限），而不是 `process.exit()` —— 后者会跳过 session flush。
 *
 * 安全：
 *   - token 由 App 生成，经环境变量 `DSHM_CONTROL_TOKEN` 传入，同时落盘
 *     `files/control.token`（0600）供 Java 读取；插件不把 token 写日志。
 *   - 只做常量时间比较；没有 token 时所有路由返回 503（不静默放行）。
 */

import { timingSafeEqual } from 'node:crypto'

export const name = '@dsh-mobile/mode-control'

/** 与 App（LocalHost.java）约定的环境变量名。 */
export const TOKEN_ENV = 'DSHM_CONTROL_TOKEN'

const VERSION = '0.1.0'

export interface ActiveTurn {
  sessionId: string
  startedAt: number
}

interface PluginContext {
  on(event: string, listener: (...args: any[]) => void): unknown
  inject(deps: string[], callback: (scope: any) => void): unknown
  logger?: { info(message: string): void; warn(message: string): void }
}

export interface NotifyEvent {
  id: number
  type: 'turn-complete' | 'turn-error' | 'approval'
  sessionId: string
  title?: string
  message?: string
  at: number
}

/** 最近事件环形缓冲：App 轮询 /dshm/events 取增量，用来发系统通知。 */
export class EventLog {
  private seq = 0
  private readonly entries: NotifyEvent[] = []

  push(event: Omit<NotifyEvent, 'id' | 'at'> & { at?: number }): NotifyEvent {
    const full: NotifyEvent = { ...event, id: ++this.seq, at: event.at ?? Date.now() }
    this.entries.push(full)
    if (this.entries.length > 50) this.entries.shift()
    return full
  }

  since(after: number): { events: NotifyEvent[]; last: number } {
    return {
      events: this.entries.filter((e) => e.id > after),
      last: this.seq,
    }
  }
}

function sessionTitle(agent: any): string | undefined {
  const title = agent?.session?.header?.title ?? agent?.session?.title
  return typeof title === 'string' && title.trim().length > 0 ? title.trim() : undefined
}

function errorText(error: unknown): string {
  if (error instanceof Error) return error.message
  if (typeof error === 'string') return error
  try {
    return JSON.stringify(error).slice(0, 200)
  } catch {
    return '未知错误'
  }
}

function sendJson(res: any, status: number, body: unknown): void {
  const text = JSON.stringify(body)
  res.statusCode = status
  res.setHeader('content-type', 'application/json; charset=utf-8')
  res.setHeader('cache-control', 'no-store')
  res.setHeader('content-length', Buffer.byteLength(text))
  res.end(text)
}

function tokenMatches(expected: string, provided: unknown): boolean {
  if (typeof provided !== 'string' || provided.length === 0) return false
  const a = Buffer.from(expected, 'utf8')
  const b = Buffer.from(provided, 'utf8')
  if (a.length !== b.length) return false
  try {
    return timingSafeEqual(a, b)
  } catch {
    return false
  }
}

/**
 * 一轮的生命周期表。key 用 agent.id（= session id）。
 * `startedAt` 取该 agent 进入 running 的时刻；重启后的 Host 从空表开始。
 */
export class TurnTracker {
  private readonly active = new Map<string, ActiveTurn>()

  markRunning(sessionId: string, at = Date.now()): void {
    if (!this.active.has(sessionId)) this.active.set(sessionId, { sessionId, startedAt: at })
  }

  markIdle(sessionId: string): void {
    this.active.delete(sessionId)
  }

  snapshot(): { running: boolean; sessionId: string | null; startedAt: number | null; active: ActiveTurn[] } {
    const active = [...this.active.values()].sort((x, y) => x.startedAt - y.startedAt)
    const first = active[0] ?? null
    return {
      running: active.length > 0,
      sessionId: first ? first.sessionId : null,
      startedAt: first ? first.startedAt : null,
      active,
    }
  }
}

/**
 * Cordis 插件入口。profile 里以真实目录随包发布（与 android-sandbox 同款）。
 */
export function apply(ctx: PluginContext): void {
  const token = process.env[TOKEN_ENV] ?? ''
  if (token.length === 0) {
    ctx.logger?.warn(
      'mode-control: DSHM_CONTROL_TOKEN 未设置，控制路由返回 503（这是给手机 App 用的插件，PC 上不影响对话）',
    )
  }

  const tracker = new TurnTracker()
  const events = new EventLog()
  const running = new Set<string>()
  ctx.on('agent/status', (payload: { agent?: { id?: unknown }; status?: unknown }) => {
    const id = payload?.agent?.id
    if (typeof id !== 'string' || id.length === 0) return
    if (payload.status === 'running') {
      running.add(id)
      tracker.markRunning(id)
      return
    }
    if (payload.status !== 'idle') return
    const wasRunning = running.delete(id)
    tracker.markIdle(id)
    if (wasRunning) {
      events.push({
        type: 'turn-complete',
        sessionId: id,
        title: sessionTitle(payload.agent),
      })
    }
  })
  // agent 被销毁时不会补发 idle；不清理会让「本轮未结束」永远为真。
  ctx.on('agent/disposed', (payload: { agent?: { id?: unknown } } | { id?: unknown }) => {
    const agent = (payload as any)?.agent ?? payload
    const id = (agent as any)?.id
    if (typeof id === 'string' && id.length > 0) {
      running.delete(id)
      tracker.markIdle(id)
    }
  })
  ctx.on('agent/error', (payload: { agent?: { id?: unknown }; error?: unknown }) => {
    const id = payload?.agent?.id
    if (typeof id !== 'string' || id.length === 0) return
    events.push({
      type: 'turn-error',
      sessionId: id,
      title: sessionTitle(payload.agent),
      message: errorText(payload.error),
    })
  })
  // 审批是 waterfall：旁听但不能改变结果，必须 next()。
  ctx.on('approval/request', async (req: any, next: () => Promise<unknown>) => {
    const id = req?.agent?.id
    if (typeof id === 'string' && id.length > 0) {
      events.push({
        type: 'approval',
        sessionId: id,
        title: sessionTitle(req.agent),
        message: [req.toolName, req.reason].filter((x: unknown) => typeof x === 'string' && x).join('：') || '需要审批',
      })
    }
    return next()
  })

  const authorized = (req: any, res: any): boolean => {
    if (token.length === 0) {
      sendJson(res, 503, { ok: false, code: 'control-token-missing' })
      return false
    }
    if (!tokenMatches(token, req.headers?.['x-dshm-control'])) {
      sendJson(res, 403, { ok: false, code: 'forbidden' })
      return false
    }
    return true
  }

  ctx.inject(['webServer'], (scope: any) => {
    const register = (path: string, handler: (req: any, res: any) => void) =>
      scope.effect(
        () => scope.webServer.register({ kind: 'exact', path, handler }),
        `mode-control: ${path}`,
      )

    register('/dshm/health', (req: any, res: any) => {
      if (req.method !== 'GET') {
        res.setHeader('allow', 'GET')
        sendJson(res, 405, { ok: false, code: 'method-not-allowed' })
        return
      }
      if (!authorized(req, res)) return
      sendJson(res, 200, { ok: true, plugin: name, version: VERSION })
    })

    register('/dshm/turn-state', (req: any, res: any) => {
      if (req.method !== 'GET') {
        res.setHeader('allow', 'GET')
        sendJson(res, 405, { ok: false, code: 'method-not-allowed' })
        return
      }
      if (!authorized(req, res)) return
      const snap = tracker.snapshot()
      sendJson(res, 200, {
        running: snap.running,
        sessionId: snap.sessionId,
        startedAt: snap.startedAt,
        active: snap.active,
        now: Date.now(),
      })
    })

    register('/dshm/events', (req: any, res: any) => {
      if (req.method !== 'GET') {
        res.setHeader('allow', 'GET')
        sendJson(res, 405, { ok: false, code: 'method-not-allowed' })
        return
      }
      if (!authorized(req, res)) return
      const url = new URL(String(req.url ?? '/'), 'http://127.0.0.1')
      const after = Number(url.searchParams.get('after') ?? '0')
      const snapshot = events.since(Number.isFinite(after) && after >= 0 ? after : 0)
      sendJson(res, 200, { events: snapshot.events, last: snapshot.last, now: Date.now() })
    })

    register('/dshm/shutdown', (req: any, res: any) => {
      if (req.method !== 'POST') {
        res.setHeader('allow', 'POST')
        sendJson(res, 405, { ok: false, code: 'method-not-allowed' })
        return
      }
      if (!authorized(req, res)) return
      const snap = tracker.snapshot()
      if (snap.running) {
        // 调用方（App 的 stopWhenIdle）应该继续轮询，而不是把正在跑的一轮掐掉。
        sendJson(res, 409, {
          ok: false,
          code: 'turn-running',
          running: true,
          sessionId: snap.sessionId,
          startedAt: snap.startedAt,
        })
        return
      }
      const body = JSON.stringify({ ok: true, stopping: true })
      res.statusCode = 200
      res.setHeader('content-type', 'application/json; charset=utf-8')
      res.setHeader('cache-control', 'no-store')
      res.setHeader('content-length', Buffer.byteLength(body))
      // 先把响应刷出去，再走 dsh 的 SIGTERM 优雅退出（5s 上限，flush 由 dispose 负责）。
      res.end(body, () => {
        setTimeout(() => {
          try {
            process.kill(process.pid, 'SIGTERM')
          } catch {
            process.exit(0)
          }
        }, 150)
      })
    })
  })
}
