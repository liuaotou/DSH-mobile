# 手机本地模式（Termux 先行）— M4 草稿

> 目标：**同一个 APK** 里两种模式——「连电脑」与「本机运行」。本地模式下手机自己跑一个 dsh Host，会话只存在手机上，不与电脑同步。
> 本文是 T-50/T-51/T-52 的落地草稿，命令只写了「按 dsh 0.2.2-rc.3 的 CLI 事实」那部分；**未在手机上验证前不要当结论**。

## 0. 已经确认的事实

| 事实 | 依据 |
|---|---|
| 手机是 Android 17 / SDK 37 | `adb shell getprop ro.build.version.release` → 17 |
| 手机已装 Termux | `adb shell pm list packages` → `package:com.termux` |
| dsh 的 Host 可以只绑回环（`--host 127.0.0.1`） | `dsh web --help`；T-04 已用具体 IP 验证 |
| App 的 WebView 能连 `http://127.0.0.1:3080` | 同一台设备的 loopback，App 与 Termux 共享网络命名空间（**待验证**） |

## 1. 在 Termux 里装 dsh（T-50 的核心）

把仓库里的 `tools/termux-bootstrap.sh` 传到手机（微信/数据线/MTP 都行），在 Termux 里：

```bash
bash termux-bootstrap.sh
```

它做：`pkg install nodejs` → `~/dsh-run` 里 `npm i @deepseek-ai/dsh@0.2.2-rc.3` → 打印版本与启动命令。

### 1.1 已知坑：koffi 要 CMake（2026-11-15 实测报错）

首次安装会在 `koffi` 处失败：

```
npm error path …/node_modules/koffi
npm error command sh -c node ./cnoke.cjs -P . -D src/koffi --prebuild --release
npm error Failed to load prebuilt binary, rebuilding from source
npm error Error: CMake does not seem to be available
```

原因：`koffi` 是 `dsh-fs-local`、`dsh-session-persistence-jsonl`、`dsh-subprocess-local` 等**核心包**的硬依赖，
它的 npm 包里不带预编译二进制，安装脚本先尝试下载预编译包（没有 Android/arm64 版本），失败后回退到**源码编译**，
而 Termux 默认没装 CMake。

先按这个顺序补工具链再重试：

```bash
pkg install -y cmake make clang python binutils
cd ~/dsh-run
npm i @deepseek-ai/dsh@0.2.2-rc.3
```

- 编译通过 → 继续第 2 步；
- 仍失败 → 看报错：若是 `node-pty` 也失败，同样吃这套工具链；若是 koffi 的 CMake 找不到 Android 目标，
  改走 **1.2 proot 方案**（在 Debian arm64 里跑，koffi 有 linux-arm64 预编译，不用编译）。

### 1.2 备用：proot Debian（koffi 走预编译，避免编译）

> **未验证**（本机没有 Android 环境复现），只作为 koffi 编译失败时的退路。

```bash
pkg install -y proot-distro
proot-distro install debian
proot-distro login debian
# 容器内：
apt update && apt install -y curl xz-utils
curl -fsSL https://nodejs.org/dist/v24.20.0/node-v24.20.0-linux-arm64.tar.xz -o /tmp/node.tar.xz
tar -xJf /tmp/node.tar.xz -C /usr/local --strip-components=1
node -v   # 应为 v24.x
mkdir -p /root/dsh-run && cd /root/dsh-run && npm init -y
npm i @deepseek-ai/dsh@0.2.2-rc.3
```

代价：多一层 proot（性能损耗、路径映射），且 App 仍连 `127.0.0.1:3080`（proot 与 Termux 共享 loopback）。


## 2. 启动本地 Host

```bash
cd ~/dsh-run
node node_modules/@deepseek-ai/dsh/lib/bin.js --profile web-lan --no-open --host 127.0.0.1 --port 3080
```

打印 `http://127.0.0.1:3080/?token=…`。

## 3. App 侧（T-52 的最小版本）

- 连接页粘上面那条 URL → 与连电脑完全同一条路径（原生桥 `Dshm.connect`）；
- **待做**：连接页加一个「本机模式」按钮，自动探测 `127.0.0.1:3080` 是否在跑（GET 一次，看 200/401），在跑就提示「发现本机 Host，直接连」；
- **待做**：模式切换时清列表/清 cookie（两个 Host 的 cookie 互不通用，authority 不同：`10.x:3080` vs `127.0.0.1:3080`，天然隔离）。

## 4. 能力限制（T-53 要写清的）

手机上跑 Host 与电脑不同：没有 `pwsh`、没有 Office、没有本机文件系统（只有 Termux 的 home）、电量与发热受限。T-51 要裁剪 profile（禁用桌面专属行），T-53 要在 App 里列出「本地模式下不可用的能力」。

## 5. 安全（docs/06）

- 本地模式只绑 `127.0.0.1`，局域网不可见；
- 不要在本地模式默认开「完全访问」；
- Termux 里的 dsh 与 App 是两套凭据（各自 token/cookie），互不影响。

## 6. 下一步（建议顺序）

1. 在 Termux 里跑通 bootstrap（今天就能试，约 10–20 分钟，取决于网速）；
2. 用 App 连 `127.0.0.1:3080` 验证 loopback 可达；
3. 再做连接页的「本机模式」按钮与状态显示；
4. 最后做 T-51 裁剪 profile、T-54 电量测试。
