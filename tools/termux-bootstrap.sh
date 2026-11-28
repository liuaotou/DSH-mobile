#!/data/data/com.termux/files/usr/bin/bash
# termux-bootstrap.sh —— 在手机的 Termux 里装一份独立的 dsh（本地模式 / M4）
#
# 用法（在 Termux 里）：
#   curl -fsSL https://raw.githubusercontent.com/<你>/... 不存在 —— 复制文件到手机后：
#   bash termux-bootstrap.sh
#
# 做的事：
#   1) 更新包索引，装 nodejs（dsh 需要 Node >= 22）、git 不装（用 npm）
#   2) 在 ~/dsh-run 里 npm init + 安装 @deepseek-ai/dsh@0.2.2-rc.3
#   3) 打印版本与启动命令
set -e

DSH_VERSION="${DSH_VERSION:-0.2.2-rc.3}"
DSH_DIR="${DSH_DIR:-$HOME/dsh-run}"
PORT="${PORT:-3080}"

echo "== 1/4 安装 nodejs + 原生依赖工具链（第一次会下载几十 MB）=="
pkg update -y
# koffi（dsh 的核心依赖）没有 Android 预编译包，必须本地编译 → 需要 cmake/make/clang/python
pkg install -y nodejs cmake make clang python binutils

echo "== 2/4 node 版本 =="
node -v
npm -v

echo "== 3/4 安装 @deepseek-ai/dsh@$DSH_VERSION 到 $DSH_DIR =="
mkdir -p "$DSH_DIR"
cd "$DSH_DIR"
[ -f package.json ] || npm init -y
npm i "@deepseek-ai/dsh@$DSH_VERSION" --no-audit --no-fund

echo "== 4/4 验证 =="
node node_modules/@deepseek-ai/dsh/lib/bin.js --version

cat <<EOF

完成。启动本地 Host（只监听手机自己的回环地址）：

  cd $DSH_DIR
  node node_modules/@deepseek-ai/dsh/lib/bin.js --profile web-lan --no-open --host 127.0.0.1 --port $PORT

启动后终端会打印一条 http://127.0.0.1:$PORT/?token=… 的地址，
把它粘到咕叽DSH 连接页（或直接打开）即可。

注意：
- 这是「本地模式」：手机自己跑一套 Host，会话在手机上，不与电脑共享；
- 想回到「连接电脑」，连接页扫电脑的二维码即可，两套互不影响；
- 首次启动若提示 node-pty 编译失败，先 `pkg install -y clang make python` 再重试。
- 若 koffi 报 "CMake does not seem to be available"，说明工具链没装上：
  `pkg install -y cmake make clang python binutils` 后重跑 `npm i @deepseek-ai/dsh@$DSH_VERSION`。
- 仍然失败就改走 docs\guides\termux.md §1.2 的 proot Debian 方案（koffi 用 linux-arm64 预编译，不编译）。
EOF
