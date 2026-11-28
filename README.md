<div align="center">

<img src="assets/branding/guji-dsh-256.png" width="128" alt="咕叽DSH" />

# 咕叽DSH · DSH 手机端

**把 DeepSeek Harness 装进手机。一个 APK 两种模式，电脑和手机无缝接力。**

![Platform](https://img.shields.io/badge/Android-8.0%2B-3DDC84?logo=android&logoColor=white)
![PC](https://img.shields.io/badge/Windows-Electron-47848F?logo=electron&logoColor=white)
![Version](https://img.shields.io/badge/version-1.0.0-4D6BFE)
![Status](https://img.shields.io/badge/status-personal%20use-lightgrey)

</div>

---

## ✨ 两种模式，一个 App

| 🖥️ 连电脑 | 📱 本机模式 |
|---|---|
| 手机当遥控器，**共用电脑上的 DSH**：同一批会话、同一个工作区、同一套工具 | Host **直接跑在手机里**，不依赖电脑（模型 API 需联网） |
| 适合：电脑上跑大任务，人在外面盯进度 | 适合：躺床上、通勤路上，随时使唤 agent |

## 🚀 功能

- 🗨️ **手机聊天**：和电脑端同一会话，消息、代码块、工具调用都能看
- 🔔 **任务通知**：跑完 / 失败 / 等待审批，手机弹通知，**点一下直达那条会话**
- ⏳ **后台保活**：前台服务 + 唤醒锁 + 电池白名单，锁屏/切后台尽量不断连
- 🎨 **Office 预览**：手机本地打开 docx / xlsx 直接看；也能让 agent 主动转换/渲染
- 📤 **产物下载与分享**：下载一键分享到微信 / QQ，文件落在 `Download/DSH/`
- 🔗 **扫码配对**：扫一下就连上电脑；设备令牌存 Android Keystore，**电脑重启免重扫**
- 🛡️ **软围栏**：本地模式有检查式命令围栏，越界操作会被拦下并给模型解释
- 🩺 **诊断页**：版本 / 树版本 / Host 状态 / 电池白名单，一键复制报告
- ⚡ **薄壳一键启动**：PC 端双击即自动拉起 LAN Host 并进入，不用手动复制粘贴地址（连不上会自动重起）
- 🌗 **深浅色 + 底部导航**：按手机习惯重新排布，长会话不卡、代码块能横滑

## 📸 截图

<div align="center">

| 手机聊天 | Office 预览 |
|:---:|:---:|
| <img src="docs/assets/screenshots/chat.png" width="300" /> | <img src="docs/assets/screenshots/office.png" width="300" /> |

</div>

## ⬇️ 下载

到 [Releases](../../releases) 下载：

| 文件 | 说明 |
|---|---|
| `dshm-1.0.0-10000-release.apk` | Android 安装包（签名版，约 185MB） |
| `guji-dsh-shell-win-x64.zip` | PC 薄壳（Windows，解压即用，约 260MB） |

> PC 薄壳解压后双击 `启动咕叽DSH.cmd`。

## 🧩 快速开始

**手机 + 电脑一起用**

1. 电脑双击 **咕叽DSH**（薄壳）→ 它会**自动启动本机 LAN Host**（首次约 1 分钟，之后很快）并自动进入
   - 想手动指定已有 Host：在连接页粘贴地址，或点「⚡ 一键启动本机 Host」
2. 手机装 APK → 连接页粘贴/扫码连同一个 Host
3. 两边看到同一批会话，接着聊

**只用手机**

1. 手机装 APK → 点「本机模式」
2. 首次会自动解压 Host（约 10 秒）
3. 在设置里允许「所有文件访问」，工作区就落在 `/storage/emulated/0/DSH`

## 🏗️ 技术栈

`Capacitor` · `Electron` · `React 18` · `TypeScript` · 内嵌 Node（Host 跑在 Android 上）· LibreOffice WASM（Office 预览）

## 📁 目录

```
app/android      Android 工程（APK）
app/www          连接页 / 扫码 / 能力说明 / 诊断页
packages/        移动端插件（软围栏、模式切换、设备令牌…）
web-mobile/      移动 UI 客户端插件
shell/           PC 薄壳（Electron）
tools/           裁剪 / 打包 / 签名 / 诊断脚本
docs/ notes/     设计、任务、验证记录
```

## 🔐 安全

- 仓库内**不含**签名私钥、口令、token、cookie（`.gitignore` 挡死）
- Host 只绑具体网卡 IP，不对公网暴露
- 本地模式**没有内核沙箱**，只有检查式软围栏；危险操作会在审批环节拦下

## 📄 许可

个人项目，内部使用；第三方依赖遵循各自许可（DeepSeek Harness、LibreOffice Kit 等）。
