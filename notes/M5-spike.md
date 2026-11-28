# M5 / T-60 spike：APK 内置 Node —— **已验证可行**

- 日期：2026-11-15 08:40–09:00
- 结论：**Node 26.13.1 能在我们自己的 APK 里跑起来，并能监听 127.0.0.1 提供服务**（不依赖 Termux）。
- 证据（真机 logcat，tag `DshmM5`，设备 394ec2b6）：

```
I DshmM5: node -v exit=0 output=v26.13.1
I DshmM5: node http ready=LISTENING
I DshmM5: loopback GET 200 body=ok v26.13.1
```

---

## 1. 怎么做到的

| 问题 | 做法 |
|---|---|
| 手机上没有 Node | 从 Termux 官方 apt 仓库取 `nodejs_26.13.1_aarch64.deb`（Node ≥ 24.9 是 dsh 的 `engines` 要求） |
| 缺 .so | 从 Termux 的 `libc++ / openssl / c-ares / libicu / libsqlite / zlib / libffi` 包里取；按 ELF 的 `DT_NEEDED` 把文件名对齐（如 `libz.so.1.4` → `libz.so.1`） |
| **Android 10+ 不允许 exec App 私有目录里的文件（W^X）** | 把 node 作为 `jniLibs/arm64-v8a/libnodeexec.so` 打进 APK → 安装后位于只读可执行的 `nativeLibraryDir`，直接 `execve` |
| .so 不能随便放 | 放 `assets/runtime/lib`，首启解压到 `filesDir/runtime/lib`，用 `LD_LIBRARY_PATH` 指过去 |
| APK 体积 | 4.3 MB → **42.8 MB**（node 51 MB 压缩 + 库 46 MB 压缩），目前只加了运行时 |

工具（都在仓库里）：
- `tools/m5-extract-deb.py`：解 `.deb`（ar → data.tar.xz），按通配取文件；
- `tools/m5-elf-soname.py`：不依赖 readelf 读 ELF 的 `DT_SONAME` / `DT_NEEDED`；
- `app/android/.../LocalRuntime.java`：解压库 + 起 node + 自检（版本、回环 HTTP）；
- 构建产物：`app/android/app/build/outputs/apk/debug/app-debug.apk`（42.8 MB）。

## 2. 还没解决的（决定「能不能真的内置整套 dsh」）

| 项 | 状态 | 说明 |
|---|---|---|
| **koffi（Android）** | ❌ 未编译 | `dsh-fs-local` / `dsh-session-persistence-jsonl` / `dsh-subprocess-local` 的硬依赖；没有 Android 预编译。Termux 里因缺 CMake 失败，装了 cmake 后要再试；或者用 Android NDK 交叉编译 |
| **node-pty（Android）** | ❌ 未编译 | 包里有 linux-arm64 预编译，但那是 glibc，Android/bionic 用不了，需要重编 |
| dsh 代码树体积 | ⚠️ 1128 MB | 要按移动 profile 裁剪 + `--omit=optional`，目标 ≤ 300 MB；assets 里放压缩包、首启解压 |
| 进程管理 | ❌ 未做 | 前台服务、端口冲突、崩溃重启（T-62） |
| 烫/耗电 | ❌ 未测 | T-54 |

## 3. 建议的下一步（按风险排序）

1. **把 koffi 编出来**（最大风险点）：两条路——
   - 手机 Termux 里 `pkg install cmake make clang python binutils` 后重试 `npm i`，把编出的 `koffi/build/koffi.node` 拷到 `/sdcard/Download` 拉回 PC；
   - 或 PC 装 Android NDK（`sdkmanager "ndk;27.2.12479018"`，约 1 GB），用 NDK 的 clang + cmake 交叉编译。
2. 用同样的方式编 `node-pty`。
3. 把裁剪后的 dsh 树 + 两个 `.node` 打进 assets，`LocalRuntime` 里起 Host（`bin.js --profile web-lan --host 127.0.0.1 --port 3080`）。
4. 做前台服务与端口管理（T-62），再谈「一个 APK 里两种模式」的 UI。

## 进展 2026-11-15 09:45：dsh 已经在手机上跑起来了（Termux）

| 环节 | 结果 |
|---|---|
| koffi 编译 | ✅ 手机 Termux 里 `pkg install cmake...` 后 `node cnoke.cjs -P . -D src/koffi --prebuild --release` 编出 `build/koffi/android_arm64/v26.3.1_native/Release/Output/koffi.node`（1.13 MB） |
| node-pty | ⚠️ 仍未编（`node-gyp` 在 Android 上报 `Undefined variable android_ndk_path`）；实测**不编也能起 Host**（终端功能会缺） |
| node-addon-require-builtin | ✅ 用 `artifacts\m5\node-addon-require-builtin-shim.js` 覆盖其 `lib/index.js`（改走 `--expose-internals` 直接 require 内部模块） |
| dsh 启动 | ✅ `node --expose-internals node_modules/@deepseek-ai/dsh/lib/bin.js web --no-open --host 127.0.0.1 --port 3080` → 打印 URL；手机内 `curl` 验证 `token_url=303 / follow=200 / with_cookie=200` |
| App 连 127.0.0.1 | ❌ 原生桥 `Dshm.connect` 返回 ok，但页面仍停在连接页（未落地）——下一步查这个 |

关键脚本：`artifacts\m5\termux-local-host.sh`（Termux 里跑，起 Host + 打印 URL + 自测 curl）。

**结论**：M5 的技术未知基本清完——Android 上跑 dsh 是可行的，剩下的是「打包进 APK」与「App 连 loopback」两件工程事。

## 进展 2026-11-15 09:45：**本机模式打通（运行时暂时在 Termux）**

- 手机 Termux 里跑 dsh（127.0.0.1:3080），App 用原生桥连它，落地成功：
  - 脚本 `artifacts\m5\termux-local-host.sh` 起 Host 并自测：`token_url=303 / follow=200 / with_cookie=200`
  - App 侧 `artifacts\m5\phone-connect-clean.mjs`：清 cookie → `Dshm.connect` → 落地 `http://127.0.0.1:3080/`，标题 `DeepSeek Harness`，页面显示「开始使用 / 添加 API Key」（截图 `artifacts\m5\local-mode-9.png`）
- 关键坑：连本机时**旧 cookie 会把带 token 的 URL 顶成 401**；已在 `DshmPlugin.connect` 里「带 token 就先清 cookie」修掉。
- 现状缺口（进 APK 前要补）：
  1. 手机上的 Host 用的是默认 `web` profile → 没有我们的移动插件（底栏不出现）；打包时要带 `web-lan` 风格的 profile + 插件。
  2. 运行时仍在 Termux；下一步把 Node + dsh 树 + koffi.node + shim 打进 APK（T-62）。
  3. 命令沙箱：Android 无 bwrap/Landlock → 挂 `dsh-bash-local`（不隔离）+ 审批兜底（用户已接受）。
