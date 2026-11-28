# 咕叽DSH · 品牌与命名规范

> 所有面向用户的产物（桌面薄壳、手机 App、安装包、托盘、通知）统一使用本文件的名字、ID 与图标。
> 图标生成脚本：`tools/make-icon.py`；产物在 `assets/branding/`。

---

## 1. 名字

| 场景 | 用法 |
|---|---|
| 产品名（统一） | **咕叽DSH** |
| 桌面薄壳窗口标题 | `会话标题 — 咕叽DSH`；无会话时 `咕叽DSH` |
| 托盘 tooltip | `咕叽DSH · 已连接 <主机名>` / `咕叽DSH · 未连接` |
| 安装包 / 可执行文件 | `咕叽DSH.exe` / 安装包 `咕叽DSH-Setup-<版本>.exe` |
| 手机 App 名 | `咕叽DSH`（桌面图标下显示，最多 6 字，够用） |
| 通知标题 | `咕叽DSH` |
| 关于页 | `咕叽DSH · <版本>`，附一句「本机与手机共用同一个 DSH 主 Host」 |

英文/技术名（代码、目录、包名）统一用 `guji-dsh`。**不要**在用户可见处出现 `DSH Mobile`、`dsh-desktop` 这类技术名。

---

## 2. 标识符（必须与官方隔离）

| 项 | 值 | 设置位置 |
|---|---|---|
| Windows AppUserModelId | `com.guji.dsh.desktop` | `app.setAppUserModelId('com.guji.dsh.desktop')`（**任务栏分组靠它**） |
| Android applicationId | `com.guji.dsh.app` | `app/android/app/build.gradle` |
| 用户数据目录 | `%APPDATA%\咕叽DSH`（Electron 默认跟随 `app.setName`） | `app.setName('咕叽DSH')`，在 `app.whenReady()` 之前 |
| 深链协议 | `guji-dsh://` | `protocols` 注册 |
| 单实例锁 | 独立 | `app.requestSingleInstanceLock()` |

**绝对不要**用官方的 `com.deepseek.dsh`、不要指向 `%APPDATA%\DeepSeek Harness`。否则会出现：任务栏图标叠在一起、启动薄壳把官方叫出来、两边登录态互相覆盖。

---

## 3. 图标

| 文件 | 用途 |
|---|---|
| `assets/branding/guji-dsh-1024.png` | 母版 / 商店图 |
| `guji-dsh-512.png` / `256` / `128` / `64` / `32` | 各尺寸位图 |
| `guji-dsh.ico` | **Windows 可执行文件、托盘、安装包** |
| `guji-dsh.svg` | 文档、网页、README |

设计：靛蓝→青 渐变圆角方形 + 白色对话气泡 + 渐变「咕」字。32px 及以下自动切换「紧凑版」（主体放大 6%），保证小尺寸可辨识。

**重新生成**（改了颜色/字形后）：

```powershell
& "C:\Users\121\.dsh\dsh-runtimes\dsh-primary-runtime\dependencies\python\python.exe" tools\make-icon.py
```

Android 侧另需 adaptive icon（前景/背景分层），M2 做 App 时用同一母版切图，安全区保留 66%。

---

## 4. 视觉效果基线（薄壳窗口）

| 项 | 值 |
|---|---|
| 背景色 | 跟随内容（不要自绘背景），窗口圆角交给 DSH 界面自己处理 |
| 最小窗口尺寸 | 960×640 |
| 默认窗口尺寸 | 1280×800，居中 |
| 菜单栏 | 隐藏（`autoHideMenuBar: true`），保留快捷键 |
| 标题栏 | 系统原生（不自绘，避免和 DSH 的 `data-windows-titlebar` 打架） |
| 首屏（未连接时） | 一个居中的「连接地址」输入框 + 粘贴按钮 + 说明：「在电脑上运行主 Host 后会打印一个带 token 的地址」 |

---

## 5. 验收清单（改完必须逐条过）

- [ ] 任务栏里「咕叽DSH」与「DeepSeek Harness」**分组分开**，图标不同
- [ ] 安装目录、`%APPDATA%` 目录与官方不同
- [ ] 启动薄壳不会把官方 App 叫出来；反之亦然
- [ ] 卸载薄壳不影响官方 App；两边登录态互不影响
- [ ] 窗口标题、托盘 tooltip、通知标题都用「咕叽DSH」
- [ ] 32px 图标仍可辨认（放大镜看：蓝色圆角块 + 白气泡 + 深色字）
- [ ] 深链 `guji-dsh://` 打开的是薄壳，不是官方
