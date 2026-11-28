# 移动端 profile 补丁（T-21）

`mobile.patch.yml` 是把 `@dsh-mobile/client-ui-mobile` 挂进任意 dsh profile 的最小补丁。
**已验证**：`web-lan` profile 用的就是这份内容（`%USERPROFILE%\.dsh\profiles\web-lan\cordis.patch.yml`，2026-11-14）。

## 怎么用

1. 把包装进目标 profile（会以 Junction 链到本仓库，不复制文件）：

   ```powershell
   node D:\ds手机端\artifacts\dsh-run\node_modules\@deepseek-ai\dsh\lib\bin.js plugin --profile <profile> add D:\ds手机端\web-mobile
   ```

   实测落点：`%USERPROFILE%\.dsh\profiles\<profile>\node_modules\@dsh-mobile\client-ui-mobile`（Junction → `D:\ds手机端\web-mobile`）；共享的 `profiles\node_modules` 不被改动。

2. 把 `mobile.patch.yml` 的内容追加到 `%USERPROFILE%\.dsh\profiles\<profile>\cordis.patch.yml` 末尾。

3. 重启该 profile 的 Host，验证首页 `__DSH_BOOT__.entries` 里出现 `@dsh-mobile/client-ui-mobile`：

   ```powershell
   node artifacts\t14\verify-plugin-loaded.mjs
   ```

## 注意

- 补丁只加一行，**不改** dsh 自带 UI 行；移动底栏是插件叠加的。
- 临时关掉：给这行加 `disabled: true`（扫描时会跳过，见 `notes\T-10-客户端插件机制.md` §1 问 1）。
- 动任何 profile 前先 `Resolve-Path` 确认目录；**不要**改 `profiles\web` / `profiles\desktop`。
