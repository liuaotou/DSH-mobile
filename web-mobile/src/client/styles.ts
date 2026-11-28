/**
 * 移动外壳的样式（T-12）。
 *
 * 为什么是字符串而不是 .css 文件：dsh 的客户端 bundle 是 factory-form CJS，
 * Vite 的 CSS import 会产出独立 css 文件，加载器不会自动注入；
 * 直接生成 <style> 最可控（也方便按宿主主题变量改）。
 */

export const MOBILE_CSS = `
:root {
  --dshm-tabbar-h: 52px;
}

/* 只在窄屏生效；>=1024px 完全恢复桌面（DSH 自己在 1024 以下会收侧栏） */
@media (max-width: 1023px) {
  #root {
    /* 给底部 tab 让位：内容区整体上移，避免输入框被盖住 */
    padding-bottom: calc(var(--dshm-tabbar-h) + env(safe-area-inset-bottom, 0px));
    box-sizing: border-box;
  }
}

#dshm-root {
  position: fixed;
  left: 0;
  right: 0;
  bottom: 0;
  z-index: 2147483000;
  pointer-events: none;
  font-family: inherit;
}

#dshm-tabbar {
  --dshm-tabbar-h: 52px;
  pointer-events: auto;
  display: flex;
  align-items: stretch;
  height: calc(52px + env(safe-area-inset-bottom, 0px));
  padding: 0 env(safe-area-inset-right, 0px) env(safe-area-inset-bottom, 0px) env(safe-area-inset-left, 0px);
  background: rgba(255, 255, 255, 0.92);
  -webkit-backdrop-filter: blur(14px);
  backdrop-filter: blur(14px);
  border-top: 1px solid rgba(0, 0, 0, 0.08);
  color: #333;
  user-select: none;
  -webkit-user-select: none;
}

body[data-ds-dark-theme] #dshm-tabbar {
  background: rgba(26, 26, 26, 0.92);
  border-top-color: rgba(255, 255, 255, 0.12);
  color: #e8e8e8;
}

#dshm-tabbar button {
  flex: 1 1 0;
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  gap: 2px;
  min-width: 48px;
  min-height: 48px;
  padding: 4px 0;
  border: 0;
  background: transparent;
  color: inherit;
  font: inherit;
  font-size: 11px;
  line-height: 1.1;
  cursor: pointer;
  -webkit-tap-highlight-color: transparent;
  transition: opacity 120ms ease;
}

#dshm-tabbar button:active {
  opacity: 0.55;
}

#dshm-tabbar button[data-active='true'] {
  color: #4d6bfe;
}

body[data-ds-dark-theme] #dshm-tabbar button[data-active='true'] {
  color: #8ea2ff;
}

#dshm-tabbar svg {
  width: 22px;
  height: 22px;
  display: block;
}

@media (min-width: 1024px) {
  #dshm-root {
    display: none;
  }
  #root {
    padding-bottom: 0;
  }
}

/* ================= T-15 / T-16 / T-17：手机端对话流 / 输入区 / 工具卡片 ================= */

@media (max-width: 1023px) {
  /* T-15 对话流：长会话滚动顺、代码块不撑破屏幕 */
  [role='log'],
  [data-message-list],
  main {
    overscroll-behavior: contain;
    -webkit-overflow-scrolling: touch;
  }

  pre {
    max-width: 100%;
    overflow-x: auto;
    overflow-y: hidden;
    -webkit-overflow-scrolling: touch;
    white-space: pre;
    word-break: normal;
    font-size: 12.5px;
    line-height: 1.5;
    tab-size: 2;
  }

  pre code {
    white-space: pre;
    word-break: normal;
  }

  :not(pre) > code {
    word-break: break-word;
    font-size: 0.92em;
  }

  /* 代码块右上角「复制」按钮（由 client 脚本注入，见 index.ts） */
  .dshm-pre-wrap {
    position: relative;
  }

  .dshm-copy-btn {
    position: absolute;
    top: 6px;
    right: 6px;
    z-index: 5;
    padding: 4px 8px;
    border-radius: 8px;
    border: 1px solid rgba(127, 127, 127, 0.35);
    background: rgba(127, 127, 127, 0.14);
    color: inherit;
    font-size: 11px;
    line-height: 1.2;
    -webkit-tap-highlight-color: transparent;
  }

  .dshm-copy-btn:active {
    opacity: 0.6;
  }

  /* T-16 输入区：字号 16px 防缩放、可多行、不顶到 tab 栏 */
  [contenteditable='true'] {
    font-size: 16px;
    line-height: 1.5;
    min-height: 44px;
    max-height: 38vh;
    overflow-y: auto;
    overscroll-behavior: contain;
  }

  /* 输入区所在容器：底部给 home indicator / tab 栏留白 */
  [data-composer],
  form {
    padding-bottom: env(safe-area-inset-bottom, 0px);
  }

  /* T-17 工具卡片（dsh 用 data-disclosure-row 做可折叠行）：
     手机上默认紧凑、收起时只露两行并渐隐，点开看全文 */
  [data-disclosure-row] {
    border: 1px solid rgba(127, 127, 127, 0.18);
    border-radius: 12px;
    margin: 6px 0;
    padding: 8px 10px;
    background: rgba(127, 127, 127, 0.06);
  }

  [data-disclosure-row][aria-expanded='false'] [data-disclosure-content],
  [data-disclosure-row][aria-expanded='false'] pre {
    max-height: 4.6em;
    overflow: hidden;
    mask-image: linear-gradient(to bottom, #000 55%, transparent 100%);
    -webkit-mask-image: linear-gradient(to bottom, #000 55%, transparent 100%);
  }

  [data-disclosure-row][aria-expanded='true'] [data-disclosure-content] {
    max-height: none;
    mask-image: none;
    -webkit-mask-image: none;
  }

  /* 触控目标：工具/发送按钮不小于 40px */
  [data-disclosure-row] > button,
  [data-disclosure-header] {
    min-height: 36px;
  }
}
`
