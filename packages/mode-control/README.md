# @dsh-mobile/mode-control

T-69 的宿主侧插件：给手机 App 的「本地 ↔ 电脑」模式切换提供两个本机控制路由。

## 解决什么问题

手机上从「本机模式」切到「电脑模式」时，本机 Host 不能立刻被杀 —— 当前这一轮可能正跑到一半。
App 需要先问 Host「现在有没有一轮在跑」，等跑完再让 Host 自己优雅退出（先落盘会话再退进程）。

## 导出什么

- `apply(ctx)`：Cordis 插件入口（profile 里按包名加载）。
- `name`：`'@dsh-mobile/mode-control'`。
- `TurnTracker`：轮次台账（用 `agent/status` 的 `idle`/`running` 维护）。
- `TOKEN_ENV`：`DSHM_CONTROL_TOKEN`，App 启动 Host 时注入。

## 路由（只监听 127.0.0.1，必须带 `X-Dshm-Control: <token>`）

| 方法 | 路径 | 说明 |
|---|---|---|
| GET | `/dshm/health` | 插件存活探针，返回 `{ ok, plugin, version }` |
| GET | `/dshm/turn-state` | `{ running, sessionId, startedAt, active, now }` |
| POST | `/dshm/shutdown` | 空闲时 200 并 SIGTERM 优雅退出；有轮次在跑时 409 `{ running: true }` |

没有 token 时三个路由都返回 503，不会静默放行。

## 事实来源（0.2.2-rc.3 源码，非猜测）

- `agent/status`：`dsh-agent-loop/lib/index.js` 的 `setPhase()`，状态变化时 emit `{ agent, status }`；
- `agent.id` 即 session id（`dsh-api-session-controller` 用 `ctx.sessions.get(agent.id)` 对照）；
- SIGTERM 优雅退出：`dsh/lib/profile-boot-*.js` 注册 `process.on('SIGTERM')` → `dispose()`，5 秒上限。

## 怎么本地跑

```powershell
& web-mobile\node_modules\.bin\tsc.cmd -p packages\mode-control\tsconfig.json
# 产物 lib/ 复制进 artifacts\stage\home\.dsh\profiles\mobile\node_modules\@dsh-mobile\mode-control\
```

PC 上验证（不依赖手机）：

```powershell
$env:DSHM_CONTROL_TOKEN='test-token'
node artifacts\dsh-run\node_modules\@deepseek-ai\dsh\lib\bin.js mobile --no-open --host 127.0.0.1 --port 3199
# 另开一个终端
curl.exe -H "X-Dshm-Control: test-token" http://127.0.0.1:3199/dshm/turn-state
```
