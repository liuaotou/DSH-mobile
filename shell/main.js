const { app, BrowserWindow, Tray, Menu, dialog, safeStorage, ipcMain, clipboard } = require('electron');
const path = require('path');
const fs = require('fs');
const os = require('os');
const { spawn } = require('child_process');

const debugLog = path.resolve(__dirname, '..', 'artifacts', 'shell-debug.log');
function dlog(...args) {
  try {
    fs.appendFileSync(debugLog, `[${new Date().toISOString()}] ${args.join(' ')}\n`);
  } catch {}
}
dlog('Startup args:', process.argv.join(' '));

// 1. 产品名与 AppUserModelId（必须在 whenReady 之前设置，隔离官方 App）
app.setName('咕叽DSH');
app.setAppUserModelId('com.guji.dsh.desktop');

// 2. 单实例锁：重复启动只聚焦已有窗口
const gotTheLock = app.requestSingleInstanceLock();
dlog('Got single instance lock:', gotTheLock);
if (!gotTheLock) {
  dlog('No lock, exiting...');
  app.quit();
  process.exit(0);
}

let mainWindow = null;
let tray = null;
let pairWindow = null;
let isQuitting = false;
let currentHost = null;

/** Host 的 host-pair 插件把回环端口写在这里（只有端口，没有 token）。 */
function pairDiscoveryFile() {
  return path.join(os.homedir(), '.dsh', 'pair.json');
}

/**
 * 打开「手机连接」窗口（扫码配对）。
 *
 * 注意：`@dsh-mobile/host-pair` 是**独立回环服务**（Host 只绑 LAN IP，所以它自己起一个
 * 127.0.0.1:<随机端口> 的配对页），端口写在 `~/.dsh/pair.json`。这里必须读它，
 * 不能拿 Host 的 LAN 地址拼 /pair（那是 405/404）。
 */
function readPairInfo() {
  try {
    return JSON.parse(fs.readFileSync(pairDiscoveryFile(), 'utf8'));
  } catch {
    return null;
  }
}

function httpStatus(url) {
  return new Promise((resolve) => {
    try {
      const u = new URL(url);
      const req = require('http').get(
        { host: u.hostname, port: u.port || 80, path: u.pathname + u.search, timeout: 2500 },
        (res) => {
          res.resume();
          resolve(res.statusCode || 0);
        }
      );
      req.on('timeout', () => { req.destroy(); resolve(0); });
      req.on('error', () => resolve(0));
    } catch {
      resolve(0);
    }
  });
}

async function openPairWindow() {
  const savedUrl = loadSavedUrl() || lastHostUrl() || '';
  const info = readPairInfo();
  const pairUrl = info && info.port ? `http://127.0.0.1:${info.port}/pair` : '';
  const localPair = path.join(__dirname, 'pair.html')
    + '?u=' + encodeURIComponent(savedUrl)
    + (pairUrl ? '&p=' + encodeURIComponent(pairUrl) : '');

  const status = pairUrl ? await httpStatus(pairUrl) : 0;
  const usePair = pairUrl && status === 200;
  dlog('openPairWindow pairJsonPort=' + (info && info.port ? info.port : 'none') + ' status=' + status + ' usePair=' + usePair);

  if (pairWindow && !pairWindow.isDestroyed()) {
    if (usePair) pairWindow.loadURL(pairUrl).catch(() => {});
    else pairWindow.loadFile(localPair).catch(() => {});
    pairWindow.show();
    pairWindow.focus();
    return;
  }

  pairWindow = new BrowserWindow({
    width: 560,
    height: 760,
    resizable: false,
    maximizable: false,
    title: '手机连接 — 咕叽DSH',
    icon: fs.existsSync(iconPath) ? iconPath : undefined,
    autoHideMenuBar: true,
    webPreferences: { contextIsolation: true, nodeIntegration: false, sandbox: true, preload: path.join(__dirname, 'preload.js') }
  });
  pairWindow.on('closed', () => { pairWindow = null; });

  let fellBack = false;
  pairWindow.webContents.on('did-fail-load', () => {
    if (fellBack || !pairWindow || pairWindow.isDestroyed()) return;
    fellBack = true;
    pairWindow.loadFile(localPair).catch(() => {});
  });

  if (usePair) pairWindow.loadURL(pairUrl).catch(() => {});
  else pairWindow.loadFile(localPair).catch(() => {});
}

const iconPath = path.resolve(__dirname, '..', 'assets', 'branding', 'guji-dsh.ico');
const configFile = path.join(app.getPath('userData'), 'config.enc');

// 深链支持 guji-dsh://
try {
  if (process.defaultApp) {
    if (process.argv.length >= 2) {
      app.setAsDefaultProtocolClient('guji-dsh', process.execPath, [path.resolve(process.argv[1])]);
    }
  } else {
    app.setAsDefaultProtocolClient('guji-dsh');
  }
} catch (e) {
  console.warn('Protocol client registration warning:', e.message);
}

// 加密存储与读取 URL
function saveEncryptedUrl(url) {
  try {
    fs.mkdirSync(path.dirname(configFile), { recursive: true });
    if (safeStorage.isEncryptionAvailable()) {
      const encrypted = safeStorage.encryptString(url);
      fs.writeFileSync(configFile, encrypted);
    } else {
      throw new Error('safeStorage unavailable: refuse to store the connect URL as plaintext');
    }
  } catch (err) {
    console.error('Failed to save url:', err);
  }
}

function loadSavedUrl() {
  try {
    if (fs.existsSync(configFile)) {
      const buf = fs.readFileSync(configFile);
      if (safeStorage.isEncryptionAvailable()) {
        return safeStorage.decryptString(buf);
      } else {
        return buf.toString('utf8');
      }
    }
  } catch (err) {
    console.error('Failed to load url:', err);
  }
  return null;
}

function getArgUrl() {
  for (const arg of process.argv) {
    if (arg.startsWith('--url=')) {
      return arg.slice(6);
    }
  }
  return null;
}

// ===================== 一键启动本机 Host（A/B） =====================
// 薄壳只是显示层；这里让它能自己拉起一个 LAN Host（用系统 Node 跑 dsh web），
// 解析出带 token 的地址后自动加载，省掉「复制地址再粘贴」这一步。
let hostChild = null;
let hostStarting = false;
let hostStartPromise = null;

function findDshBin() {
  const cands = [
    path.resolve(__dirname, '..', 'artifacts', 'dsh-run', 'node_modules', '@deepseek-ai', 'dsh', 'lib', 'bin.js'),
    path.resolve(__dirname, '..', '..', 'artifacts', 'dsh-run', 'node_modules', '@deepseek-ai', 'dsh', 'lib', 'bin.js'),
    path.resolve(__dirname, 'dsh', 'node_modules', '@deepseek-ai', 'dsh', 'lib', 'bin.js')
  ];
  return cands.find((p) => fs.existsSync(p)) || null;
}

function findNodeExe() {
  // 优先真实 Node：dsh 的 bin.js 会校验 Electron 版本指纹，electron-as-node 可能被拒（实测 45.3.2 被拒）。
  const cands = [
    process.env.DSHM_NODE,
    'C:\\Program Files\\nodejs\\node.exe',
    'C:\\Program Files (x86)\\nodejs\\node.exe',
    process.env.LOCALAPPDATA ? path.join(process.env.LOCALAPPDATA, 'Programs', 'nodejs', 'node.exe') : null
  ].filter(Boolean);
  for (const p of cands) {
    try { if (fs.existsSync(p)) return { exe: p, env: {} }; } catch {}
  }
  try {
    const r = require('child_process').execFileSync('where', ['node'], { encoding: 'utf8', windowsHide: true });
    const first = String(r).split(/\r?\n/).map((s) => s.trim()).filter(Boolean)[0];
    if (first && fs.existsSync(first)) return { exe: first, env: {} };
  } catch {}
  return { exe: process.execPath, env: { ELECTRON_RUN_AS_NODE: '1' } };
}

function lanIp() {
  const nets = os.networkInterfaces();
  const out = [];
  for (const name of Object.keys(nets)) {
    for (const n of nets[name] || []) {
      if (n.family === 'IPv4' && !n.internal) out.push(n.address);
    }
  }
  return out.find((a) => /^192\.168\.|^10\.|^172\.(1[6-9]|2\d|3[01])\./.test(a)) || out[0] || '127.0.0.1';
}

async function startLocalHost() {
  // 已经有一次启动在跑 → 直接复用同一个 Promise，避免「已经在启动中」的报错
  if (hostStartPromise) return hostStartPromise;
  hostStartPromise = startLocalHostInner();
  try {
    return await hostStartPromise;
  } finally {
    hostStartPromise = null;
  }
}

function startLocalHostInner() {
  return new Promise((resolve, reject) => {
    const bin = findDshBin();
    if (!bin) {
      reject(new Error('找不到 dsh 运行树（artifacts\\dsh-run）。先用 tools\\start-web-lan.ps1，或安装 DSH。'));
      return;
    }
    if (hostStarting || (hostChild && !hostChild.killed)) {
      reject(new Error('Host 已经在启动/运行中'));
      return;
    }
    hostStarting = true;
    const ip = lanIp();
    const port = '3080';
    const nodeInfo = findNodeExe();
    // 关键：Host 的输出重定向到日志文件，不接管道。
    // 否则薄壳一关，管道断 → Host 写日志 EPIPE 崩掉 → 下次打开又要重启（就是那 25 秒白屏）。
    const hostLog = path.join(app.getPath('userData'), 'host.log');
    try { fs.writeFileSync(hostLog, ''); } catch {}
    let fd = null;
    try { fd = fs.openSync(hostLog, 'a'); } catch {}
    dlog('startLocalHost bin=' + bin + ' host=' + ip + ':' + port + ' node=' + nodeInfo.exe + ' log=' + hostLog);
    // 用 web-lan profile 启动（里面挂了 @dsh-mobile/host-pair，/pair 扫码页才有），
    // 写法对齐 tools\start-web-lan.ps1：node bin.js --profile web-lan --no-open --host IP --port PORT
    const dshHome = process.env.DSH_HOME || path.join(os.homedir(), '.dsh');
    const useProfile = fs.existsSync(path.join(dshHome, 'profiles', 'web-lan', 'package.json'));
    const args = useProfile
      ? [bin, '--profile', 'web-lan', '--no-open', '--host', ip, '--port', port]
      : [bin, 'web', '--host', ip, '--port', port, '--no-open'];
    dlog('host args: ' + JSON.stringify(args) + ' profile=' + (useProfile ? 'web-lan' : '(default)'));

    const child = spawn(nodeInfo.exe, args, {
      env: Object.assign({}, process.env, nodeInfo.env),
      cwd: path.resolve(__dirname, '..'),
      windowsHide: true,
      detached: true,
      stdio: fd === null ? 'ignore' : ['ignore', fd, fd]
    });
    if (fd !== null) { try { fs.closeSync(fd); } catch {} }
    // 让 Host 独立于薄壳进程：关掉界面后 Host 继续跑，下次打开秒进。
    child.unref();
    hostChild = child;

    let settled = false;
    const finish = (err, url) => {
      if (settled) return;
      settled = true;
      hostStarting = false;
      if (err) reject(err);
      else resolve(url);
    };

    let waited = 0;
    const timer = setInterval(() => {
      waited += 300;
      let text = '';
      try { text = fs.readFileSync(hostLog, 'utf8'); } catch {}
      const m = text.match(/https?:\/\/[^\s"']+\?token=[A-Za-z0-9_-]+/);
      if (m) {
        clearInterval(timer);
        dlog('host url: ' + m[0]);
        finish(null, m[0]);
        return;
      }
      let alive = true;
      try { process.kill(child.pid, 0); } catch { alive = false; }
      if (!alive) {
        clearInterval(timer);
        hostChild = null;
        finish(new Error('Host 进程退出，详见 ' + hostLog));
        return;
      }
      if (waited >= 120000) {
        clearInterval(timer);
        finish(new Error('启动超时（120 秒），详见 ' + hostLog));
      }
    }, 300);
  });
}

async function startHostAndLoad() {
  try {
    const url = await startLocalHost();
    saveEncryptedUrl(url);
    updateTray(url);
    if (mainWindow) mainWindow.loadURL(url);
    return { ok: true, url };
  } catch (e) {
    dlog('startHostAndLoad failed:', e.message);
    return { ok: false, error: e.message };
  }
}

/** 快速探端口（0.8 秒）。 */
function portOpen(host, port) {
  return new Promise((resolve) => {
    const s = require('net').connect({ host, port });
    let done = false;
    const finish = (v) => {
      if (done) return;
      done = true;
      try { s.destroy(); } catch {}
      resolve(v);
    };
    s.on('connect', () => finish(true));
    s.on('error', () => finish(false));
    s.setTimeout(800, () => finish(false));
  });
}

function hostLogPath() {
  return path.join(app.getPath('userData'), 'host.log');
}

/** 从 host.log 里取最后一个带 token 的地址（薄壳重启后复用正在跑的 Host）。 */
function lastHostUrl() {
  try {
    const text = fs.readFileSync(hostLogPath(), 'utf8');
    const ms = text.match(/https?:\/\/[^\s"']+\?token=[A-Za-z0-9_-]+/g);
    return ms && ms.length ? ms[ms.length - 1] : null;
  } catch {
    return null;
  }
}

/**
 * 启动时确保有可用的 Host：
 * 1) 上次的 Host 还在跑（端口通 + host.log 有地址）→ 直接复用，秒进；
 * 2) 保存的地址端口通 → 用它；
 * 3) 都不行 → 自己起一个。
 * 只执行一次（autoEnsureStarted 防重入）。
 */
let autoEnsureStarted = false;
async function ensureHost() {
  if (autoEnsureStarted) return;
  autoEnsureStarted = true;
  try {
    const reuse = lastHostUrl();
    if (reuse) {
      const u = new URL(reuse);
      if (await portOpen(u.hostname, Number(u.port || 80))) {
        dlog('reuse running host: ' + u.host);
        saveEncryptedUrl(reuse);
        updateTray(reuse);
        mainWindow.loadURL(reuse);
        return;
      }
    }
    const saved = getArgUrl() || loadSavedUrl();    if (saved) {
      const u = new URL(saved);
      if (await portOpen(u.hostname, Number(u.port || 80))) {
        dlog('saved host alive');
        mainWindow.loadURL(saved);
        return;
      }
    }
    dlog('no live host, starting one…');
    await startHostAndLoad();
  } catch (e) {
    dlog('ensureHost failed: ' + e.message);
    mainWindow.loadFile(path.join(__dirname, 'connect.html')).catch(() => {});
  }
}

function updateTray(url) {
  if (!tray) return;
  if (url && (url.startsWith('http://') || url.startsWith('https://'))) {
    try {
      const parsed = new URL(url);
      currentHost = parsed.host;
      tray.setToolTip(`咕叽DSH · 已连接 ${currentHost}`);
    } catch {
      tray.setToolTip('咕叽DSH · 已连接');
    }
  } else {
    currentHost = null;
    tray.setToolTip('咕叽DSH · 未连接');
  }
  buildTrayMenu();
}

function buildTrayMenu() {
  if (!tray) return;
  const statusLabel = currentHost ? `连接状态：已连接 (${currentHost})` : '连接状态：未连接';
  const contextMenu = Menu.buildFromTemplate([
    {
      label: '打开窗口',
      click: () => {
        if (mainWindow) {
          if (mainWindow.isMinimized()) mainWindow.restore();
          mainWindow.show();
          mainWindow.focus();
        }
      }
    },
    {
      label: statusLabel,
      enabled: false
    },
    { type: 'separator' },
    {
      label: '📱 手机连接（二维码）',
      click: () => openPairWindow()
    },
    {
      label: '更换连接地址',
      click: () => {
        if (mainWindow) {
          mainWindow.loadFile(path.join(__dirname, 'connect.html'));
          mainWindow.show();
          mainWindow.focus();
          updateTray(null);
        }
      }
    },
    { type: 'separator' },
    {
      label: '🛑 停止本机 Host',
      click: () => {
        if (hostChild) {
          try { hostChild.kill(); } catch {}
          hostChild = null;
          dlog('host stopped by tray menu');
        }
        updateTray(null);
      }
    },
    {
      label: '退出',
      click: () => {
        confirmAndQuit();
      }
    }
  ]);
  tray.setContextMenu(contextMenu);
}

function confirmAndQuit() {
  const choice = dialog.showMessageBoxSync(mainWindow || null, {
    type: 'question',
    buttons: ['取消', '退出'],
    defaultId: 1,
    cancelId: 0,
    title: '咕叽DSH',
    message: '确定要退出咕叽DSH吗？',
    detail: '退出后将关闭桌面薄壳界面。'
  });
  if (choice === 1) {
    isQuitting = true;
    app.quit();
  }
}

function createWindow() {
  dlog('createWindow start');
  mainWindow = new BrowserWindow({
    width: 1280,
    height: 800,
    minWidth: 960,
    minHeight: 640,
    center: true,
    title: '咕叽DSH',
    icon: fs.existsSync(iconPath) ? iconPath : undefined,
    autoHideMenuBar: true,
    webPreferences: {
      contextIsolation: true,
      nodeIntegration: false,
      sandbox: true,
      preload: path.join(__dirname, 'preload.js')
    }
  });

  // 兜底：上次保存的 Host 地址不通时，Electron 会停在空白页。
  // 加载失败先尝试自己起一个 Host，不行再回「连接页」，避免一片白。
  let fellBack = false;
  mainWindow.webContents.on('did-finish-load', () => { fellBack = false; });
  mainWindow.webContents.on('did-fail-load', async (event, errorCode, errorDescription, validatedURL, isMainFrame) => {
    if (!isMainFrame || fellBack) return;
    dlog('did-fail-load', errorCode, errorDescription, validatedURL);
    fellBack = true;
    autoEnsureStarted = false;
    await ensureHost();
  });

  // 窗口标题：会话标题 — 咕叽DSH；无会话时 咕叽DSH
  mainWindow.on('page-title-updated', (event, title) => {
    event.preventDefault();
    // 去掉页面标题里已经带上的后缀，避免出现「XX — 咕叽DSH — 咕叽DSH」
    const base = String(title || '').replace(/\s*—\s*咕叽DSH\s*$/, '').trim();
    if (!base || base === 'DeepSeek Harness') {
      mainWindow.setTitle('咕叽DSH');
    } else {
      mainWindow.setTitle(base + ' — 咕叽DSH');
    }
  });

  // 关窗口默认收到托盘
  mainWindow.on('close', (event) => {
    if (!isQuitting) {
      event.preventDefault();
      mainWindow.hide();
    }
  });

  // 托盘创建
  if (!tray && fs.existsSync(iconPath)) {
    tray = new Tray(iconPath);
    tray.on('double-click', () => {
      if (mainWindow) {
        if (mainWindow.isMinimized()) mainWindow.restore();
        mainWindow.show();
        mainWindow.focus();
      }
    });
    updateTray(null);
  }

  // 启动流程：先秒开本地连接页（避免白屏）→ 探活旧地址 → 活着直接进 / 死了自动起 Host
  const cliUrl = getArgUrl();
  const savedUrl = loadSavedUrl();
  if (cliUrl) saveEncryptedUrl(cliUrl);

  mainWindow.loadFile(path.join(__dirname, 'connect.html')).catch(() => {});
  updateTray(cliUrl || savedUrl || null);

  ensureHost();
}

// IPC 消息处理
ipcMain.on('save-and-connect', (event, url) => {
  saveEncryptedUrl(url);
  updateTray(url);
  if (mainWindow) {
    mainWindow.loadURL(url);
  }
});

ipcMain.handle('get-clipboard-text', () => {
  return clipboard.readText();
});

// A：连接页上的「一键启动本机 Host」
ipcMain.handle('start-host', async () => {
  return await startHostAndLoad();
});

// 复制文本（配对兜底页用）
ipcMain.on('copy-text', (event, text) => {
  try { clipboard.writeText(String(text || '')); } catch {}
});

// 页面右下角「📱 手机连接」按钮（preload 注入）
ipcMain.on('open-pair', () => {
  openPairWindow();
});

// 单实例二次启动监听
app.on('second-instance', (event, commandLine) => {
  // 检查是否有新的 --url 参数
  for (const arg of commandLine) {
    if (arg.startsWith('--url=')) {
      const newUrl = arg.slice(6);
      saveEncryptedUrl(newUrl);
      updateTray(newUrl);
      if (mainWindow) {
        mainWindow.loadURL(newUrl);
      }
      break;
    }
  }
  if (mainWindow) {
    if (mainWindow.isMinimized()) mainWindow.restore();
    mainWindow.show();
    mainWindow.focus();
  }
});

app.on('before-quit', () => {
  isQuitting = true;
  // 刻意**不杀** Host：关掉界面后 Host 继续跑，下次打开薄壳可秒进。
  // 要停 Host 用托盘「🛑 停止本机 Host」。
});

process.on('uncaughtException', (err) => {
  dlog('UncaughtException:', err.stack || err.message);
});

app.whenReady().then(() => {
  dlog('app whenReady');
  createWindow();

  app.on('activate', () => {
    if (BrowserWindow.getAllWindows().length === 0) {
      createWindow();
    } else if (mainWindow) {
      mainWindow.show();
    }
  });
});
