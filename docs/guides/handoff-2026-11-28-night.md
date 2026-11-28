# 2026-11-28 凌晨 · 新对话交接（整段贴给新会话）

> **⚠️ 本文已被本轮（11-27 23:54 → 11-28 01:20）执行过。最新状态见文末「执行结果」，先读那一节再决定做什么。**
> 一句话现状：第 1~6 项全部做完（代码 + 打包），第 7~9 项（M3/M6/M1）只做了 T-45/T-72/T-74，
> **没有一项经过真机验证**。入口：`notes\明早测试清单.md`。

> 用途：当前会话上下文接近上限，迁移到新对话继续「通宵写代码、明早真机测试」。
> 本文件自包含：新会话从 0 上下文也能接上。

---

你是这个工作区的 lead agent。工作区：`D:\ds手机端`。目标：把 DSH 做成 Android App（**连接电脑** + **手机本地**两种模式，同一个 APK）。

## 先按顺序读这四份（读完再说话）

1. `docs\00-一页纸.md` —— 结论与推荐组合（方案 B 薄壳，已定）
2. `notes\现状快照.md` —— 已完成 / 磁盘产物 / 下一步
3. `AGENTS.md` —— 工作守则 R1–R11（尤其 R9/R10/R11）
4. `docs\05-任务分解清单.md` —— 任务总表与结果

## 当前时间与目标（2026-11-27 23:40 交接）

用户要求：**今晚通宵把剩余任务尽量全部写好代码**（手机已拔，不做真机测试），明早统一安装验证。
用户新要求：**Office 预览要做**（已记为 T-76：恢复 `libreoffice-kit-wasm`，APK 预计 +145MB）。

**不要因为「做不完」而停下来**；除非上下文用完、钱用完、或任务全部完成，否则持续工作。上下文接近 50% 时，**更新本文件并请用户开新对话**。

## 已完成 / 已验证（不要重做）

| 任务 | 状态 | 说明 |
|---|---|---|
| T-01~T-09、T-10~T-14、T-18、T-21、T-30~T-33、T-39、T-43/T-75 下载链路、T-53、T-60~T-62、T-64~T-68 | ✅ | 见 `notes\现状快照.md` |
| T-69 模式切换 | ✅ 真机 | `packages\mode-control` + Host 页小胶囊；切电脑先探活；Host 等本轮跑完再停；20 分钟提示 |
| T-34 device-auth | ✅ Host 侧 | `packages\device-auth`；配对码/设备令牌/吊销/限速；7 条单测 + curl |
| T-35 设备令牌接入 | ✅ 真机 | Keystore AES-GCM、扫码 `/pair`、Host 重启免扫、吊销 401 |
| T-38 明文开关 | ✅ 真机 release | `ConnectionPolicy`；release 拒绝 http；loopback/debug 例外 |
| T-70 通知 | **进行中** | 完成/审批通知 + 点击回 App 已真机验证；**会话精确跳转代码已写、javac 通过，但 APK 未重打、未真机验证** |

## 当前磁盘真实状态（关键）

- **手机已拔**（可能 adb 还显示 device，但不要再依赖真机）。
- 手机上已装 APK：`144,811,239 bytes`（2026-11-27 23:16，`TREE_VERSION=t70-1`），包含通知轮询与前台日志，**不包含**刚写的「通知点击跳会话」。
- 源码 `MainActivity.java` 已加 `pendingSession/scheduleSessionJump`，`gradle compileDebugJavaWithJavac` **BUILD SUCCESSFUL**，但**尚未 assembleDebug、未安装**。
- 夜间备份：`artifacts\backups\night-20261127-2333\`（约 785MB，含 www/java/packages/docs/notes/tools/shell、dsh-tree.zip、当时的 APK）。
- `TREE_VERSION = t70-1`；dsh-tree.zip 100,569,824 bytes；APK 138 MB 量级。

## 今晚要做（按顺序，每步先备份）

1. **T-70 收尾**
   - 已写：通知 Intent 带 `dshm_session`，MainActivity 在侧边栏找 `[role=treeitem][data-row-key="session:<id>"]` 并点击（失败重试 4 次）。
   - 待做：`assembleDebug` 确认整体编译；补 `agent/error` 通知的说明；息屏（Doze）测试脚本/清单。
2. **T-71 前台服务保活**
   - 目标：锁屏/Doze 30 分钟不断连、10 秒内自愈。
   - 建议：`ConnectivityManager` 网络回调 → 网络恢复时用上次 token URL reload；加「忽略电池优化」入口（`ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS`）；检查 FGS `dataSync` 6 小时限制。
3. **T-80 安全收尾（能改的改，不能改的写文档）**
   - 当前 6/10 通过，见 `notes\T-80-安全自查.md`。
   - S8：危险工具给用户可见风险提示（并 T-44）。
   - S5 默认只读：**等用户拍板，不要擅自改**。
   - S4 全站吊销：需要 dsh 连接层中间件，只做只读 spike，不硬改 dsh 树。
   - S10：release keystore 明早用户在场再生成。
4. **T-82 签名分发**
   - `versionCode/versionName` 规则、签名脚本（keystore 路径参数化、私钥不入库）、内部下载页；**今晚不生成私钥**。
5. **T-75 分享到微信**
   - FileProvider + `ACTION_SEND`；下载完成后的分享入口。
6. **T-76 Office 预览（今晚新增，必须做）**
   - 背景：T-62 裁剪时删了 `libreoffice-kit-wasm`（+145MB），`notes\T-62-内嵌Host.md` / `docs\05` T-62 有记录。
   - 先查：`artifacts\dsh-run`、`artifacts\src`、npm 是否能拿到完整包；确认 dsh 的 Office 预览插件名与路由（`dsh-tool-office` 或类似）。
   - 做：恢复包 → 重新裁剪/打包（`tools\t62-prune-tree.mjs` 与 `tools\t62-pack-zip.mjs`）→ bump `TREE_VERSION` → 构建 → 记录体积代价。
   - 若上游包拿不到，写清阻塞点，不要假装做完。
7. **M3**：T-40 会话管理、T-42 文件浏览、T-43 收尾、T-44 审批中心、T-45 诊断页、T-46 手工验收。
8. **M6**：T-72 语音、T-73 相机/上传、T-74 系统分享进入、T-54 电量发热（并 T-81）。
9. **M1**：T-15 对话流、T-16 输入区、T-17 工具卡片、T-22 三设备自测（先改验收口径）。
10. **文档**：T-36/T-37 TLS；每完成一块更新 `docs\05` 状态 + `notes\执行日志.md`。

## 明早交付（放桌面/工作区可见）

- 最新 `app\android\app\build\outputs\apk\debug\app-debug.apk`
- 一页 `notes\明早测试清单.md`：安装 → 冷启动 → 登录 → 本机模式 → 电脑模式 → 通知 → 保活 → Office 预览
- 本轮改动记录 + 回滚点（备份路径）

## 关键事实（今晚新踩的坑）

1. **重装 APK 会丢本地模型登录**：`.credentials.yaml` 只剩 browser-session。
   - 恢复：`adb exec-out run-as com.deepseek.dshmobile cat files/home/.dsh/.credentials.yaml > backup`，装完 `adb push` 到 `/data/local/tmp/`，再 `run-as cp` 回去；备份用完删。
2. **登录路径**（用户已保存账号）：侧边栏 → 左下「更多」→「登录」→ 点账号旁黑色「登录」。用 CDP 点击即可，不需要用户输密码。
3. **CDP 转发每次重装都要重做**：`adb forward tcp:9223 "localabstract:webview_devtools_remote_<pid>"`。
4. **发送脚本会等约 10 秒**：测后台通知要先起「3 秒后按 Home」的后台作业，等脚本返回再按 Home 就晚了。
5. **LAN curl 要走 `--noproxy '*'`**（本机 HTTP_PROXY=127.0.0.1:7897 会 502）。
6. **release 测试**：`assembleRelease` 后用 `~/.android/debug.keystore` 临时签名可覆盖安装；测完重装 debug；签名件不要留仓库。
7. **日志脱敏**：`LocalHost.start()` 首行、Capacitor `connect` 日志都曾泄漏 token，已修；`loggingBehavior=none`、`allowMixedContent=false`。
8. `tools\start-web-lan.ps1` 用真实 `C:\Users\121\.dsh\profiles\web-lan`（link 到工作区 packages），**不要改用户 `.dsh`**；PC Host 设备数据用 `DSHM_DEVICES_FILE` 指到工作区。
9. 中文文件不要用 shell 文本替换；`.ps1` 要 UTF-8 BOM。

## 工作方式

- 一次只做一块，做完更新 `notes\执行日志.md`（[开始]/[结束]）与 `docs\05` 状态。
- 每块改动前：`robocopy` 备份到 `artifacts\backups\night-<时间>\`。
- PC 侧验证：TS 编译、node 单测、curl、Gradle 编译/打包；真机验证一律标「未真机验证」，明早统一。
- 不启动长期驻留服务；收尾验端口。
- 不碰 `D:\dsh\`、`C:\Users\121\.dsh\`（`web-lan` 是 link，改工作区即生效）。

---

当前会话上下文即将用尽；新会话请从「今晚要做」第 1 项继续，不要重做已验证项。

---

## 执行结果（2026-11-28 01:20 收尾 · 本条由执行者追加）

### 做完了（代码 + 打包，**全部未真机**）

| 项 | 结果 | 记录 |
|---|---|---|
| 1 T-70 收尾 | 跳转代码并入打包；错误通知说明 + Doze 清单 | `notes\T-70-本地通知.md` §6 |
| 2 T-71 保活 | wake lock 常驻 + 网络回调自愈 + 忽略电池优化入口 | `notes\T-71-前台保活.md` |
| 3 T-80 S8 | 审批通知按关键词判风险（「等待审批 · 高风险操作」） | `notes\T-80-安全自查.md` |
| 4 T-82 签名 | version.properties + keystore.properties + `tools\release.ps1` + 下载页；**未生成私钥** | `notes\T-82-签名与分发.md` |
| 5 T-75 分享出 | 下载完成通知带「分享」→ 系统面板 | `notes\T-75-系统分享.md` |
| 6 T-76 Office | wasm 回树 + 重打 zip + `TREE_VERSION=t76-1` | `notes\T-76-Office预览.md` |
| 7 部分 M3/M6 | T-45 诊断页、T-72 语音、T-74 系统分享进入；T-73 决定「先测再改」 | 各自 notes |
| 10 文档 | T-36/T-37 TLS 指南 + `tools\gen-dev-cert.ps1`；T-81/T-54 `tools\soak-test.ps1` | `docs\guides\tls.md` 等 |

### 关键数字

- APK：**198,398,582 B（189.2 MB）**，sha256 `AC09D878D9DBC3BA7D4DEA7BE673FF3FD800429A9192581E2573B8A61CB6B01E`
- `dsh-tree.zip`：100,569,824 → **154,138,840 B**（+53.6 MB，WASM 引擎）
- 三轮构建全绿；最终 APK 内 `assets/dsh-tree.zip` 已核对一致

### 没做（下一轮从这里开始）

1. **全部真机验证**（最高优先）：按 `notes\明早测试清单.md` 走一遍，把结果写回各自 notes 与 `docs\05`。
2. T-40 会话管理页、T-42 文件浏览、T-44 审批中心（需 Host 侧审批 API 暴露给原生，`packages\mode-control` 加路由）、T-46 手工验收。
3. T-73 相机上传（先测 Capacitor 既有实现）、T-22 三设备自测（先改验收口径）。
4. T-15/T-16/T-17 M1 对话流/输入区/工具卡片（大块 UI，需真机联调）。
5. S4 全站吊销（需 `dsh-client-connection` 中间件，只做只读 spike）、S5 默认只读（**等用户拍板**）、S10 生成 release keystore（明早用户在场）。

### 环境与方法

- 构建用 `D:\AndroidTools\gradle-8.7\bin\gradle`（wrapper 指向 8.2.1 会去下载 200 MB，别用 `gradlew.bat`）。
- 收尾已验：3080 无 Listen、node 0 个、adb 无设备、gradle daemon 已停。
- 备份：`artifacts\backups\night-20261128-0020\`、`night-20261128-0120\`（改后快照，含 java/www/tools/notes/docs）。
