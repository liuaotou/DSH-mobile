/**
 * verify-load.mjs —— 不起浏览器，验证 dist/client.js 满足 dsh 的加载契约。
 *
 * 复刻 dsh-client-modules 的契约（notes/T-10-客户端插件机制.md §1 问 3/问 4）：
 *   1. bundle 执行时调用 window.__ModuleLoader__.load({ id, factory })
 *   2. factory(require) 返回 module.exports，里面有 apply / inject
 *   3. 加载期 require 的模块必须全部是平台基线模块（由 dsh 壳提供同一实例）
 *
 * 注意：从 T-12 起 apply() 会挂 React 外壳，需要真实 DOM，所以本脚本**不执行 apply**；
 * 运行期行为由浏览器验收负责（artifacts\t14\verify-plugin-loaded.mjs、t12\verify-shell.mjs）。
 *
 * 用法：node scripts\verify-load.mjs
 */
import { readFileSync } from 'node:fs'

const EXPECTED_ID = '@dsh-mobile/client-ui-mobile'
const LOG_NEEDLE = '[dsh-mobile] client-ui-mobile v'
const PLATFORM_MODULES = new Set([
  'react',
  'react/jsx-runtime',
  'react-dom',
  'react-dom/client',
  '@deepseek-ai/cordis',
  '@deepseek-ai/dsh-client-store',
  '@deepseek-ai/dsh-client-ui-slots',
  '@deepseek-ai/dsh-client-ui-primitives',
  '@deepseek-ai/dsh-client-ui-dockkit',
])

const source = readFileSync(new URL('../dist/client.js', import.meta.url), 'utf8')

function fail(message) {
  console.error(`[FAIL] ${message}`)
  process.exit(1)
}

if (!source.trimStart().startsWith('window.__ModuleLoader__.load({')) {
  fail('dist/client.js 不是以 window.__ModuleLoader__.load({ 开头（wrapper 没生成）')
}
if (/^\s*import\s/m.test(source)) fail('dist/client.js 里出现 import 语句（应为 factory-form CJS）')
if (!source.includes('[dsh-mobile]')) fail('产物里没有日志前缀 "[dsh-mobile]"')
if (!source.includes('client-ui-mobile v')) fail('产物里没有日志正文 "client-ui-mobile v"')

let registration
const fakeWindow = { __ModuleLoader__: { load: (reg) => { registration = reg } } }
const fakeConsole = { log() {}, warn() {}, error: (...a) => fail(`bundle 调用了 console.error: ${a.join(' ')}`) }

/**
 * 平台模块的最小替身：T-12 的模块作用域里有 JSX（图标常量），
 * 所以 factory 一执行就会调 jsx/jsxs；但 apply() 需要真 DOM，本脚本不执行它。
 */
function platformStub(spec) {
  switch (spec) {
    case 'react/jsx-runtime':
      return {
        jsx: (type, props) => ({ type, props }),
        jsxs: (type, props) => ({ type, props }),
        Fragment: Symbol('Fragment'),
      }
    case 'react':
      return {
        useState: (v) => [v, () => {}],
        useCallback: (fn) => fn,
        useEffect: () => {},
        createElement: (type, props) => ({ type, props }),
      }
    case 'react-dom/client':
      return { createRoot: () => ({ render() {}, unmount() {} }) }
    default:
      return {}
  }
}

try {
  // eslint-disable-next-line no-new-func
  new Function('window', 'console', 'document', source)(fakeWindow, fakeConsole, undefined)
} catch (error) {
  fail(`bundle 顶层执行失败：${error.message}`)
}

if (!registration) fail('bundle 没有调用 window.__ModuleLoader__.load()')
if (registration.id !== EXPECTED_ID) fail(`注册 id = ${JSON.stringify(registration.id)}，期望 ${EXPECTED_ID}`)
if (typeof registration.factory !== 'function') fail('registration.factory 不是函数')

const required = []
let exported
try {
  exported = registration.factory((spec) => {
    required.push(spec)
    if (!PLATFORM_MODULES.has(spec)) throw new Error(`require 了非平台模块 "${spec}"（会被 dsh 拒绝或出现双实例）`)
    return platformStub(spec)
  })
} catch (error) {
  fail(`factory 执行失败：${error.message}`)
}

if (typeof exported.apply !== 'function') fail('exports 里没有 apply()')
if (!Array.isArray(exported.inject)) fail('exports 里 inject 不是数组')

console.log('[OK] bundle 契约通过')
console.log(`  id            = ${registration.id}`)
console.log(`  版本          = ${exported.version}`)
console.log(`  inject(服务)  = ${JSON.stringify(exported.inject)}`)
console.log(`  加载期 require = ${required.length ? required.join(', ') : '无'}`)
console.log('  运行期 apply  = 交给浏览器验收（t12/verify-shell.mjs、t14/verify-plugin-loaded.mjs）')
