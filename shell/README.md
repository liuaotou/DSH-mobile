# 咕叽DSH · Windows 桌面薄壳 (app-shell)

## 1. 解决什么问题
官方桌面端自带独立 Host（端口 19387 仅限回环且 token 不对外），导致手机端无法共享同一份会话。
本工程是一个轻量的 Windows 桌面薄壳（Electron 实现），作为显示层连接后端的「主 Host」（例如 `tools\start-web-lan.ps1` 启动的局域网 DSH Web 服务），使电脑端享受桌面 App 体验的同时，天然与手机端连同一个 Host、共享同一批会话与工具执行上下文。

## 2. 导出与功能特性
- **品牌与隔离**：产品名 `咕叽DSH`，AppUserModelId `com.guji.dsh.desktop`，用户数据独立于 `%APPDATA%\咕叽DSH`，与官方 Electron 完全物理隔离，任务栏分组独立。
- **安全沙箱**：开启 `contextIsolation: true`、`nodeIntegration: false`、`sandbox: true`，持久化 Cookie 存储，不入侵修改任何 DSH 源码。
- **凭证安全**：连接地址采用 Windows DPAPI（`safeStorage`）加密存储于本地，拒绝明文暴露。
- **原生体验**：
  - 任务栏与托盘图标统一使用 `assets\branding\guji-dsh.ico`。
  - 单实例锁保证多开时自动聚焦已有窗口。
  - 关闭窗口自动最小化至系统托盘，托盘菜单支持状态查看、地址切换与安全退出二次确认。
  - 支持 `guji-dsh://` 深链调用。

## 3. 怎么本地跑
```powershell
# 进入目录
cd app-shell

# 正常启动（首次启动展示连接配置界面，后续自动连接加密保存的地址）
npm run start

# 通过 CLI 参数指定主 Host 地址启动
node node_modules\electron\dist\electron.exe . --url=http://10.211.105.190:3080/?token=<token>
```
