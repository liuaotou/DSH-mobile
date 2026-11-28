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
export declare const name = "@dsh-mobile/mode-control";
/** 与 App（LocalHost.java）约定的环境变量名。 */
export declare const TOKEN_ENV = "DSHM_CONTROL_TOKEN";
export interface ActiveTurn {
    sessionId: string;
    startedAt: number;
}
interface PluginContext {
    on(event: string, listener: (...args: any[]) => void): unknown;
    inject(deps: string[], callback: (scope: any) => void): unknown;
    logger?: {
        info(message: string): void;
        warn(message: string): void;
    };
}
export interface NotifyEvent {
    id: number;
    type: 'turn-complete' | 'turn-error' | 'approval';
    sessionId: string;
    title?: string;
    message?: string;
    at: number;
}
/** 最近事件环形缓冲：App 轮询 /dshm/events 取增量，用来发系统通知。 */
export declare class EventLog {
    private seq;
    private readonly entries;
    push(event: Omit<NotifyEvent, 'id' | 'at'> & {
        at?: number;
    }): NotifyEvent;
    since(after: number): {
        events: NotifyEvent[];
        last: number;
    };
}
/**
 * 一轮的生命周期表。key 用 agent.id（= session id）。
 * `startedAt` 取该 agent 进入 running 的时刻；重启后的 Host 从空表开始。
 */
export declare class TurnTracker {
    private readonly active;
    markRunning(sessionId: string, at?: number): void;
    markIdle(sessionId: string): void;
    snapshot(): {
        running: boolean;
        sessionId: string | null;
        startedAt: number | null;
        active: ActiveTurn[];
    };
}
/**
 * Cordis 插件入口。profile 里以真实目录随包发布（与 android-sandbox 同款）。
 */
export declare function apply(ctx: PluginContext): void;
export {};
