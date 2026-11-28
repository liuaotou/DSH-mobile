window.__ModuleLoader__.load({
  id: "@dsh-mobile/client-ui-mobile",
  factory: (require2) => {
    var module = { exports: {} };
    var exports = module.exports;
    "use strict";
    Object.defineProperty(exports, Symbol.toStringTag, { value: "Module" });
    const jsxRuntime = require2("react/jsx-runtime");
    const react = require2("react");
    const client = require2("react-dom/client");
    const MOBILE_CSS = `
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
`;
    const IconChat = /* @__PURE__ */ jsxRuntime.jsx("svg", { viewBox: "0 0 24 24", fill: "none", stroke: "currentColor", strokeWidth: "1.8", strokeLinecap: "round", strokeLinejoin: "round", "aria-hidden": "true", children: /* @__PURE__ */ jsxRuntime.jsx("path", { d: "M21 11.5a8.4 8.4 0 0 1-8.5 8.4 9 9 0 0 1-3.6-.7L3 21l1.9-5A8.2 8.2 0 0 1 4 11.5 8.4 8.4 0 0 1 12.5 3 8.4 8.4 0 0 1 21 11.5Z" }) });
    const IconSessions = /* @__PURE__ */ jsxRuntime.jsx("svg", { viewBox: "0 0 24 24", fill: "none", stroke: "currentColor", strokeWidth: "1.8", strokeLinecap: "round", strokeLinejoin: "round", "aria-hidden": "true", children: /* @__PURE__ */ jsxRuntime.jsx("path", { d: "M4 6h16M4 12h16M4 18h10" }) });
    const IconNew = /* @__PURE__ */ jsxRuntime.jsx("svg", { viewBox: "0 0 24 24", fill: "none", stroke: "currentColor", strokeWidth: "1.8", strokeLinecap: "round", strokeLinejoin: "round", "aria-hidden": "true", children: /* @__PURE__ */ jsxRuntime.jsx("path", { d: "M12 5v14M5 12h14" }) });
    const IconRefresh = /* @__PURE__ */ jsxRuntime.jsxs("svg", { viewBox: "0 0 24 24", fill: "none", stroke: "currentColor", strokeWidth: "1.8", strokeLinecap: "round", strokeLinejoin: "round", "aria-hidden": "true", children: [
      /* @__PURE__ */ jsxRuntime.jsx("path", { d: "M20 11a8 8 0 1 0-2.3 5.7" }),
      /* @__PURE__ */ jsxRuntime.jsx("path", { d: "M20 4v7h-7" })
    ] });
    function refreshPage() {
      const cap = window.Capacitor;
      const bridge = cap?.Plugins?.Dshm;
      if (bridge && typeof bridge.reload === "function") {
        void bridge.reload();
      } else {
        window.location.reload();
      }
    }
    function clickNewSession() {
      const candidates = Array.from(document.querySelectorAll('[aria-label="新建会话"]'));
      const btn = candidates.find((el) => el.offsetParent !== null) ?? candidates[0];
      if (!btn) return false;
      btn.click();
      return true;
    }
    const TABS = [
      {
        id: "chat",
        label: "对话",
        icon: IconChat,
        run: (layout) => {
          layout?.closeRightbar?.();
          layout?.selectPanel?.(null);
        }
      },
      {
        id: "sessions",
        label: "会话",
        icon: IconSessions,
        run: (layout) => {
          layout?.toggleSidebar?.();
        }
      },
      {
        id: "new",
        label: "新建",
        icon: IconNew,
        run: () => {
          clickNewSession();
        }
      },
      {
        id: "refresh",
        label: "刷新",
        icon: IconRefresh,
        run: () => {
          refreshPage();
        }
      }
    ];
    function MobileTabBar({ layout }) {
      const [active, setActive] = react.useState("chat");
      const onTab = react.useCallback(
        (tab) => {
          setActive(tab.id);
          tab.run(layout);
        },
        [layout]
      );
      return /* @__PURE__ */ jsxRuntime.jsx("div", { id: "dshm-tabbar", role: "tablist", "aria-label": "移动端导航", children: TABS.map((tab) => /* @__PURE__ */ jsxRuntime.jsxs(
        "button",
        {
          type: "button",
          role: "tab",
          "aria-selected": active === tab.id,
          "data-active": active === tab.id ? "true" : "false",
          "data-tab": tab.id,
          onClick: () => onTab(tab),
          children: [
            tab.icon,
            /* @__PURE__ */ jsxRuntime.jsx("span", { children: tab.label })
          ]
        },
        tab.id
      )) });
    }
    let root;
    function mountMobileShell(layout) {
      if (document.getElementById("dshm-root")) return;
      const style = document.createElement("style");
      style.id = "dshm-style";
      style.textContent = MOBILE_CSS;
      document.head.appendChild(style);
      const container = document.createElement("div");
      container.id = "dshm-root";
      document.body.appendChild(container);
      root = client.createRoot(container);
      root.render(/* @__PURE__ */ jsxRuntime.jsx(MobileTabBar, { layout }));
    }
    const inject = ["layout"];
    const version = "0.1.0";
    const LOG_PREFIX = "[dsh-mobile]";
    function apply(ctx) {
      const layout = ctx.layout ?? (ctx.get?.("layout") ?? void 0);
      mountMobileShell(layout);
      globalThis.__DSH_MOBILE__ = {
        version,
        hasLayout: layout !== void 0,
        loadedAt: Date.now()
      };
      console.log(`${LOG_PREFIX} client-ui-mobile v${version} loaded`);
    }
    exports.LOG_PREFIX = LOG_PREFIX;
    exports.apply = apply;
    exports.inject = inject;
    exports.version = version;
    return module.exports;
  }
});
//# sourceMappingURL=client.js.map
