# 把本工作区推上 GitHub（SSH 配一次，之后 agent 自己 push）

> 状态：**手册已按实际执行结果对齐**（2026-11-28）：本机 SSH 密钥**已生成**（`C:\Users\121\.ssh\id_ed25519`，
> 公钥指纹见 §1）；仓库**已初始化**（分支 `main`，已有提交）；**尚未推送**（缺 GitHub 远程地址）。
> 适用：用户希望把「提交 `D:\ds手机端` 并推送到 GitHub」的权限交给本机 agent，且**不把密码 / token 发到任何聊天窗口**。
> 相关：`AGENTS.md`（R1/R5 安全红线）、`docs/07-附录.md`。

---

## 0. 一页看完（你要做的其实只有 3 件事）

| 谁做 | 做什么 | 在哪做 |
|---|---|---|
| **agent** | 本机生成密钥对，把**公钥**打印出来给你 | 本机终端 |
| **你** | 把公钥贴到 GitHub | https://github.com/settings/keys |
| **你** | 建一个**空仓库**，把仓库地址告诉 agent | https://github.com/new |
| **agent** | `git init` → 写 `.gitignore` → 加 remote → 提交 → `git push` | 本机 |

做完以后，每次改完代码，你只要说一句「推上去」，agent 用 SSH 直接推，**不需要再找你要任何密码**。

---

## 1. 为什么用 SSH，而不是 Personal Access Token

| | SSH key（本文做法） | Token（不推荐） |
|---|---|---|
| 私钥/密码在哪 | **只在本机** `C:\Users\121\.ssh\id_ed25519`，从不离开电脑 | 必须交给 agent，或写进某个文件/环境变量 |
| 会不会出现在聊天里 | **不会**，对话里只出现公钥（公钥本来就该公开） | 很容易被贴进对话、日志、截图 |
| 泄露后果 | 别人拿到私钥才能用；可随时删 key | token 泄露=账号仓库权限泄露，且可能有更大 scope |
| 怎么收回 | GitHub 删掉这把 key 即失效，一次点击 | 要记得去 revoke token，容易漏 |
| 长期使用 | 配一次，一直有效 | token 会过期，过期就要重配 |

补充两点，避免误解：

- 公钥（`ssh-ed25519 AAAA...` 那一长串）**不是秘密**，贴到 GitHub 是它的正常用途；私钥（同目录下**没有** `.pub` 后缀的那个文件）**任何情况下都不给任何人、不进仓库、不贴聊天**。
- 这把 key 代表的是「你 GitHub 账号的 git 身份」，能推你账号有权限的仓库。想更细粒度，可以改用**只授权单个仓库**的 Deploy key（见 §7），本手册默认用账号级 key。

---

## 2. 前提（agent 会先自查，你不用管）

- 本机有 `git`。**注意**：`AGENTS.md` 环境事实里记录当前工作区 `git 不可用`（版本管理用 zip 快照）。所以 agent 开工前会先确认 git 是否已就绪，若没有会先跟你说明怎么装，**不会**在没确认的情况下假装能推。
- 本机有 OpenSSH 客户端（Windows 10/11 自带；`ssh -V` 有输出即可）。
- GitHub 账号已登录浏览器。

---

## 3. 第 1 步：agent 在本机生成密钥并打印公钥

agent 会执行（你只看结果，不需要自己敲）：

```powershell
ssh-keygen -t ed25519 -C "dshm-pc-agent" -f "$env:USERPROFILE\.ssh\id_ed25519"
```

- 提示 passphrase 时一般直接回车（空口令），否则每次 push 都要输入；
- 产物：`C:\Users\121\.ssh\id_ed25519`（**私钥，保密**）和 `C:\Users\121\.ssh\id_ed25519.pub`（**公钥，待贴**）；
- 然后 agent 会打印公钥全文，形如：

```
ssh-ed25519 AAAA...（一长串 Base64）... dshm-pc-agent
```

**你复制的是这一整行**（从 `ssh-ed25519` 开头，到末尾 `dshm-pc-agent` 结束，中间不要断行、不要加空格）。终端里可以用鼠标选中后 Ctrl+C。

> 如果 agent 直接把公钥贴进了对话，也没问题——公钥可以公开。

---

## 4. 第 2 步（你）：把公钥贴到 GitHub

1. 浏览器打开 **https://github.com/settings/keys**（登录后：右上角头像 → **Settings** → 左侧 **SSH and GPG keys**）。
2. 点右上绿色按钮 **New SSH key**。
3. 填写：
   - **Title**：`dshm-pc-agent`（名字随便，但按约定用这个，以后好认、好删）
   - **Key type**：选 **Authentication Key**
     （GitHub 现在把 key 分为 authentication / signing 两种；**只有 Authentication Key 能用于 `git push`**，签名 key 不行。选错了会遇到 `Permission denied`。）
   - **Key**：粘贴第 3 步复制的**整行公钥**。
4. 点 **Add SSH key**。若要求输入 GitHub 密码或 2FA 验证码，按提示走完。
5. 页面列表里出现 `dshm-pc-agent` 就成功了。

> 贴之前可自查：公钥必须以 `ssh-ed25519 ` 开头、以 `dshm-pc-agent` 结尾，**不应**包含 `PRIVATE KEY` 字样。若内容里出现 `PRIVATE KEY`，说明复制错了文件，立刻停下，别贴。

### 4.1 「打不开 / 双击没反应 / 让我选择打开方式」怎么办

原因：`.pub` 在 Windows 上**没有默认关联程序**（`assoc .pub` 查不到），双击会弹「你要如何打开此文件?」，或者干脆没反应。文件本身没问题，换下面任一方式打开即可：

**方式 A：用记事本打开（最简单）**

在 PowerShell 里执行（会直接弹出记事本）：

```powershell
notepad "$env:USERPROFILE\.ssh\id_ed25519.pub"
```

全选（Ctrl+A）→ 复制（Ctrl+C）→ 到 GitHub 粘贴。

**方式 B：在终端里直接看，选中复制**

```powershell
Get-Content "$env:USERPROFILE\.ssh\id_ed25519.pub"
```

输出就是那一行公钥，鼠标选中后回车即可复制。

**方式 C：从资源管理器打开**

1. 资源管理器地址栏粘贴 `%USERPROFILE%\.ssh` 回车（等价于 `C:\Users\121\.ssh`）；
2. 右键 `id_ed25519.pub` → **打开方式** → **记事本**；
3. 若列表里没有记事本，选「选择其他应用」→「更多应用」→ 记事本。

> ⚠️ 只打开 **`id_ed25519.pub`**（有 `.pub` 后缀的那个）。另一个 `id_ed25519`（无后缀）是**私钥**，不需要打开、也不要复制它的内容。
>
> 自检：打开后应是一整行、以 `ssh-ed25519 ` 开头、以 `dshm-pc-agent` 结尾；文件大小约 96 字节。若大小是 399 字节左右且内容是多行 + `PRIVATE KEY` 标记，那是私钥文件，**关掉，别贴**。
>
> 指纹核对（可选）：`ssh-keygen -lf "$env:USERPROFILE\.ssh\id_ed25519.pub"`，本机这把 key 的指纹是 `SHA256:QIVEp9QCRp5BKORXcIJ1faPvE+ZJ2a+7qLMM1gh0n+U`，GitHub 添加后列表里会显示同一个指纹。

---

## 5. 第 3 步（你）：准备一个仓库，把地址给 agent

**情况 A：新建仓库（推荐）**

1. 打开 https://github.com/new
2. **Repository name** 随便起（例如 `dsh-mobile`）。
3. 可见性按需要选 Private / Public。
4. **不要勾** `Add a README file`、**不要勾** `.gitignore`、**不要选** License —— 必须是**完全空的仓库**，否则首次 push 会和远端已有提交冲突，还得额外处理。
5. 点 **Create repository**。
6. 把 **SSH 地址**告诉 agent，形如：

```
git@github.com:<你的GitHub用户名>/<仓库名>.git
```

> 用页面上 **SSH** 标签页里的地址；不要在对话里贴 HTTPS 地址里的 token 形式。

**情况 B：已有仓库**

直接把仓库的 SSH 地址给 agent。注意 agent 会先看远端是否已有历史：如果是非空仓库，可能改用 `git pull --rebase` 或新建分支再推，**不会**强推覆盖你的东西。

---

## 6. 第 4 步：agent 在本机做的事（写给你看，好让你知道它没乱来）

1. **确认状态**：`git --version`、`git status`，确认工作区干净/有哪些待提交文件；
2. **`git init`**：在 `D:\ds手机端` 初始化仓库，主分支设为 `main`；
3. **写 `.gitignore`**（只在仓库根目录新建这一个文件），至少排除：
   - 依赖与构建产物：`node_modules/`、`build/`、`dist/`、`artifacts/dist/`
   - **签名私钥**：`*.jks`、`*.keystore`、`keystore.properties`、`*.p12`、`*.pfx`
   - 本地配置 / 可能含 token 的文件：`.env`、`.env.*`、`local.properties`、`*.token`
   - **大文件**：`assets/dsh-tree.zip`（约 147MB）、`*.apk` / `*.aab`（APK 约 189MB）
4. **`git remote add origin git@github.com:<用户名>/<仓库名>.git`**；
5. **首次提交**：`git add -A` 后先 `git status` 复核一遍暂存区，确认没有密钥/大文件，再 `git commit -m "..."`；
6. **`git push -u origin main`**。
7. 把 `git log --oneline -1`、远端分支情况回报给你。

**它不会做的事**：不会碰 `D:\dsh\`（安装目录）、不会改 `C:\Users\121\.dsh\` 配置、不会强推、不会把私钥或 `keystore.properties` 提交上去、不会把 100MB+ 大文件塞进 git 历史。

---

## 7. 验证：确认 SSH 真的通了

在本机终端（PowerShell）执行：

```powershell
ssh -T git@github.com
```

**期望输出**（第一次会先问 `Are you sure you want to continue connecting (yes/no)?`，输入 `yes` 回车）：

```
Hi <你的GitHub用户名>! You've successfully authenticated, but GitHub does not provide shell access.
```

- 看到 `Hi <username>! You've successfully authenticated` 即成功——报错提示里那句 "does not provide shell access" 是**正常的**，GitHub 本来就不给 shell，不是失败。
- 还可核对本机 key 指纹与 GitHub 页面上显示的一致：

```powershell
ssh-keygen -lf "$env:USERPROFILE\.ssh\id_ed25519.pub"
# 输出例如：256 SHA256:xxxx... dshm-pc-agent (ED25519)
```

把 `SHA256:xxxx` 那段和 GitHub 的 SSH keys 列表里 `dshm-pc-agent` 的指纹对一下，一致就说明贴的是同一把 key。

推送层面的验证（agent 做完后你可以在 GitHub 网页刷新看有没有新提交）：

```powershell
git remote -v          # 应为 git@github.com:...（SSH 地址，不是 https://）
git log --oneline -1
git status -sb         # 应显示 main...origin/main
```

---

## 8. 撤销 / 收回权限

任何时候想收回，**两步就断干净**：

1. **GitHub 侧删 key**：Settings → **SSH and GPG keys** → 找到 `dshm-pc-agent` → 右侧 **Delete** → 确认。
   从这一刻起，本机这把 key 立刻失效，agent 再也推不了。
2. **本机侧删密钥**（可选，但建议做）：在终端执行

```powershell
Remove-Item "$env:USERPROFILE\.ssh\id_ed25519"     # 私钥
Remove-Item "$env:USERPROFILE\.ssh\id_ed25519.pub" # 公钥
```

即删除 `C:\Users\121\.ssh\id_ed25519*` 两个文件。**删文件前先确认路径**（`Get-ChildItem "$env:USERPROFILE\.ssh"` 看一眼），别手滑删了 `.ssh` 下别的东西。

> 只删 GitHub 上的 key 就够了；本机私钥留着也不会再被接受。若怀疑私钥泄露，两个都删，然后回到第 3 步重新生成一把新 key（旧 key 已经删掉，不会复活）。

---

## 9. 红线：这些东西**绝对不能**进仓库

| 文件 / 内容 | 为什么 | 处理方式 |
|---|---|---|
| `*.jks`、`*.keystore`、`*.p12`、`*.pfx` | Android 签名私钥，泄露=别人能签你的包 | `.gitignore` 挡住；放本机/密码管理器 |
| `keystore.properties` | 里面通常就是签名口令 | 同上，**永不提交** |
| `.env`、`*.token`、cookie、API Key | 账号凭据 | `.gitignore` 挡住；用环境变量 |
| `~/.ssh/id_ed25519`（私钥） | 密钥私钥 | 本机保存，不进任何目录的仓库 |
| `assets/dsh-tree.zip`（约 147MB） | 超过 GitHub 单文件 100MB 硬限制，push 会被拒 | 用 **GitHub Release** 附件或网盘分发 |
| `*.apk` / `*.aab`（约 189MB） | 同上，且每次构建都变，不适合进 git | Release 附件 / 网盘 |
| `node_modules/`、`build/` | 体积大、可重新生成 | `.gitignore` |

**自检口诀**：提交前 `git status` 里若出现上述任一文件名，**先停**，把它加进 `.gitignore` 再 `git rm --cached` 移除，不要硬提交。

若已经不小心提交过密钥：光删文件没用（历史里还在），需要**立刻去 GitHub/签名后台作废该密钥**，再重写 git 历史或换仓库，流程另开文档处理。

---

## 10. 常见问题

| 现象 | 原因 / 解决 |
|---|---|
| `ssh: command not found` | OpenSSH 客户端没装：Windows 设置 → 可选功能 → 添加「OpenSSH 客户端」 |
| `Permission denied (publickey)` | ① 公钥没贴 / 贴错行；② GitHub 上 key 类型选成了 signing key，改为 **Authentication Key**；③ 贴完还没生效，等 1 分钟重试；④ 连的不是 `git@github.com` |
| `git@github.com: Permission denied` 但浏览器能登 | 多半是本机有多把 key，SSH 没选对；可 `ssh -vT git@github.com` 看用了哪个文件，或在 `C:\Users\121\.ssh\config` 里指定 `IdentityFile` |
| `Connection timed out` / 22 端口不通 | 公司/校园网封 22：改用 443 端口，验证 `ssh -T -p 443 git@ssh.github.com`，并在 `~/.ssh/config` 写 `Host github.com` + `HostName ssh.github.com` + `Port 443` |
| `push` 报 `remote: Support for password authentication was removed` | remote 写成了 HTTPS 地址；改回 SSH：`git remote set-url origin git@github.com:<用户>/<仓库>.git` |
| `push` 被拒 `non-fast-forward` | 远端仓库不是空的（建库时勾了 README）。别强推；先 `git pull --rebase origin main` 或让 agent 建分支推 |
| `ssh-keygen` 问 passphrase | 想省事直接回车留空；设置了的话每次 push 需输入，可用 ssh-agent 记住 |
| 想只给这个仓库权限 | 用仓库页 **Settings → Deploy keys**，勾 `Allow write access`，贴同一把公钥；这样 key 只对这一个仓库可推 |

---

## 11. 给 agent 的一段话（可直接转发）

> 本机已按 `docs/guides/git-setup.md` 配好 SSH：私钥在 `C:\Users\121\.ssh\id_ed25519`，公钥 `dshm-pc-agent` 已加到 GitHub（Authentication Key）。仓库 SSH 地址：`git@github.com:<用户名>/<仓库名>.git`。
> 请：先 `ssh -T git@github.com` 验证 → `git init`（main 分支）→ 写 `.gitignore`（排除 build/、node_modules/、*.jks、keystore.properties、assets 大文件、APK）→ `git remote add origin <地址>` → 先 `git status` 复核暂存区 → 首次提交 → `git push -u origin main`。**不要**提交签名私钥、token、`assets/dsh-tree.zip`（约 147MB）和 APK（约 189MB），这些走 Release/网盘。

---

## 12. 验收清单（跑完一项勾一项）

- [ ] GitHub → Settings → SSH and GPG keys 列表里有 `dshm-pc-agent`，类型是 **Authentication Key**
- [ ] `ssh -T git@github.com` 输出 `Hi <username>! You've successfully authenticated`
- [ ] `ssh-keygen -lf` 的指纹与 GitHub 页面显示一致
- [ ] 仓库是空的（建库时没勾 README/gitignore）
- [ ] `git remote -v` 是 `git@github.com:` 开头的 SSH 地址
- [ ] `git push -u origin main` 成功，GitHub 网页能看到提交
- [ ] 仓库里搜不到 `*.jks` / `keystore.properties` / `id_ed25519`；没有 >100MB 的文件
