/**
 * @dsh-mobile/client-ui-mobile —— 浏览器半边。
 *
 * 这个文件由 vite 打成 factory-form CJS，外面套
 * `window.__ModuleLoader__.load({ id, factory })`（见 vite.config.ts）。
 * 浏览器里 dsh-client-modules 执行 bundle 只注册 factory，
 * 真正调用 `apply(ctx)` 是在插件被 materialize 时。
 *
 * T-12：挂移动底栏（对话 / 会话 / 新建），用 dsh 的 ctx.layout 服务；
 * 不改 DSH 的 React 树、不 fork dist。
 */

import { mountMobileShell, type LayoutLike } from './MobileTabBar'

/** Cordis 客户端插件上下文的最小形状。 */
export interface ClientContext {
  readonly layout?: LayoutLike
  get?: (name: string) => unknown
}

/** Cordis 服务依赖：ui-layout 提供 ctx.layout。 */
export const inject: readonly string[] = ['layout']

/** 版本号：写进 console 与 window.__DSH_MOBILE__，供 T-14 打穿链路时断言。 */
export const version = '0.1.0'

/** 执行日志前缀：T-14 的验收就是「浏览器 console 里出现这行」。 */
export const LOG_PREFIX = '[dsh-mobile]'

/**
 * 插件入口：dsh 的客户端 runner 物化本包后调用。
 * @param ctx Cordis 客户端根上下文。
 */
export function apply(ctx: ClientContext): void {
  const layout = ctx.layout ?? ((ctx.get?.('layout') as LayoutLike | undefined) ?? undefined)
  mountMobileShell(layout)

  ;(globalThis as Record<string, unknown>).__DSH_MOBILE__ = {
    version,
    hasLayout: layout !== undefined,
    loadedAt: Date.now(),
  }
  console.log(`${LOG_PREFIX} client-ui-mobile v${version} loaded`)
}
