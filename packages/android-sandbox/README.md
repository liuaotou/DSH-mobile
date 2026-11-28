# @dsh-mobile/android-sandbox

Android 手机上的 **软围栏** sandbox provider（`ctx.sandbox`），给 DSH 本机模式用。

## 它解决什么

1. **Android 没有 bwrap / Landlock**：`dsh-sandbox-local` 的 `PLATFORM_CHAINS` 只有 linux/darwin/win32，
   `android` 查不到 → `chainVerdict()` 返回 `unavailable` → `workspace-write` 下每条命令都抛
   `SandboxUnavailableError`，**命令根本跑不了**。
2. 之前用 `DSH_PERMISSION_MODE=danger-full-access` 绕过，代价是命令与文件都没有边界。
   这个插件把 `ctx.sandbox` 换成一个检查式 provider：命令能跑，但越界/危险操作在执行前被拒。

## 它不是内核沙箱（必须知道）

- 静态分析挡的是「模型手滑」和「提示词被骗」，**挡不住刻意绕过**（`python -c`、变量拼接、base64 解码执行）。
- 只管命令层；文件层由 `dsh-fs-sandbox` 在 `workspace-write` 下自己围栏。
- 所以本机模式的能力页里仍然写「命令/文件没有沙箱边界」，这个插件只是把「完全没边界」变成「有围栏 + 有解释」。

## 它怎么和模型说话

| 层 | 机制 | 内容 |
|---|---|---|
| 静态系统提示 | `ctx.systemPrompt.section({name:'deployment:android-environment', order:450})` | 这是 Android、工作区在哪、哪些会被拒、没有 pty/Office、数据卸载即丢 |
| 每轮动态上下文 | `ctx.systemPrompt.context({name:'deployment:android-runtime', order:9000, text: () => …})` | 当前 mode/工作区、Host 运行时长、最近 3 条拒绝记录 |
| 拒绝时 | stderr 前缀 `dshm-sandbox: denied: rule=…; path=…; workspace=…; hint=…` | dsh 用这个签名判定 `denied`，再追加标准 `[sandbox: file access denied under <mode> mode]` 与升级提示；模型能据此改路径或申请一次例外 |

## 规则（`analyzeCommand(command, policy)`，已导出便于单测）

1. **永远拒绝**：`mkfs/mke2fs/fdisk/parted/wipefs`、`reboot/shutdown/poweroff/halt`、`mount/umount`、
   `su/sudo`、`setprop/settings/svc/pm/am/content`、`dd of=/dev|/sys|/proc`、`rm -rf /`。
2. **read-only**：任何写意图（重定向、`cp/mv/rm/tee/mkdir/touch/chmod/…`、`dd of=`、`sed -i`）都拒绝。
3. **workspace-write**：写目标（重定向目标、写类命令的绝对路径参数、`dd of=`）必须在
   工作区 / 额外可写根 / `TMPDIR` 内；`/dev/null`、`/dev/stdout`、`/dev/stderr`、`/dev/tty` 例外。
   相对路径按「cwd = 工作区」理解，放行。
4. **danger-full-access**：直接放行（兜底）。

## 怎么接进 profile

`home/.dsh/profiles/mobile/cordis.patch.yml`：

```yaml
- id: sandbox
  disabled: true

- insert:
    - id: android-sandbox
      name: '@dsh-mobile/android-sandbox'
```

> 不能直接改 `sandbox` 行的 `name`（加载器会拒绝：`expected "@deepseek-ai/dsh-sandbox-local"`），
> 只能 disable + insert。

## 怎么本地跑

```powershell
& web-mobile\node_modules\.bin\tsc.cmd -p packages\android-sandbox\tsconfig.json
# 单测（不需要 dsh）：
node -e "import('./packages/android-sandbox/lib/index.js').then(m=>{const p={mode:'workspace-write',workspaceRoot:'/w'};console.log(m.analyzeCommand('echo hi > /etc/x',p))})"
```

产物：`lib/index.js`（零依赖 ESM）、`lib/index.d.ts`。
