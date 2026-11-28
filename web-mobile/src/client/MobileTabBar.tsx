import { useCallback, useState } from 'react'
import { createRoot, type Root } from 'react-dom/client'
import { MOBILE_CSS } from './styles'

/**
 * 移动外壳（T-12）：底部三段导航「对话 / 会话 / 新建」。
 *
 * 为什么不做顶栏：DSH 现有 UI 在窄屏已经自带会话标题与菜单（实测 390×844 无横向滚动），
 * 再加一层顶栏会重复占高。这里只补手机真正缺的东西——拇指能摸到的底部导航。
 *
 * 动作优先走 dsh 的公开服务 `ctx.layout`（ui-layout README 有明文）：
 *   - 对话 → selectPanel(null)（null = Conversation）+ closeRightbar()
 *   - 会话 → toggleSidebar()
 *   - 新建 → 点现有 [aria-label="新建会话"]（TODO：等 workspaceNavigation 的公开入口再换掉）
 */

export interface LayoutLike {
  selectPanel?: (id: string | null) => void
  toggleSidebar?: () => void
  closeRightbar?: () => void
}

interface TabItem {
  id: 'chat' | 'sessions' | 'new' | 'refresh'
  label: string
  icon: JSX.Element
  run: (layout: LayoutLike | undefined) => void
}

const IconChat = (
  <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="1.8" strokeLinecap="round" strokeLinejoin="round" aria-hidden="true">
    <path d="M21 11.5a8.4 8.4 0 0 1-8.5 8.4 9 9 0 0 1-3.6-.7L3 21l1.9-5A8.2 8.2 0 0 1 4 11.5 8.4 8.4 0 0 1 12.5 3 8.4 8.4 0 0 1 21 11.5Z" />
  </svg>
)

const IconSessions = (
  <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="1.8" strokeLinecap="round" strokeLinejoin="round" aria-hidden="true">
    <path d="M4 6h16M4 12h16M4 18h10" />
  </svg>
)

const IconNew = (
  <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="1.8" strokeLinecap="round" strokeLinejoin="round" aria-hidden="true">
    <path d="M12 5v14M5 12h14" />
  </svg>
)

const IconRefresh = (
  <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="1.8" strokeLinecap="round" strokeLinejoin="round" aria-hidden="true">
    <path d="M20 11a8 8 0 1 0-2.3 5.7" />
    <path d="M20 4v7h-7" />
  </svg>
)

/**
 * 刷新：App 的 WebView 在后台会挂起，dsh 的事件流断了不会自己补课，
 * 以前只能「杀掉 App 重进」。这里给一个显式刷新（走原生桥，重新用带 token 的 URL 导航）。
 * 原生桥不可用时退回 location.reload()。
 */
function refreshPage(): void {
  const cap = (window as unknown as {
    Capacitor?: { Plugins?: { Dshm?: { reload?: () => Promise<unknown> } } }
  }).Capacitor
  const bridge = cap?.Plugins?.Dshm
  if (bridge && typeof bridge.reload === 'function') {
    void bridge.reload()
  } else {
    window.location.reload()
  }
}

/** 点现有 UI 里的「新建会话」按钮（窄屏只有一个可见）。返回是否点到。 */
export function clickNewSession(): boolean {
  const candidates = Array.from(document.querySelectorAll<HTMLElement>('[aria-label="新建会话"]'))
  const btn = candidates.find((el) => el.offsetParent !== null) ?? candidates[0]
  if (!btn) return false
  btn.click()
  return true
}

const TABS: TabItem[] = [
  {
    id: 'chat',
    label: '对话',
    icon: IconChat,
    run: (layout) => {
      layout?.closeRightbar?.()
      layout?.selectPanel?.(null)
    },
  },
  {
    id: 'sessions',
    label: '会话',
    icon: IconSessions,
    run: (layout) => {
      layout?.toggleSidebar?.()
    },
  },
  {
    id: 'new',
    label: '新建',
    icon: IconNew,
    run: () => {
      clickNewSession()
    },
  },
  {
    id: 'refresh',
    label: '刷新',
    icon: IconRefresh,
    run: () => {
      refreshPage()
    },
  },
]

/** 底部导航本体。宽屏由 CSS 隐藏。 */
function MobileTabBar({ layout }: { layout: LayoutLike | undefined }) {
  const [active, setActive] = useState<string>('chat')

  const onTab = useCallback(
    (tab: TabItem) => {
      setActive(tab.id)
      tab.run(layout)
    },
    [layout],
  )

  return (
    <div id="dshm-tabbar" role="tablist" aria-label="移动端导航">
      {TABS.map((tab) => (
        <button
          key={tab.id}
          type="button"
          role="tab"
          aria-selected={active === tab.id}
          data-active={active === tab.id ? 'true' : 'false'}
          data-tab={tab.id}
          onClick={() => onTab(tab)}
        >
          {tab.icon}
          <span>{tab.label}</span>
        </button>
      ))}
    </div>
  )
}

let root: Root | undefined

/** 把外壳挂到 body 上（独立 React root，不动 DSH 自己的树）。 */
export function mountMobileShell(layout: LayoutLike | undefined): void {
  if (document.getElementById('dshm-root')) return

  const style = document.createElement('style')
  style.id = 'dshm-style'
  style.textContent = MOBILE_CSS
  document.head.appendChild(style)

  const container = document.createElement('div')
  container.id = 'dshm-root'
  document.body.appendChild(container)

  root = createRoot(container)
  root.render(<MobileTabBar layout={layout} />)
}

/** 卸载（插件 dispose 时调；目前 dsh 不会热卸，留着防重复挂载）。 */
export function unmountMobileShell(): void {
  root?.unmount()
  root = undefined
  document.getElementById('dshm-root')?.remove()
  document.getElementById('dshm-style')?.remove()
}
