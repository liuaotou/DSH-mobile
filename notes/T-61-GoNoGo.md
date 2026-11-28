# T-61 · Spike 结论与 Go/No-Go

- 日期：2026-11-15 09:55
- 结论：**Go**（做内嵌 Host，T-62）。用户已接受两条代价：APK 400–500MB、Android 上命令沙箱缺失。

## 证据（全部真机，设备 394ec2b6 / 24129PN74C）

| 能力 | 证据 | 结论 |
|---|---|---|
| APK 内跑 Node | logcat `DshmM5`：`node -v exit=0 output=v26.13.1`；`loopback GET 200 body=ok v26.13.1` | ✅ 可行（W^X 用 jniLibs 绕过） |
| APK 体积增量 | 4.3 MB → 42.8 MB（只含 Node 运行时 + 7 个 .so） | ✅ 在预算内 |
| koffi 的 Android 编译 | Termux 里 `koffi.node`（android_arm64）1.13 MB | ✅ 可行 |
| dsh 在 Android 上启动 | Termux：`node --expose-internals … bin.js web` → URL；`token_url=303 / follow=200` | ✅ 可行（需 shim 替换 node-addon-require-builtin） |
| App 连本机 Host | `Dshm.connect` → 落地 `http://127.0.0.1:3080/`，页面为手机 Host 的首屏 | ✅ 可行 |
| 命令沙箱 | Android 无 bwrap/Landlock，`dsh-bash-sandbox` 没有后端 | ⚠️ 只能 `dsh-bash-local`（不隔离）+ 审批；用户已接受 |
| node-pty | node-gyp 报 `android_ndk_path`；不编也能起 Host | ⚠️ 终端功能暂缺，可后补（用 Android NDK 交叉编译） |

## 剩余风险（T-62 要盯的）

1. **体积与首启**：dsh 依赖树现在 1128 MB / 9.5 万文件；裁剪 + 压缩进 assets 后，首启解压时间与剩余空间（手机剩余 50+ GB，够）。
2. **进程管理**：Android 后台限制、Doze；前台服务 + 崩溃重启是必需项。
3. **profile**：手机 Host 必须带装好移动插件的 profile（或把 `web-lan` 的 patch 一并打包）。
4. **沙箱缺失的安全表达**：UI 上要明确「本机模式 = 无系统级命令隔离」。

## 不做的事

- 不改 `D:\dsh\**`；不 fork dsh 源码（用 shim + 打包方式解决）。
- 不在 Android 上强行编 node-pty（除非终端功能成为必需）。
