# 给执行 agent 的提示词：做「咕叽DSH」桌面薄壳（T-39）

> 用法：把下面 `---` 之间的整段复制给执行 agent。
> 前提：M0 已完成（见 `notes\现状快照.md`），**不要重做 M0**。

---

你是这个工作区的执行 agent。工作区：`D:\ds手机端`

## 第 0 步：体检（不干活，30 秒）

先读 `notes\现状快照.md`，再跑：

```powershell
Get-NetTCPConnection -LocalPort 3080 -State Listen -ErrorAction SilentlyContinue
Get-Process node -ErrorAction SilentlyContinue
Test-Path artifacts\dsh-run\node_modules\@deepseek-ai\dsh\lib\bin.js
Test-Path assets\branding\guji-dsh.ico
```

**M0（T-01…T-08）已经全部完成，不要重装 dsh、不要重解 asar、不要重跑手机验证。**
`artifacts\dsh-run`、`artifacts\src`、`tools\*`、`assets\branding\` 全部复用。

## 第 1 步：读文档

1. `AGENTS.md` —— 工作守则（尤其 R1/R9/R10）
2. `docs\00-一页纸.md` —— 推荐组合与边界
3. `docs\guides\shell-branding.md` —— 品牌与命名规范，**必须严格遵守**
4. `docs\05-任务分解清单.md` 里的 `T-39`

## 第 2 步：做任务（只做 T-39，做完停）

做一个 Windows 桌面薄壳：Electron 窗口显示 DSH 界面，连「主 Host」地址。电脑端是桌面 App 体验，同时和手机连同一个 Host、共享同一批会话。

### 硬性要求

1. 产品名 **咕叽DSH**：`app.setName('咕叽DSH')` 必须在 `app.whenReady()` 之前；打包 `productName` 同名。
2. **`app.setAppUserModelId('com.guji.dsh.desktop')`** —— 不做这条任务栏会和官方 App 混在一起。
3. 图标用现成的 `assets\branding\guji-dsh.ico`（窗口/托盘/exe 都用），不要自己画。
4. 不要改 `D:\dsh\**`；不要动 `%USERPROFILE%\.dsh\profiles\**`。
5. 薄壳里**不要再起一个 dsh 进程**，它只是显示层。
6. 首次启动无地址时显示「连接地址」输入框；地址用 Electron `safeStorage` 加密后存本地（不要明文）。
7. 托盘常驻：打开窗口 / 连接状态 / 退出；关窗口默认收到托盘，退出二次确认。
8. 单实例锁：重复启动只聚焦已有窗口。
9. 深链 `guji-dsh://`（可选，做不了就记录跳过）。

### 技术边界

- 工程放 `app-shell\`，`package.json`：`name=guji-dsh`、`productName=咕叽DSH`。
- Electron，纯 JS 也行，不要引入前端框架。
- `webPreferences`：`contextIsolation:true`、`nodeIntegration:false`、`sandbox:true`；cookie 用 `session.defaultSession` 持久化，**不要关安全设置**。
- 不要改 DSH 客户端代码，不要往页面注入脚本。
- 启动参数支持 `--url=<主 Host 地址>`，方便自动化验证。

## 第 3 步：验收（不用人手点，自己验）

1. `npm run start` 打开窗口，标题含「咕叽DSH」，任务栏图标是彩色气泡（截图）。
2. 起主 Host 拿地址：
   ```powershell
   powershell -NoProfile -ExecutionPolicy Bypass -File tools\start-web-lan.ps1
   ```
   从 `artifacts\web-lan.log` 里取 `http://<ip>:3080/?token=...`，用 `--url=<该地址>` 启动薄壳，**用 Electron 的 `--remote-debugging-port=9222` + CDP 断言页面已加载**（`artifacts\scratch\*.mjs` 里有现成写法），截图存 `artifacts\shots\shell\`。
3. 任务栏里「咕叽DSH」与「DeepSeek Harness」分组分开（截图对比）。
4. 关窗口后进程还在托盘；托盘「退出」后 `Get-Process` 无残留。
5. `%APPDATA%\咕叽DSH` 被创建；`%APPDATA%\DeepSeek Harness` 的修改时间**没变**。
6. 二次启动不产生第二个窗口（进程数不变）。
7. **收尾**：`tools\start-web-lan.ps1 -Stop`，确认 `Get-NetTCPConnection -LocalPort 3080` 为空（R9）。

## 汇报格式

1) 产物路径（`app-shell\` 下关键文件）
2) 上面 7 条验收的真实结果（通过贴截图名，失败写现象）
3) 跳过/未完成项 + 原因
4) 建议下一步

## 绝对禁止

- ❌ 重做 M0、重装 dsh、重解 asar
- ❌ 改 `D:\dsh\**`、改 `%USERPROFILE%\.dsh\profiles\**`
- ❌ 用官方 App 的 appId 或用户数据目录
- ❌ 起长期驻留的服务（测完必须停并验证端口释放）
- ❌ 为过验收改验收标准

---
