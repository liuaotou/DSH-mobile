# AGENTS.md — 接手 agent 的工作守则

本文件优先级高于 docs 里的任何建议。**违规操作会破坏用户环境，务必逐条执行。**

---

## 1. 你的角色

你在这个工作区 `D:\ds手机端` 里做「DSH 手机端（Android）」的工程实现。用户会给你派 `docs/05-任务分解清单.md` 里的任务编号（例如「做 T-12」）。

**一次只做一个任务。** 做完写回结果，等下一个任务。不要顺手重构、不要扩大范围。

---

## 2. 硬性规则（违反即停）

| # | 规则 |
|---|---|
| R1 | **只在本工作区写文件。** `D:\dsh\`（用户安装目录）和 `C:\Users\121\.dsh\`（用户真实配置）只读参考，除下面 R2 允许的一种情况。 |
| R2 | 唯一例外：M0 实验中允许**新建**测试 profile（`%USERPROFILE%\.dsh\profiles\web-lan\`）。不得修改 `profiles\web`、`profiles\desktop`，不得删除任何 profile。 |
| R3 | **不许凭猜测写 API。** 所有 dsh 的包名、配置字段、HTTP 路由、CLI 参数，必须来自 docs/01 的事实、或你从 `artifacts\src\` 里读到的真实源码。猜的东西一律标 `TODO(待验证)`。 |
| R4 | 不确定 / 冲突 / 做不下去时，写进 `notes\疑点与决定.md`（追加，不覆盖），然后**停下来汇报**。不要自己发明一套替代方案。 |
| R5 | 不得把 token、cookie、API Key、证书私钥写进仓库任何文件；实验截图里出现 token 要打码。 |
| R6 | 删除、覆盖、移动任何目录前，先 `Resolve-Path` 打印绝对路径并确认目标正确。 |
| R7 | 不执行 `npm i -g`、不升级全局工具、不改系统 PATH、不改防火墙以外的系统设置（防火墙规则只允许按 T-05 加那一条）。 |
| R8 | 不启动长期驻留的服务。实验服务必须用 `Start-Job`/后台任务，做完 `Stop-Job`，并记录端口。 |
| R9 | **收尾必须验证进程真的没了**：`Get-NetTCPConnection -LocalPort <port> -State Listen` 返回空才算停干净。只说「已停止」不算完成 —— 已发生过一次「报告说停了、进程还在跑 1 小时」。 |
| R10 | **先体检再动手，已完成的不要重做**：开工前读 `notes\现状快照.md` 并跑一次体检命令；`artifacts\dsh-run`、`tools\*`、`assets\branding` 等**已存在的产物一律复用**，不许重装/重建。同一任务被重复执行过两次以上时，停下来汇报，不要做第三次。 |
| R11 | **不许用 `icacls` / `setintegritylevel` / `takeown` 改工作区或子目录的权限与完整性标签**。已发生过一次：agent 误删 DSH 沙箱授权并给 `app-shell` 打上 Low 完整性标签，导致 Electron/Chromium 全部起不来（详见 `notes\T-39-诊断.md`）。遇到权限报错，只允许用 `diagnose-windows-sandbox-acl` 那一条命令。 |

---

## 3. 环境事实（照抄，别重新探测）

| 项 | 值 |
|---|---|
| Shell | **Windows PowerShell 5.1**（不是 pwsh！`pwsh` 命令不存在，`&&` 不可用，用 `;`） |
| Node | `node -v` → v24.20.0（全局可用） |
| npm | 只能用 `cmd /c "npm ..."`（`npm.ps1` 被执行策略挡住） |
| pnpm | `cmd /c "npx pnpm ..."` 或安装目录自带 pnpm；不要用 `pnpm.ps1` |
| git | **不可用**。版本管理用 `artifacts\snapshots\` 下的 zip 快照 |
| 执行策略 | 脚本不能直接运行；`.ps1` 需 `powershell -NoProfile -ExecutionPolicy Bypass -File` |
| 桌面端 | `D:\dsh\DeepSeek Harness.exe`，版本 **0.2.2-rc.3**（2026-11-14 实测 FileVersion；本文件旧版写 0.2.0-rc.2 已过时），Node 24.18.1 |
| 实验 Host | `artifacts\dsh-run` 已升到 **0.2.2-rc.3**（与桌面端同版本；0.2.2-rc.1 读不了桌面端写的 session，见 `notes\疑点与决定.md`） |
| 当前 GUI | 桌面端 Host 监听 `127.0.0.1:19387`（loopback），profile=`desktop` |
| npm registry | 可访问（`npm view @deepseek-ai/dsh version` → 0.2.2-rc.1） |
| adb | 已装且有 1 台授权设备（`394ec2b6`）→ M0 可真机验证 |
| 已解包源码 | `artifacts\src\`（11470 个文件，T-02 已完成）→ 读 dsh 源码从这里读 |
| `.ps1` 编码 | **必须 UTF-8 with BOM**，否则 PS5.1 中文乱码并报语法错；补 BOM 命令见 docs/07 §5 |

---

## 4. 标准动作

### 4.1 每个任务的开场（30 秒）

1. **读 `notes\现状快照.md` + 跑体检**（R10），确认哪些已完成、当前有没有残留进程：
   ```powershell
   Get-NetTCPConnection -LocalPort 3080 -State Listen -ErrorAction SilentlyContinue
   Get-Process node -ErrorAction SilentlyContinue
   Test-Path artifacts\dsh-run\node_modules\@deepseek-ai\dsh\lib\bin.js
   ```
2. **先读 `docs\00-一页纸.md`**（一页，讲清推荐组合与边界；不读它就容易跑偏）。
3. 打开 `docs/05-任务分解清单.md`，找到任务编号，读它的「前置 / 步骤 / 产物 / 验收」。
4. 读它引用的 docs 章节（通常 1–2 个锚点）。
5. 在 `notes\执行日志.md` 追加一行：`[开始] T-xx <时间>`。

### 4.2 每个任务的收尾（必做）

1. 运行任务里写的「验收命令」，把**真实输出**贴进 `notes\执行日志.md`。
2. 更新 `docs/05` 里该任务的 `状态`：`待开始` → `已完成` / `阻塞`。
3. 若产物是文件，确认绝对路径存在（`Test-Path`）再记。
4. 追加 `[结束] T-xx <结论一句话>`。

### 4.3 完成定义（DoD）

一个任务只有同时满足才算完成：

- [ ] 产物文件/目录存在，路径与任务写的一致；
- [ ] 任务的「验收命令」全部执行过，输出符合预期；
- [ ] 没有改动 R1 范围之外的文件；
- [ ] `notes\执行日志.md` 有开始与结束两条记录；
- [ ] `docs/05` 状态已更新。

---

## 5. 常用命令

```powershell
# 提取 DSH 源码到 artifacts\src（只读参考，M0 第一步）
node tools\extract-asar.js -Out artifacts\src

# 起一个能上手机的实验实例（自动取本机 LAN IP，打印带 token 的 URL）
powershell -NoProfile -ExecutionPolicy Bypass -File tools\start-web-lan.ps1
# 停掉
powershell -NoProfile -ExecutionPolicy Bypass -File tools\start-web-lan.ps1 -Stop

# PC 薄壳（咕叽DSH）启动：双击 shell\start-silent.cmd，或：
& "D:\ds手机端\shell\start-silent.cmd"

# 看谁占了端口
Get-NetTCPConnection -LocalPort 3080 -State Listen -ErrorAction SilentlyContinue

# 本机 LAN IP（发给手机用的那个）
Get-NetIPAddress -AddressFamily IPv4 | Where-Object { $_.IPAddress -notlike '127.*' -and $_.PrefixOrigin -ne 'WellKnown' } | Select-Object IPAddress,InterfaceAlias

# npm 一律走 cmd
cmd /c "npm view @deepseek-ai/dsh version"
```

> ⚠️ **0.2.2 起 `--host 0.0.0.0` 被 schema 彻底拒绝**（0.2.0 时代还能靠 patch 绕）。绑定地址只能给「本机某块网卡的具体 IP」；`--host` 给对了，手机用同一个 IP 访问就天然被信任围栏接受，不需要 `--trusted-host`。细节见 docs/01 §2.4。

---

## 6. 代码规范（M1/M2 开始适用）

- 语言：**TypeScript**；客户端 UI 用 **React 18**（与 DSH 现有客户端插件一致），不要引入 Vue/Svelte/新状态库。
- 新包命名沿用 DSH 习惯：`@dsh-mobile/<作用>`（例：`@dsh-mobile/client-ui-mobile`、`@dsh-mobile/pairing`）。
- 目录：源码在 `web-mobile\`（客户端插件）、`shell\`（PC 薄壳，**不是** `app-shell\`，那是废弃的）、`app\`（Capacitor 手机壳），构建产物落 `artifacts\dist\`。
- 每个新模块必须有一个 `README.md`，写清「它解决什么问题 / 导出什么 / 怎么本地跑」。
- 不写没有验证过跑通的示例到 docs 里当事实；示例必须标注「已验证」或「未验证」。

---

## 7. 严禁事项（再强调一次）

- ❌ 修改 `D:\dsh\**`（安装目录，改了下一次自动更新就没了，用户还会以为是你的 bug）
- ❌ 在文档里写「大概/应该是/我记得」的技术结论
- ❌ 用手机的「远程完全权限」当默认值（安全红线见 docs/06）
- ❌ 为了通过验收去改验收命令
- ❌ 并行做多个任务导致互相覆盖（同一目录同一时间只允许一个任务）
