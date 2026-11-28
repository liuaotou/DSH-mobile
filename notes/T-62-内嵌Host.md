# T-62 · 内嵌 Host（把 Node + dsh 树 + koffi + shim 搬进 APK）

- 开始：2026-11-15 09:56
- 目标：APK 自己拉起 Host（手机本地模式不再依赖 Termux），同一 APK 里同时支持「连电脑」与「本机」两种模式。
- 用户已接受：APK 400–500MB；Android 无命令沙箱（命令走 dsh-bash-local，不隔离；文件写入仍走 dsh-fs-sandbox + 审批）。

## 1. 结论（截至 2026-11-15 10:15 的已验证部分）

| 环节 | 结果 | 证据 |
|---|---|---|
| dsh 树裁剪 | ✅ 1128.8 MB / 94764 文件 → **297.3 MB / 37730 条目** | `tools\t62-prune-tree.mjs` 输出 `removedMB 832.6`；`Get-ChildItem -Recurse` 实测 |
| 裁剪后能在 PC 起 Host | ✅ 303 + Set-Cookie + 页面 200 | `artifacts\stage\boot-test.log`；`Get-NetTCPConnection 3199` |
| 随包 profile 能加载移动插件 | ✅ `__DSH_BOOT__.entries` 含 `@dsh-mobile/client-ui-mobile`；插件合并包 `/plugins/??…` 200 且含 `[dsh-mobile]` | 见 §4 |
| **最终树（含 koffi+shim）在 PC 复验** | ✅ `node --expose-internals … bin.js mobile --host 127.0.0.1 --port 3197`：无 token 401、带 token 页面 200（41362 B）、`mobileInBoot=True`、插件包 200（2056615 B）且含 `[dsh-mobile]`；`import('koffi')` → `3.1.1`；停后 3197 无监听 | 2026-11-27 15:30 |
| koffi android_arm64 | ✅ 从 Termux 取回 1.13 MB（Node-API 8，跨 node 小版本可用） | `artifacts\m5\koffi-android-arm64.node` |
| bash 运行时 | ✅ Termux bash 847 KB + readline/iconv/ncursesw 共 1.74 MB（dsh 硬编码 `spawn("bash")`） | `artifacts\m5\t62-bash`、`t62-lib*.so` |
| APK 打包 | ⏳ gradle 进行中 | — |

## 2. 裁剪规则（可复现：`tools/t62-prune-tree.mjs`）

删掉（都是运行时用不到或只对别的平台有用的）：

1. 整包：`@deepseek-ai/libreoffice-kit-win32-x64`（189.7 MB）、`@deepseek-ai/libreoffice-kit-wasm`（145.3 MB，含 121.9 MB `dsoffice.wasm`）。
   两者都是 `libreoffice-kit` 的 `optionalDependencies`，只在做 Office 转换时按平台动态加载；手机上 Office 能力本来就不打算开（与 T-51/T-53 的能力限制一致）。
2. 扩展名：`.ts .cts .mts`（含 `.d.ts`，309.5 MB）、`.map`（101.1 MB）、`.md`（16.1 MB）、`.exe .dll .pdb`（248.1 MB，全是 Windows 原生二进制）。

**不删 `src/` 目录**——这是第一版的坑：`koffi` 的入口 `index.js` 就是 `export … from "./src/koffi/index.js"`，按目录删 src 会让 `import('koffi')` 直接 `ERR_MODULE_NOT_FOUND`（实测，见 §5）。按扩展名删 `.ts` 才安全。

裁剪后：`297.3 MB / 37730 条目`（含目录），zip 后 **95.9 MB**。

## 3. 打包与运行结构

```
app/android/app/src/main/
├── jniLibs/arm64-v8a/
│   ├── libnodeexec.so      # Node 26.13.1（T-60：nativeLibraryDir 可执行，绕开 W^X）
│   └── libbashexec.so      # Termux bash（T-62 新增，847 KB）
├── assets/
│   ├── runtime/lib/*.so    # Node 的依赖库 + bash 的 3 个库（共 13 个）
│   └── dsh-tree.zip        # 95.9 MB：dsh/（裁剪树）+ home/.dsh/profiles/mobile/
```

`LocalHost.java`：
1. `LocalRuntime.extractLibs()` 解压 `.so`；
2. `ensureExtracted()` 解压 `dsh-tree.zip` 到 `filesDir`（版本标记 `files/.tree-version`，值 `t62-1`，改包内容就改它）；
3. `ensureBash()` 在 `files/bin/bash` 建软链接指向 `nativeLibraryDir/libbashexec.so`（软链接本身在私有目录，但 execve 跟随到 nativeLibraryDir 的真实 inode，才能执行）；
4. 选端口 3080–3199（`ServerSocket` 试绑），起：
   ```
   libnodeexec.so --expose-internals filesDir/dsh/node_modules/@deepseek-ai/dsh/lib/bin.js mobile --no-open --host 127.0.0.1 --port <空闲>
   ```
   环境：`HOME/DSH_HOME=filesDir/home(.dsh)`、`TMPDIR=filesDir/tmp`、`LD_LIBRARY_PATH=filesDir/runtime/lib`、`PATH=filesDir/bin:/system/bin:…`、`SHELL=/system/bin/sh`；cwd=`filesDir/work`。
5. 从 stdout 抓 `http://127.0.0.1:<port>/?token=…`（超时 120 s），交给 WebView。

`LocalHostService.java`：前台服务（`dataSync` 类型）托管 host 进程，`START_STICKY`，进程意外退出时最多重启 3 次。
`DshmPlugin` 新增 `localHostStart/localHostStop/localHostStatus`；连接页新增「本机模式」按钮 + 进度/停止。

## 4. profile 为什么能离线加载（PC 上已验证）

`app/www` 用的 profile 不是 `~/.dsh/profiles/web`，而是随包发布的 `home/.dsh/profiles/mobile/`：

```
package.json      → dsh.profile.bundles = ["@deepseek-ai/dsh-base", "@deepseek-ai/dsh-web-app"]
cordis.patch.yml  → - insert: [{ id: mobile-ui, name: '@dsh-mobile/client-ui-mobile' }]
node_modules/@dsh-mobile/client-ui-mobile/{package.json,dist/client.js,lib/index.js}   ← 真实目录，不是 pnpm link
```

PC 验证（`DSH_HOME=artifacts\stage\home-test2`，`node … bin.js mobile --no-open --host 127.0.0.1 --port 3198`）：
- 带 token → `303` + `Set-Cookie: … Max-Age=2592000; HttpOnly; SameSite=Strict`；
- 页面 `200`（41362 B），`__DSH_BOOT__.entries` 里有 `{"id":"@dsh-mobile/client-ui-mobile", …}`；
- 合并插件包 `/plugins/??…@dsh-mobile/client-ui-mobile/client.js&rev=…` → `200 text/javascript`，内容含 `[dsh-mobile]`。

→ 结论：**profile 不需要 pnpm 装依赖**，把插件包按真实目录放进 profile 的 `node_modules` 即可离线加载。

注意：`dsh <name>` 等价于 `dsh --profile <name>`，所以启动命令是 `… bin.js mobile --no-open …`（不是 `--profile mobile web`；后者会被 CLI 判成多余参数，实测 `error: too many arguments … got 1: web`）。

## 5. 踩过的坑（都实测过）

1. **按目录删 `src/` 会打断 koffi**：`koffi/index.js` → `./src/koffi/index.js`；删掉后 `import('koffi')` = `ERR_MODULE_NOT_FOUND`。改成只按扩展名删 `.ts`。
2. **`Start-Process` 在这台机器上起不来**：环境里同时有 `NO_PROXY/no_proxy`、`HTTPS_PROXY/https_proxy`，PS5.1 构造环境字典报「已添加了具有相同键的项」。改用工具的后台作业直接跑 `node`。
3. **Windows 自带 `tar.exe` / 7-Zip 在这个 9 万文件目录会卡死**：实测 `tar -czf` 8 分钟只写 8.8 MB（进程 CPU 6 s，纯阻塞），7z 同样。改成自己写的 Node zip 打包器 `tools/t62-pack-zip.mjs`（`zlib.deflateRawSync`，3 分钟打完 100 MB）。
4. **`--profile mobile web` 不成立**：`dsh` 的 `--profile` 是全局 profile 选择，`web` 只是内置 profile 名的缩写；自定义 profile 直接 `dsh mobile …`。
5. Android 13+ 起前台服务要 `FOREGROUND_SERVICE_DATA_SYNC` 权限声明 + `foregroundServiceType="dataSync"`，否则 `startForeground` 抛异常。
6. minSdk 22：`java.nio.file.Files`、`getSystemService(Class)`、`destroyForcibly` 都是 API 26+，已改成 `FileInputStream/FileOutputStream`、`(NotificationManager) getSystemService(NOTIFICATION_SERVICE)`、`try { destroyForcibly } catch`。
7. **`gradle assembleDebug` 不会把 `app\www` 同步进 APK**：Capacitor 的 copy 是 `cap sync/copy` 干的，gradle 只打包 `app\android\app\src\main\assets\public`。这次改了连接页（本机模式按钮）没同步，第一次出包里还是老页面（`assets/public/index.html` 7103 B / 11-14）。构建前必须：   ```powershell
   Copy-Item app\www\index.html app\android\app\src\main\assets\public\index.html -Force
   ```
   （或 `cmd /c "cd app && npx cap copy android"`）。核对办法：从 APK 里读 `assets/public/index.html`，应含 `localHostStart`。

8. **shim 必须配 `--expose-internals`**：只装 shim、不带参数启动，会 `Cannot find module 'internal/modules/esm/loader'`（Require stack 指向 shim）。这是 2026-11-27 复验时又一次实测到的（`node bin.js mobile …` 不带参数 → 启动失败；加 `--expose-internals` → 401/200/插件全对）。

## 5.1 出包命令（已验证）
```powershell
# 1) 同步 web 资源（见坑 7）
Copy-Item app\www\index.html app\android\app\src\main\assets\public\index.html -Force
# 2) 打包（gradle wrapper 的 8.2.1 发行包没下载完，用本机 gradle 8.7）
cd app\android
D:\AndroidTools\gradle-8.7\bin\gradle.bat --no-daemon assembleDebug
# 产物：app\android\app\build\outputs\apk\debug\app-debug.apk（138 MB）
```

## 6. 真机验收结果（2026-11-27 17:16–17:43，设备 394ec2b6 / 24129PN74C / Android 17）

**结论：T-62 通过。** 同一 APK 里两种模式都真机跑通了。

| # | 步骤 | 结果 | 证据 |
|---|---|---|---|
| 1 | `adb install -r` 138 MB | Success（约 40 s） | `lastUpdateTime=2026-11-27 17:16:54` |
| 2 | 连接页出现「本机模式（不连电脑，Host 跑在手机上）」 | ✅ | `artifacts\t62\03-connect-page.png` |
| 3 | 点「本机模式」→ 首启解压 | ✅ 第一次约 23 s（37730 条目 / 297 MB，zip 在 APK 里是 store 的）；`extract` 日志可见 | `DshmLocal: extract …` logcat |
| 4 | Host 起来 | ✅ `started node pid=10489 port=3080`；`host up` | logcat |
| 5 | 落地页面 | ✅ `title=DeepSeek Harness`、`url=http://127.0.0.1:3080/`、`mobileInBoot=true`、`tabbar=true`、4 tab（对话/会话/新建/刷新） | `artifacts\t62\01-local-host-landed.png`、`05-local-mode-landed.png` |
| 6 | bash 探针 | ✅ `{"exit":0,"output":"dshm-bash-ok\naarch64","bash":"…/files/bin/bash"}` | `artifacts\t62\run3.log` |
| 7 | 连接页显示运行态 | ✅「本机 Host 运行中：127.0.0.1:3080」+ 进入/停止 | `artifacts\t62\06-local-status.png` |
| 8 | 崩溃重启 | ✅ `kill -9 16489` → 4 s 内 `host process died` → 新 `pid=16902`（同端口 3080，新 token） | logcat 17:27:44 |
| 9 | 停止 | ✅ 状态回 `IDLE`、node 进程没了、`/proc/net/tcp` 无 `:0C08` LISTEN | `artifacts\t62\phone-t62-stop.mjs` 输出 |
| 10 | 同一 APK 的连接模式 | ✅ 连电脑 Host `http://10.230.58.72:3080/` → 落地、tabbar、`__DSH_MOBILE__` | `artifacts\t62\02-connection-mode.png`；`artifacts\m5\phone-local-mode.mjs` 输出 |
| 11 | 后台杀不掉 Host | ✅ App 进后台后 `am kill` 无效（前台服务把进程 oom_adj 抬到不可杀），node 保持 27309 | 17:42 logcat |

真机踩到并修掉的 4 个问题：
1. **缺 `WAKE_LOCK` 权限** → `SecurityException` 让 Host 起不来（已加权限，且拿不到也继续启动不再致命）。
2. **重装后 bash 软链接悬空**：nativeLibraryDir 路径每次安装都变，旧链接 `exists()` 为 false 导致没删 → `symlink` EEXIST；改成无条件 `link.delete()` 再建。
3. **崩溃重启起不来**：`start()` 看到 `phase==RUNNING` 直接返回旧 URL，进程永远不重建；重启前先 `stop()` 清状态（实测新旧 pid 16489→16902）。
4. **点「停止」后状态变 `ERROR: InterruptedException`**：`worker.interrupt()` 打断守护循环的 sleep 被当成失败；单独 catch `InterruptedException` 正常返回。
5. **连接页内联脚本语法错误**：我改 HTML 时一行被折断成 `params.get('dshm_url')    if (incoming) {`，整段脚本不执行 → 按钮完全没反应（页面能显示，极易漏）。已加 `tools/check-www-syntax.mjs` 在构建前检查。
6. **连不上旧电脑 IP 时用户被扔在 WebView 错误页**：加了 `chrome-error://` 看门狗 → 回连接页并提示「连不上上次那台电脑…」（`?neterr=1`）。实测 10.211.105.190 超时后自动回到连接页。

## 7. 还没验的（下一步）

- 装 APK → 连接页点「本机模式」→ 首启解压 → host 起来 → 页面落地、底栏可见；
- bash 软链接是否真能 exec（如果 SELinux 拦，退路是把 `dsh-bash-local` 里的 `"bash"` 改成绝对路径）；
- 手机上的 profile/凭据：`DSH_HOME` 是全新的，需要用户登录一次（不打进包里，R5）；
- 端口冲突、崩溃重启的真实表现；T-54 电量。

## 7. 状态机与生命周期（理论，真机按这个验）

```
IDLE ──(用户点「本机模式」/localHostStart)──► EXTRACTING ──► STARTING ──► RUNNING
  ▲                                              │              │           │
  │                                              └── 失败 ──► ERROR ◄───────┘(超时/进程退出)
  └────────────(localHostStop / onTimeout / 连续崩溃 3 次)──────────────────┘
```

| 阶段 | 谁在动 | UI 表现 |
|---|---|---|
| EXTRACTING | `LocalHost.ensureExtracted()`：`ZipInputStream` 解 37730 条目 / 297 MB；marker `files/.tree-version` 只在**全部完成后**写 | 「首次启动：正在解压运行时（约 1 分钟，只需一次）」 |
| STARTING | 选端口 3080–3199 → 起 node → 读 stdout 抓 token URL（120 s 超时） | 「正在启动 Host…」 |
| RUNNING | `LocalHostService` 每 4 s 看 `died()`；退出则重启（≤3 次，计数只在用户主动启动时清零） | 「本机 Host 运行中 127.0.0.1:xxxx」+ 进入/停止 |
| ERROR | 失败原因写 `error`，进入 `localHostStatus` | 红字失败原因 + 可重试 |

其它细节：
- 前台服务 `START_STICKY` + `stopWithTask=false`：App 划掉任务，Host 还活着（手机连它不断）。
- 起服务/解压期间持 `PARTIAL_WAKE_LOCK`（10 分钟上限），防止屏幕黑了 CPU 睡死拖慢首启。
- 写 `files/host.pid`；下次启动先用 `/proc/<pid>/cmdline` 确认是不是我们自己的 node，再 `kill -9`，避免 App 进程被杀后留下孤儿 Host 占着 3080。
- token 在 logcat 里打码（`token=<redacted>`），R5。

## 8. 失败模式与退路（真机遇到就按这张表走）

| 现象（logcat tag） | 原因 | 退路 |
|---|---|---|
| `Cannot run program .../bin/bash: error=13, Permission denied` 或 `ENOENT` | SELinux 不允许经软链接跨域执行（W^X 的另一面） | A：把 `dsh-bash-local/lib/index.js` 里的 `"bash"` 改成 `nativeLibraryDir/libbashexec.so` 的绝对路径；B：改成 `"/system/bin/sh"`（丢失 bash 语义，最后手段） |
| `dlopen failed: library "libc++_shared.so" not found` | `LD_LIBRARY_PATH` 没传到子进程，或 koffi 走的是 `@koromix/...` 分支 | 确认 `pb.environment()` 生效；koffi 也可以直接 `require` 绝对路径 `koffi/build/koffi/android_arm64/koffi.node` |
| `Host 没有在 120 秒内打印出 token URL` | node 没起来 / dsh 启动抛错 | 看 `DshmLocal: host>` 尾巴（错误原因在 `error` 字段里，UI 会显示） |
| 端口全占（3080–3199） | 别的 App 占了，或上次孤儿没清 | 已自动跳过；极端情况报 `端口 3080-3199 都被占了` |
| 前台服务被系统停（`foreground service timeout`） | Android 15+ 对 dataSync 的 6 小时/24 小时限制 | `onTimeout()` 主动停 Host 并提示；回 App 点「本机模式」重启 |
| 解压到一半 App 被杀 | marker 未写 → 下次重解压 | 幂等覆盖，不会半残启动 |
| 起来后手机发消息报 401 | 缓存的 cookie 属于旧 Host 进程 | `Dshm.connect` 带 token 时会先清 cookie；冷启动不清（cookie 30 天有效） |

## 9. 体积与资源（实测 + 估算）

| 项 | 值 | 依据 |
|---|---|---|
| APK | **138 MB** | `app-debug.apk` 2026-11-27 15:17 |
| 其中 | node 51.0 MB + `dsh-tree.zip` 95.9 MB + 库（压缩后） | `unzip -l` 核对 |
| 安装后占用 | ≈ 138 MB（/data/app）+ 297 MB（首启解压）+ 会话文件 | — |
| 首启解压 | 37730 条目 / 297 MB，估 30–90 s（UFS，带 wake lock） | 待真机实测 |
| 运行内存 | 估 150–300 MB（node + dsh 树）；T-54/T-81 要测 | 未测 |

## 10. 与 Termux 版的关系
- 两套 **DSH_HOME 不同**：Termux 是 `~/.dsh`，App 是 `filesDir/home/.dsh` → 会话/凭据互不可见（也不同步，符合 docs/00 的「两套世界」）。
- 端口会抢：Termux 的 Host 若占着 3080，App 的 `pickPort()` 会跳到 3081；**不要同时用两套**（一个会话只能有一个 Host）。
- Termux 版保留作调试通道（有 shell，能看 `~/host.log`）；产品形态用 APK。

## 12. 沙箱：真机上「命令根本跑不了」的坑（2026-11-27 18:00 补）

T-62 验收时只验证了「Host 起来 + 页面落地」，没验证「agent 真能跑命令」。回头读源码发现一个必须修的问题：

1. `dsh-sandbox-local` 的 `PLATFORM_CHAINS = { linux: [...], darwin: [...], win32: [...] }`，**没有 `android`**；
   `chainVerdict()` 查不到 → 返回 `"unavailable"` → `selectRunner()` 抛 `SandboxUnavailableError`。
   即：默认 `workspace-write` 下，**手机本地模式的每条 bash 命令都会失败**。
2. 试过的三种解法（前两个都不行，有实测输出）：
   - **改行名**（`- id: bash-sandbox` + `name: dsh-bash-local`）：profile 加载器拒绝 ——
     `... (expected "@deepseek-ai/dsh-bash-sandbox", got "@deepseek-ai/dsh-bash-local"), skipping`，补丁被跳过。
   - **禁用原行 + 插入 bash-local**：组合能过，但 `permission-presets` 报
     `the mounted bash executor does not confine (no sandboxMode) — presets bundle a sandbox mode`，权限档位插件挂不上。
   - **✅ 采用**：Host 启动时设环境变量 `DSH_PERMISSION_MODE=danger-full-access`（base 的 `sandbox-policy` 行读它），
     `SandboxBashExecutor.execute()` 在 `mode === 'danger-full-access'` 时短路直接本地执行，执行器仍挂载 → 不再报配置错。
3. **副作用（必须知道）**：base 里 `approval.policy` 在 danger-full-access 下默认变 `never`，而且
   `permission-presets` 会报「composed sandbox and approval defaults match no preset」。所以在 profile 里：
   - 自定义档位 `mobile-no-sandbox`（sandbox=danger-full-access、approval=ask）并设为 `defaultPreset`；
   - `approval` 行显式 `policy: ask`。
   PC 上 `dsh mobile --dump-config` 组合通过，起 Host（3194）无 warning。
4. **另一个必须如实告诉用户的点**：`dsh-fs-sandbox` 在 `danger-full-access` 下 `return target`（不设围栏），
   所以本机模式**文件也没有沙箱边界**，只剩 Android 自身权限。这一点已写进 `app\www\limits.html`。
5. 换 profile 要 bump `TREE_VERSION`（现在是 `t62-5`）并重打 `assets\dsh-tree.zip`，App 下次启动会重解压（实测 5–7 s）。

## 13. 构建坑：增量打包会让 APK 凭空长 96 MB

改完 `dsh-tree.zip` 后直接 `assembleDebug`（不 clean），产物 233.9 MB，而 zip 条目总压缩量只有 137.9 MB ——
APK 里有一段 100 MB 的「孤儿数据」（旧 zip 的残留，不在中央目录里）。
`gradlew clean assembleDebug` 后回到 **138 MB**。所以**换了 assets 大文件后要 clean 构建**，并用
`Get-Item .Length` 对照 zip 大小自检。


## 14. 真机验收清单（2026-11-27 逐条跑过，全部通过）

| # | 步骤 | 期望 | 证据 |
|---|---|---|---|
| 1 | `adb install -r app-debug.apk` | Success（138 MB，约 30–60 s） | 终端输出 |
| 2 | 打开 App → 连接页 | 出现「本机模式（不连电脑，Host 跑在手机上）」按钮 | 截图 |
| 3 | 点「本机模式」 | 状态显示「首次启动：正在解压运行时…已解压 N 个文件」，N 持续增长 | 截图 + `DshmLocal: extract` logcat |
| 4 | 等待 ≤ 2 分钟 | 状态变「本机 Host 运行中 127.0.0.1:3080」，随后自动进入 Host 页面 | 截图 |
| 5 | 页面检查 | 标题 `DeepSeek Harness`、底部 4 tab（对话/会话/新建/刷新）、无 401 | 截图 |
| 6 | bash 探针 | `Dshm.localShellProbe({cmd:'echo ok'})` → `{exit:0,output:'ok'}` | CDP 输出 |
| 7 | 冷启动 | 杀进程重开 → 连接页显示「本机 Host 运行中」→ 点「进入」能回原会话 | 截图 |
| 8 | 崩溃重启 | `adb shell kill -9 <node pid>` → 10 s 内自动重启，端口不变或 +1 | logcat `DshmLocalSvc: host process died` |
| 9 | 停止 | 点「停止」→ `Get-NetTCPConnection`/`adb shell` 看 3080 无监听 | logcat + 状态 |
| 10 | 与连接模式共存 | 同一 APK 里回连接页 → 扫码/粘贴电脑 Host URL → 能连上 | 截图 |


