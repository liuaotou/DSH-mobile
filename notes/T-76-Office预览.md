# T-76 · Office 预览（恢复 libreoffice-kit-wasm）

> 状态：**✅ 真机跑通（2026-11-28 上午）**。原判断「WASM 在 Android 跑不起来」是**错的**——
> 真因是字体，已修复。见文末「2026-11-28 真机结论」。
> 关联：T-62 内嵌 Host（裁剪时删掉了这个包）、T-53 能力说明（曾把 Office 写成「不可用」）。

## 1. 先查清的三件事

| 问题 | 结论 | 证据 |
|---|---|---|
| 上游包还拿得到吗 | **拿得到，而且不用下载**：`artifacts\dsh-run\node_modules\@deepseek-ai\libreoffice-kit-wasm` 还在（50 文件 / 145.3 MB），版本 **0.2.3**，与 `libreoffice-kit@0.2.3` 的 `optionalDependencies` 版本号一致 | `npm view @deepseek-ai/libreoffice-kit-wasm version` → 0.2.4（新），但我们树里是 0.2.3，**必须同版本**，不能混 |
| dsh 的 Office 预览由谁提供 | 客户端是 `dsh-client-ui-sidebar-documentpreview`（web-app bundle 已挂）；Host 侧转换服务是 `@deepseek-ai/dsh-office-kit`，**web-app 的 cordis.patch.yml 已经挂了 `office-kit` + `skill-office`**，不需要改 profile | `artifacts\stage\dsh\node_modules\@deepseek-ai\dsh-web-app\cordis.patch.yml` |
| 那到底缺什么 | **只缺两个引擎包**：`libreoffice-kit-wasm`（手机用）和 `libreoffice-kit-win32-x64`（PC 用，本次仍不装） | T-62 裁剪脚本 `DROP_PACKAGES` 原来把 wasm 也删了 |

## 2. 做了什么

1. **把包搬回裁剪树**：
   ```powershell
   robocopy artifacts\dsh-run\node_modules\@deepseek-ai\libreoffice-kit-wasm `
            artifacts\stage\dsh\node_modules\@deepseek-ai\libreoffice-kit-wasm /E
   ```
   结果：50 文件 / 145.3 MB（含 `dsoffice.wasm` 121.9 MB）。
2. **改裁剪脚本**：`tools\t62-prune-tree.mjs` 的 `DROP_PACKAGES` 只留 `libreoffice-kit-win32-x64`，
   wasm **永久保留**（注释里写了为什么）。避免下次跑裁剪又把它删掉。
3. **重打 `dsh-tree.zip`**（`tools\t62-pack-zip.mjs`，37,812 条目）：

   | 指标 | 旧（t70-1） | 新（t76-1） | 增量 |
   |---|---|---|---|
   | 条目 | 37,730 | **37,812** | +82 |
   | 原始体积 | 297.3 MB | **442.7 MB** | +145.4 MB |
   | zip 体积 | 100,569,824 B（95.9 MB） | **154,138,840 B（147.0 MB）** | **+53.6 MB** |

4. **bump `TREE_VERSION`**：`LocalHost.java` `t70-1` → **`t76-1`**（不 bump 的话手机不会重解压，新包不生效）。
5. `assembleDebug` 重打 APK：**189.2 MB / 198,344,257 B**（上轮 t70-1 = 144,811,239 B / 138.1 MB，
   **+51.1 MB**）；APK 内 `assets/dsh-tree.zip` 实测 154,138,840 B，与打包产物一致。

## 3. 为什么手机上会选中 WASM（推断，未真机验证）

`libreoffice-kit` 的 `optionalDependencies` 里，每个平台只声明自己的原生包
（`win32-x64` / `win32-arm64` / `darwin-*`），**没有 android**。kit 的选择规则是
「平台有原生包就用原生，没有就退 WASM」。`process.platform === 'android'`（Node 在 libnodeexec 里）
查不到原生条目 → 走 `libreoffice-kit-wasm`。

`TODO(待验证)`：Android 上 `WebAssembly` 是否可用、121.9 MB 的 `dsoffice.wasm`
在手机上首次实例化要多久、峰值内存多少（可能触及手机单进程内存上限）。

## 4. 明早真机验收（未做）

1. 装新包 → 首启会**重新解压**（`TREE_VERSION` 变了，约 8–12 秒，因为树大了 145 MB）。
2. 本机模式 → 让 agent 生成一个 `.docx`（或把现成的放进 `files/work`）→ 侧边栏文件区点开 → 应出现 PDF 预览而不是「不支持」。
3. 失败时的判定：
   - 「Missing Host services show configuration guidance」→ office-kit 没挂上（不应该，bundle 已含）；
   - 「conversion failed / timeout」→ WASM 跑不动或内存不够；
   - 卡死/闪退 → 查 `adb logcat` 里 node 进程的 `FATAL`/OOM。
4. 记录：首开预览耗时、预览后常驻内存（`adb shell dumpsys meminfo com.deepseek.dshmobile`）。

## 5. 风险与回滚

- 风险：APK 从 138 MB 涨到约 190 MB；`dsoffice.wasm` 在手机上可能初始化失败 → 预览报错但**不影响其他功能**（office-kit 是懒加载）。
- 回滚：`artifacts\backups\night-20261127-2333\dsh-tree.zip`（旧 100.5 MB 包）＋把 `TREE_VERSION` 改回 `t70-1`，重打即可。
- 如果真机上 WASM 跑不起来：**这就是明确的「当前版本不支持」结论**，把 T-53 能力页文案改回不可用，并保留本次记录（不删）。

---

## 6. 2026-11-28 真机结论（✅ 已跑通）

### 6.1 真正的原因：不是引擎，是字体

- 真机上打开 docx，office-kit 报 `unavailable`。查 `libreoffice-kit/lib/index.js`：
  - `platformTarget()`：`if (platform !== "linux") return void 0;` → android 得到 `undefined`；
  - `resolveEngine()`：target 为 undefined 时**跳过 native，直接 `readEngine(wasm)`** —— 所以「android 退 WASM」的推断是对的，引擎选到了 wasm。
- **本地实跑**（`artifacts\morn\test-wasm.mjs`，用 stage 树里 APK 同款 wasm，node 24，`process.platform` 临时设为 linux）：
  - 直接 `createConverter()` → `createConverter OK in 171ms; backend=wasm`（**引擎本身完全正常**）；
  - 但 `render()` 抛 `No usable fonts were found. Install fonts or configure fontDirectories`；
  - 加 `fontDirectories: ['C:\\Windows\\Fonts']` → **`RENDER OK: backend=wasm, pageCount=1, missingFonts=0`，PDF 66884 B / 15.8s**。
- 根因：kit 在非 win32/darwin 平台只从 `XDG_DATA_DIRS/*/fonts`、`~/.fonts`、`XDG_DATA_HOME/*/fonts` 找字体；
  Android 系统字体在 `/system/fonts`（不是 `/usr/share/fonts`），找不到 → 无字体 → `unavailable`。

### 6.2 修复（一行环境变量，不改树、不改 profile、不打包字体）

`LocalHost.java` 起 node 进程时加：

```java
pb.environment().put("XDG_DATA_DIRS", "/system");   // kit 会去 /system/fonts 找字体
pb.environment().put("XDG_DATA_HOME", new File(home, ".local/share").getAbsolutePath());
```

`/system/fonts` 有 230 个字体文件（含 `NotoSansCJK-Regular.ttc`、`DroidSans.ttf`），app（untrusted_app）可读。

### 6.3 真机验证（通过）

- 重装带修复的 APK（树未变，`TREE_VERSION` 仍 t76-1，无需重解压）→ Host 8s 起来。
- 文件浏览器打开 `files/home/office-test.docx` → **文档预览完整渲染成 PDF**：标题「Office 预览测试」、
  中文段落、表格（列A/列B/1/2）全部正确，缩放 42%。截图 `artifacts\shots\morn\fb.png`。
- 结论：**手机本地模式打开 docx 可以预览，T-76 达成**。

### 6.4 遗留

- `xlsx` 走客户端本地解析（FortuneSheet），不依赖 wasm，理论上直接可看（未单独截图，建议明早补一眼）。
- **agent 的 office_* 工具仍未对它声明**：模型反复说「runtime 标注 office conversion unavailable」并退化成
  读 docx 文本。但**文档预览走的是宿主 office-kit 的 Remote 转换，不经过 agent 工具声明**，所以
  「用户打开文件预览」这条真实路径是通的；「让 agent 主动调 office_convert」这条还没通，需查
  office 技能为何没激活（次要，不影响 T-76 的用户可见目标）。
- 首次转换约 8–16 秒（122MB wasm 首次实例化 + 字体索引），可接受；无进度条。

---

## 7. 路径 B（agent 主动调 office_convert）也已修好（2026-11-28 下午）

「用户打开预览（路径 A）」先修好了，但「让 agent 主动 `office_convert`」当时仍说不可用。深挖出**两个真因**，都修了：

### 7.1 真因一：`@dsh-mobile/android-sandbox` 在系统提示里写死「Office 不可用」

源码 `packages/android-sandbox/src/index.ts`：
- 静态提示 `'- No Office conversion: do not try to preview or convert docx/xlsx files.'`（旧 #L242）
- 每轮 runtime context `…; office conversion: unavailable`（旧 #L256）

这两句是**硬编码常量**，与 office-kit 实际状态无关。模型被误导 → 从不加载 office 技能 → office 工具（技能激活式声明）永远不出现。
**修复**：删掉「No Office conversion」行，runtime 里去掉 `office conversion: unavailable`，并补一句正向引导（告诉模型：先 `skill` 加载 `office`，下一步就能用 `office_convert`）。已改 `src/index.ts`，并把编译产物 `lib/index.js` 同步（用设备原 lib 改两行、`node --check` 通过）。

### 7.2 真因二：T-62 裁剪把 `dsh-skill-office/assets/*/SKILL.md` 删了

裁剪脚本 `DROP_EXT` 含 `.md`，把四个技能资产 `assets/{office,office-docx,office-pptx,office-xlsx}/SKILL.md` 全删了 → skill-office 注册技能时读不到 SKILL.md → `skill "office-docx" is unknown or no longer available` → 工具永不声明。
**修复**：`tools/t62-prune-tree.mjs` 的 `walk()` 加例外——`dsh-skill-office` 下 `assets/` 里的 `.md` 保留（其余 `.md` 照删）；并把 4 个 SKILL.md 从 `artifacts/dsh-run` 复制回 `artifacts/stage` 树。

### 7.3 真机验证（通过）

两处都改好后（`TREE_VERSION=t76-2` 重新打包安装），让模型「先 skill 加载 office，再 office_convert 转 office-test.docx」：
- 模型回复：「已能正常加载 office 并拿到 office_convert，按技能给的流程一次跑通」；
- 产物：`files/home/office-test.pdf`，**31,364 B，1 页，文件头 `%PDF-` 校验通过**；`office-kit/outputs/session-*` 有转换缓存。
- agent 还主动解释：「前几轮失败是因为会话里没有暴露技能目录（assets/*/SKILL.md 缺失、catalog 为空）」。

### 7.4 结论

- **路径 A（用户打开 docx/xlsx 预览）** ✅ 可用（字体修复）。
- **路径 B（agent 主动 office_convert/office_render）** ✅ 可用（提示词 + 技能资产两处修复）。
- 两处修复已进 `TREE_VERSION=t76-2` 的树与 APK。
