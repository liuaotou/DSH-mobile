# @dsh-mobile/client-ui-mobile

DSH 手机端（Android）的**浏览器半边客户端插件**：让手机浏览器里跑的 DSH Web 客户端变成移动布局。
它不 fork 前端 dist、不改 `D:\dsh\**`，走 DSH 官方的客户端插件机制（`dsh.client` + `dsh-client-modules`）。

## 它解决什么问题

DSH 的 UI 只有一份代码，桌面/网页/手机都是同一份客户端。要给它加「移动布局」，官方机制是**再发布一个客户端插件**：

```
Host 扫 Loader 行 → 组 window.__DSH_BOOT__ → /plugins 组合路由发 factory 包 → 浏览器 apply(ctx) 注册 slot
```

机制细节与源码行号见 [`notes/T-10-客户端插件机制.md`](../notes/T-10-客户端插件机制.md)。

## 导出什么

| 入口 | 文件 | 用途 |
|---|---|---|
| `@dsh-mobile/client-ui-mobile`（`main`） | `lib/index.js` | **Host 半边**：空 `apply()`。没有它 Loader 里就没有行，浏览器永远拿不到本包 |
| `@dsh-mobile/client-ui-mobile/client`（`exports["./client"]`） | `dist/client.js` | **浏览器半边**：`window.__ModuleLoader__.load({id, factory})` 包住的 factory-CJS，导出 `apply` / `inject` / `version` |

`package.json` 里两条硬性声明（缺一条就不进 roster）：

```json
"dsh": { "client": { "platform": "web" } },
"exports": { "./client": { "default": "./dist/client.js" } }
```

## 怎么本地跑

```powershell
cd D:\ds手机端\web-mobile
cmd /c "npm i"
cmd /c "npm run build"     # = build:client (vite) + build:host (tsc)
```

产物：

- `dist/client.js` —— 浏览器包（含 `.map`）
- `lib/index.js` / `lib/index.d.ts` —— host 半边

只做类型检查：`cmd /c "npm run typecheck"`。

## 怎么验证（不用起浏览器）

```powershell
node scripts\verify-load.mjs
```

它会在 Node 里模拟 `window.__ModuleLoader__`，执行 `dist/client.js`，断言：

1. bundle 确实调用了 `window.__ModuleLoader__.load(...)`；
2. `id` 等于包名；
3. `factory(require)` 返回的对象里有可调用的 `apply`；
4. 调 `apply({})` 后控制台出现 `[dsh-mobile] client-ui-mobile v0.1.0 loaded`，且 `globalThis.__DSH_MOBILE__` 被写上。

**这只是「bundle 自身可用」的验证**；「Host 真的加载它」由 T-14 验收（`__DSH_BOOT__` 里出现本包 + `/plugins` 200 + 浏览器 console 有日志）。

## 构建约定（别改坏）

- 平台基线模块（react / react-dom / cordis / dsh-client-store / ui-slots / ui-primitives / ui-dockkit）**必须外部化**，由 DSH 壳提供同一实例；打进 bundle 会让 React 出现两份、slot 失效。清单在 `vite.config.ts` 的 `PLATFORM_MODULES`。
- 产物必须是 **factory-form CJS + `window.__ModuleLoader__.load` 外壳**（Rollup banner/footer 生成）。这是 DSH 的私有约定，不是标准 CJS。
- 不要 minify：DSH 开发期走 source map 调试；正式包再开。
- `rev` 由文件 mtime/ctime/size 生成，覆盖构建产物时**必须真的改写文件**，否则浏览器不会换 URL。

## 当前状态与限制

- T-11：只有骨架（`apply` 打一行日志 + 全局标记），没有 UI。
- 还没接 `ctx.slots`；T-12 起按 `dsh-client-ui-slots` 的 `single/list/keyed/chain` 声明与注册。
- 还没有 `dev.html` 自测页（T-12 加，390×844 / 844×390 两个视口）。
- 未在真实 Host 上加载过 —— T-14 的事。
