# 咕叽DSH · DSH 手机端

把 [DeepSeek Harness](https://github.com/deepseek-ai) 装进 Android 手机的工程实现。**一个 APK，两种模式**：

- **连电脑**：手机当遥控器，共用电脑上 DSH 的会话、工作区、工具；
- **本机模式**：Host 直接跑在手机里，不依赖电脑（模型 API 需联网）。

## 它能干什么

- 手机上聊天/发任务，和电脑端同一套会话
- 本地模式能跑命令、读写文件（有检查式软围栏，不做内核隔离）
- 任务完成/失败/等待审批 → 手机通知，点通知直达对应会话
- 下载产物、分享到微信；Office 文件（docx/xlsx）可预览、也能让 agent 主动转换
- 扫码配对 + 设备令牌（Keystore 加密），Host 重启免重扫
- 前台服务 + 电池白名单，锁屏/后台尽量保活
- 诊断页：版本、树版本、Host 状态、电池白名单一键复制

## 目录

| 路径 | 内容 |
|---|---|
| `app/android/` | Capacitor Android 工程（APK） |
| `app/www/` | 连接页 / 扫码页 / 能力说明 / 诊断页 |
| `packages/` | 移动端插件（android-sandbox、mode-control、device-auth 等） |
| `web-mobile/` | 移动 UI 客户端插件（底栏、手机端样式增强） |
| `shell/` | PC 薄壳（咕叽DSH 桌面端启动器） |
| `tools/` | 构建/裁剪/打包/签名/诊断脚本 |
| `docs/` | 方案、任务清单、指南 |
| `notes/` | 执行日志、验证结果、踩坑记录 |

## 构建（Windows）

```powershell
# 1) 准备 dsh 运行树（裁剪 + 打包成 assets/dsh-tree.zip）
node tools\t62-pack-zip.mjs app\android\app\src\main\assets\dsh-tree.zip artifacts\stage

# 2) 出 debug 包
cd app\android; gradle assembleDebug

# 3) 出正式签名包（需要 app\android\keystore.properties，私钥不入库）
gradle assembleRelease
```

> 依赖：JDK 17、Android SDK（build-tools 34）、Node 24。Gradle 用 8.7（`gradlew` 指向的 8.2.1 会额外下载）。

## 状态

- 版本 **1.0.0**（versionCode 10000），已签名
- 树版本 `t76-3`
- 已完成：连接/本机双模式、设备配对、通知、保活、Office 预览、诊断页、移动 UI 打磨
- 进行中：审批中心、会话管理页、文件浏览页；安全项 S4 全站吊销 / S5 默认只读待定

## 安全说明

- 仓库**不含**签名私钥、`keystore.properties`、token、cookie；`.gitignore` 已挡
- `assets/dsh-tree.zip`（约 147MB）与 APK 不进 git，用 Release / 网盘分发
- 本地模式没有内核沙箱，只有「检查式软围栏」；危险操作会在审批环节拦下

## 许可

仅供内部测试与个人使用；第三方依赖遵循其各自许可（DSH、LibreOffice Kit 等）。
