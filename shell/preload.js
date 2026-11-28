const { contextBridge, ipcRenderer } = require('electron');

contextBridge.exposeInMainWorld('gujiApi', {
  saveAndConnect: (url) => ipcRenderer.send('save-and-connect', url),
  getClipboardText: () => ipcRenderer.invoke('get-clipboard-text'),
  openPair: () => ipcRenderer.send('open-pair'),
  startHost: () => ipcRenderer.invoke('start-host'),
  copyText: (t) => ipcRenderer.send('copy-text', t)
});

/**
 * 在 Host 页面右下角注入一个「手机连接」浮动按钮（T-32 的入口）。
 * 只在 http(s) 页面注入；点一下由主进程打开配对二维码窗口。
 */
function injectPairButton() {
  if (window.__gujiPairInjected) return;
  if (!/^https?:/i.test(location.protocol)) return;
  window.__gujiPairInjected = true;

  const btn = document.createElement('button');
  btn.id = 'guji-pair-button';
  btn.type = 'button';
  btn.title = '手机连接：显示二维码，手机 App 里扫码';
  btn.textContent = '📱 手机连接';
  Object.assign(btn.style, {
    position: 'fixed',
    right: '16px',
    bottom: '16px',
    zIndex: '2147483001',
    padding: '8px 14px',
    borderRadius: '999px',
    border: '1px solid rgba(0,0,0,.12)',
    background: 'rgba(255,255,255,.94)',
    color: '#1a1a1a',
    font: '13px/1 -apple-system, "Segoe UI", "Microsoft YaHei", sans-serif',
    boxShadow: '0 4px 18px rgba(0,0,0,.14)',
    cursor: 'pointer',
    opacity: '0.92'
  });
  btn.addEventListener('mouseenter', () => { btn.style.opacity = '1'; });
  btn.addEventListener('mouseleave', () => { btn.style.opacity = '0.92'; });
  btn.addEventListener('click', () => ipcRenderer.send('open-pair'));
  document.body.appendChild(btn);
}

window.addEventListener('DOMContentLoaded', injectPairButton);
