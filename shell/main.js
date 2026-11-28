const { app, BrowserWindow, Tray, Menu, dialog, safeStorage, ipcMain, clipboard } = require('electron');
const path = require('path');
const fs = require('fs');
const os = require('os');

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
 * 打开「手机连接」二维码窗口（T-32 的入口）。
 * 每次点击都重新读发现文件，所以 Host 重启换了端口也能拿到新的。
 */
function openPairWindow() {
  let info = null;
  try {
    info = JSON.parse(fs.readFileSync(pairDiscoveryFile(), 'utf8'));
  } catch {
    info = null;
  }
  if (!info || !info.port) {
    dialog.showMessageBox(mainWindow || undefined, {
      type: 'warning',
      title: '咕叽DSH',
      message: '找不到手机配对页',
      detail: '主 Host 没有在运行，或者没有装配对插件（@dsh-mobile/host-pair）。\n\n先用 tools\\start-web-lan.ps1 启动 Host，再点这个按钮。'
    });
    return;
  }
  const url = `http://127.0.0.1:${info.port}/pair`;
  dlog('openPairWindow:', url);
  if (pairWindow && !pairWindow.isDestroyed()) {
    pairWindow.loadURL(url);
    pairWindow.show();
    pairWindow.focus();
    return;
  }
  pairWindow = new BrowserWindow({
    width: 520,
    height: 720,
    resizable: false,
    maximizable: false,
    title: '手机连接 — 咕叽DSH',
    icon: fs.existsSync(iconPath) ? iconPath : undefined,
    autoHideMenuBar: true,
    webPreferences: { contextIsolation: true, nodeIntegration: false, sandbox: true }
  });
  pairWindow.on('closed', () => { pairWindow = null; });
  pairWindow.loadURL(url).catch(() => {});
  pairWindow.webContents.on('did-fail-load', () => {
    if (!pairWindow || pairWindow.isDestroyed()) return;
    pairWindow.loadURL('data:text/html;charset=utf-8,' + encodeURIComponent(
      '<body style="font:15px/1.6 -apple-system,\'Microsoft YaHei\',sans-serif;padding:36px;color:#1a1a1a">'
      + '<h2>连不上配对页</h2><p>Host 可能刚重启过。关掉这个窗口，再点一次「📱 手机连接」。</p></body>'
    ));
  });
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

  // 判定启动 URL：CLI 参数 > 本地 safeStorage 存储 > 首次连接页面
  const cliUrl = getArgUrl();
  const savedUrl = loadSavedUrl();
  const targetUrl = cliUrl || savedUrl;

  if (targetUrl) {
    if (cliUrl) {
      saveEncryptedUrl(cliUrl);
    }
    updateTray(targetUrl);
    mainWindow.loadURL(targetUrl);
  } else {
    updateTray(null);
    mainWindow.loadFile(path.join(__dirname, 'connect.html'));
  }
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
