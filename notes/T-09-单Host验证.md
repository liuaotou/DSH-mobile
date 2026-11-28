# T-09 · 单 Host 双端可见验证

- 日期：2026-11-14 19:20–19:32
- 主 Host：`dsh web`（0.2.2-rc.1，profile=web-lan，`--host 10.211.105.190 --port 3080`）
- 结论：**通过**。同一个 Host 上，客户端 A 建的会话，客户端 B 刷新后能看到；连"进行中"状态都是共享的。

---

## 1. 做法

| 步骤 | 动作 |
|---|---|
| 1 | `powershell -File tools\start-web-lan.ps1` 起主 Host，拿到带 token 的 URL |
| 2 | 客户端 A = **咕叽DSH 薄壳**（Electron，`--remote-debugging-port=9228`）加载该 URL |
| 3 | 通过 CDP `Input.insertText` + 回车，在 A 里新建会话并发送「T-09 跨端验证：这条会话在主 Host 上」 |
| 4 | 客户端 B = **独立的 headless Edge**（另一个进程、另一份 cookie：`--user-data-dir=C:\tmp\edge-t09 --remote-debugging-port=9229`）加载**同一个 URL** |
| 5 | 在 B 里查 DOM：`document.body.innerText.includes('T-09')` |

## 2. 结果

客户端 B 的 DOM 文本（节选）：

```
新会话
进行中
T-09 跨端验证        2分钟
dsh 手机端移植方案计划  5分钟
一句话自我介绍        2小时
…
已登录 DeepSeek
```

截图：`artifacts\shots\t09\04-edge-second-client.png`（B 的侧栏里出现 A 建的会话，且带「进行中」标记）

客户端 A（薄壳）截图：`artifacts\shots\t09\01-shell-created.png`

## 3. 说明与边界

1. **这不是"同步功能"，是"同一个 Host"**：两个客户端连的是同一个 Host 进程，会话列表本来就只有一份（见 docs/02 §五之二）。
2. **手机侧没能截到列表**：手机 Chrome 这次是在抖音的浮窗里打开页面（`am start` 被浮窗接管），侧栏抽屉点不开；`adb forward localabstract:chrome_devtools_remote` 也不可用（该 Chrome 未开 devtools socket）。手机能连上同一个 Host、完成 token 兑换（M0 已证）；"手机看到同一批会话"由 B 端的同构证明 + 手机连同一 Host 推断，**不是手机直拍**。
3. **进行中状态共享**：B 端看到"进行中"，说明连运行态也是同一个 Host 在维护。

## 4. 收尾

- 已 `-Stop` 主 Host，`Get-NetTCPConnection -LocalPort 3080` 返回空；
- electron / msedge 进程均为 0；`adb forward --remove tcp:9222` 已执行；
- 复用的脚本：`artifacts\t09-send.mjs`（CDP 输入并回车）、`artifacts\cdp-eval.mjs`（页面内执行 JS）、`artifacts\cdp-shot.mjs`（截图）。
