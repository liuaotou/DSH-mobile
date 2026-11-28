import { defineConfig } from 'vite'
import { readFileSync } from 'node:fs'

const pkg = JSON.parse(
  readFileSync(new URL('./package.json', import.meta.url), 'utf8'),
) as { name: string }

/**
 * DSH 壳在浏览器启动时冻结的平台基线模块（PLATFORM_MODULES）。
 * 这些只能以 require("…") 的形式从宿主取，绝不能打进我们的 bundle，
 * 否则 React / cordis 会出现两份实例，slot 注册会失效。
 * 依据：notes/T-10-客户端插件机制.md §1 问 5。
 */
const PLATFORM_MODULES = [
  'react',
  'react/jsx-runtime',
  'react-dom',
  'react-dom/client',
  '@deepseek-ai/cordis',
  '@deepseek-ai/dsh-client-store',
  '@deepseek-ai/dsh-client-ui-slots',
  '@deepseek-ai/dsh-client-ui-primitives',
  '@deepseek-ai/dsh-client-ui-dockkit',
]

/**
 * dsh-client-modules 只认 factory-form CJS：整个 bundle 必须包在
 * `window.__ModuleLoader__.load({ id, factory })` 里，工厂返回 module.exports。
 * 官方用 monorepo 的 tsdown 预设生成这层外壳（未随 npm 包发布），
 * 这里用 Rollup 的 banner/footer 等价实现（已验证：产物可被浏览器注册）。
 */
const banner = [
  'window.__ModuleLoader__.load({',
  `  id: ${JSON.stringify(pkg.name)},`,
  '  factory: (require) => {',
  '    var module = { exports: {} };',
  '    var exports = module.exports;',
].join('\n')

const footer = [
  '    return module.exports;',
  '  }',
  '});',
].join('\n')

export default defineConfig({
  build: {
    target: 'es2022',
    sourcemap: true,
    minify: false,
    emptyOutDir: true,
    lib: {
      entry: 'src/client/index.ts',
      formats: ['cjs'],
      fileName: () => 'client.js',
    },
    rollupOptions: {
      external: PLATFORM_MODULES,
      output: { banner, footer },
    },
  },
})
