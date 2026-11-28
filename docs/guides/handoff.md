# 开新对话时的交接词

> 用法：开一个**新的我**（同一模型的新会话），把下面 `---` 之间的整段贴进去。
> 目的：新会话上下文从 0 开始，靠仓库里的文档接上，不依赖任何历史对话。
>
> 本文件最后更新：2026-11-27 20:50（APK t62-10，本地模式全链路真机跑通）。

---

你是这个工作区的 lead agent。工作区：`D:\ds手机端`。目标：把 DSH 做成 Android App（**连接电脑** + **手机本地**两种模式，必须在同一个 APK 里）。

按顺序读这四份，读完再说话：
1. `docs\00-一页纸.md` —— 结论、五条不变事实、推荐组合（先读它）
2. `notes\现状快照.md` —— 已完成 / 磁盘产物 / 下一步
3. `AGENTS.md` —— 工作守则（R1–R11，尤其 R9/R10/R11）
4. `docs\05-任务分解清单.md` —— 任务总表与每节的「结果/偏差」

> 注意：`docs\00-一页纸.md` 末尾「需要你拍板 A（改造官方桌面端）/ B（我们的薄壳）」**已经定了 B**，`shell\` 早就做完；不用再问用户。

## 当前进度（2026-11-27 20:50）

**已经真机跑通的（不要再重做）**
- M0 全完；T-39 PC 薄壳在 `shell\`；T-30~T-33 Capacitor 壳/扫码/配对；T-43/T-75 下载链路。
- **T-62 内嵌 Host（已完成）**：APK 138 MB，内含裁剪 dsh 树（297 MB / 37741 条目，zip 后 ~96 MB）、Node 26.13.1（`jniLibs/libnodeexec.so`）、koffi android、Termux bash。
- **T-64 软围栏（已完成）**：`packages\android-sandbox`（TS，零依赖）——替换 `dsh-sandbox-local`，做命令围栏 + 给模型的环境提示。真机验证：`echo hi > /system/x` 被拒（exit 126，模型收到 `dshm-sandbox: denied: …` + 标准 marker + 升级提示），`echo hi > ok.txt` 正常。
- **本地模式排障（已完成，详见 `notes\T-65-本地模式登录修复.md`）**：TLS CA bundle、登录弹窗（原生 Dialog WebView）、flock（koffi）、三处 `link`→`rename`、返回键、冷启动白屏。
- **当前手机状态**：已登录（`deepseek-account-platform/default` 已落盘，重启不掉线）、能对话（「1+1」4 秒答 2）、命令有围栏、会话历史在。

**下一个要做（用户已拍板方案 B）**
- **T-69 模式切换按钮（本地 ↔ 电脑）**：详见 `docs\05` 的 T-69 小节。
  要点：点切换**立即**跳到目标模式；本地→电脑时本机 Host **在后台跑完当前一轮再自动停**（通知保留可见「等待本轮结束」）；电脑→本地不动电脑 Host。
  需要新插件 `@dsh-mobile/mode-control`：`GET /dshm/turn-state`、`POST /dshm/shutdown`，用 `X-Dshm-Control` 随机 token 保护（token 由 Java 生成、存 `files/control.token`）。
  未定：本轮卡住时的超时上限（建议 30 分钟，到点提示而非静默杀）。
- 之后：T-34 设备令牌（2.5 人日）→ T-35 Keystore → T-70 通知 → T-71 保活 → T-80/T-81/T-82。

**已暂缓（不要顺手做）**
- 终端（T-41 已取消，node-pty 无 Android 构建）
- Office 预览（`libreoffice-kit-wasm` 被裁，恢复 +145 MB，可选实验）
- 跨设备同步（T-63 可选，未排期）

## 必须知道的技术事实（都是实测）

1. **一个会话只能有一个 Host**；两个 Host 看到的是两套世界（会话/文件/登录态都不共享）。
2. 手机本地 Host 的环境：`HOME=files/home`、`DSH_HOME=files/home/.dsh`、`SHELL=/system/bin/sh`、`PATH=files/bin:/system/bin:…`、`OPENSSL_CONF=/dev/null`、`SSL_CERT_FILE=files/certs/ca-bundle.pem`。
3. **Termux 版 Node 的坑**：OpenSSL 默认配置/CA 指向 Termux 前缀（App 读不到）→ 所有 HTTPS 挂；必须用上面两个环境变量。
4. **Android 拒绝硬链接**：`link(2)` 在 app 私有目录返回 EACCES（`rename` 正常）；dsh 的 session 写入有**三处** link，已全部 patch（`index.js publishCurrentExclusive`、`worker.cjs publishCurrentExclusive`、`index.js materializePosix`）。
5. **flock**：`node-addon-system/lib/flock.js` 只支持 linux/darwin，已加 android 分支用 koffi 调 bionic `flock`。
6. **登录**：dsh 用 `window.open('about:blank')` + `popup.location.replace(authorizeUrl)`；WebView 不支持多窗口 → 必须用「假弹窗 + 原生 Dialog WebView」，且**主页面不能导航走**（否则登录轮询断、凭据不落盘）。
7. **沙箱**：Android 没有 bwrap/Landlock；用 `packages\android-sandbox` 做检查式围栏（`DSH_PERMISSION_MODE` 不再需要设）。
8. **bash**：dsh 硬编码 `spawn("bash")`；Termux bash 放 `jniLibs/libbashexec.so`，运行时在 `files/bin/bash` 建软链接（重装后必须重建，代码已处理）。
9. **改 dsh 树必须 bump `TREE_VERSION`**（`LocalHost.java`），否则 App 不会重新解压。
10. **改 `app\www` 必须手动 copy 到 `app\android\app\src\main\assets\public\`**（gradle 不会同步）。

## 构建/验证命令（都验证过）

```powershell
# 1) 改 dsh 树后：重打 zip（~3 分钟）
node tools\t62-pack-zip.mjs app\android\app\src\main\assets\dsh-tree.zip artifacts\stage
# 2) 改 app\www 后：同步 + 语法检查
node tools\check-www-syntax.mjs
Copy-Item app\www\index.html app\android\app\src\main\assets\public\index.html -Force
Copy-Item app\www\limits.html app\android\app\src\main\assets\public\limits.html -Force
# 3) 构建（换过 assets 一定要 clean，否则 APK 会涨到 233 MB）
cd app\android; D:\AndroidTools\gradle-8.7\bin\gradle.bat --no-daemon clean assembleDebug
# 4) 安装
adb install -r app\android\app\build\outputs\apk\debug\app-debug.apk
```

插件构建（`packages\android-sandbox` 这类 TS 包）：
```powershell
& web-mobile\node_modules\.bin\tsc.cmd -p packages\android-sandbox\tsconfig.json
# 产物 lib/ 要复制进 artifacts\stage\home\.dsh\profiles\mobile\node_modules\@dsh-mobile\android-sandbox\
```

真机驱动（CDP）：
```powershell
$p=(adb shell pidof com.deepseek.dshmobile).Trim()
adb forward --remove tcp:9223 2>$null; adb forward tcp:9223 "localabstract:webview_devtools_remote_$p"
node artifacts\t62\phone-t62-ui.mjs        # 点「本机模式」→ 起 Host → 落地
node artifacts\t62\phone-eval.mjs "<js>"   # 在页面里求值
node artifacts\apk\phone-cdp-send.mjs "文本" # 发消息
node artifacts\t62\phone-eval-target.mjs <url子串> "<js>"  # 登录对话框里求值
```

看 App 内部文件：`adb shell run-as com.deepseek.dshmobile ls files/home/.dsh`（**不要**用 `sh -c` 套引号，会踩 PS 转义）。

## 环境状态（2026-11-27 20:50）

- 手机：`394ec2b6`（24129PN74C / Android 17），已装 APK（t62-10，138 MB），**已登录**，本地 Host 可能正在跑。
- 电脑：PC 主 Host 未启动（要连电脑模式就先跑 `powershell -NoProfile -ExecutionPolicy Bypass -File tools\start-web-lan.ps1`）。
- 桌面端：`D:\dsh\DeepSeek Harness.exe`（0.2.2-rc.3，不动它）。
- 已解包源码：`artifacts\src\`（0.2.0-rc.2，读事实用）；打包树：`artifacts\stage\dsh`（0.2.2-rc.3）。

## 已知坑（都踩过，按这个避）

- PowerShell 5.1：**含中文的文件不要用 `Get-Content|Set-Content` 改**（会写坏），用编辑工具。
- `tar` / 7-Zip 在 3.7 万文件目录会卡死 → 用 `tools\t62-pack-zip.mjs`。
- `Start-Process` 在这台机器上报「已添加了具有相同键的项」（NO_PROXY/no_proxy 重复）→ 用后台作业直接跑 `node`。
- `dsh --profile mobile web` 不成立；自定义 profile 是 `dsh mobile …`。
- 改行名的 patch 会被加载器拒绝（`expected … got …`）→ 只能 disable + insert。
- `gradle` 不要用 wrapper（8.2.1 发行包没下完），用 `D:\AndroidTools\gradle-8.7\bin\gradle.bat`。

## 工作方式

- 你自己做：架构决策、排障、写文档、验收判定；
- 交给执行 agent：装依赖、跑脚本、截图、收集日志、按清单改小文件；
- 给执行 agent 的提示词必须带：任务号 + 验收命令 + 「做完停」+「不确定就停下来汇报」；
- 同一目录同一时间只允许一个 agent 写（R10）；
- 每次给用户结论都要带证据（命令输出 / 截图路径 / 文件行号），不许写「大概」「应该」。

---
