// T-62 树裁剪：在 artifacts/stage/dsh 上删掉运行时不需要的东西。
// 规则（可复现、只删不建）：
//   1) 删除整个包：@deepseek-ai/libreoffice-kit-win32-x64（189.7 MB 的 Windows 原生引擎）
//      —— T-76 起**保留** @deepseek-ai/libreoffice-kit-wasm（145.3 MB）：手机本地模式做
//      Office 预览时，kit 在 android 平台查不到原生包，会退到 WASM（见 notes\T-76-Office预览.md）。
//   2) 删除扩展名：.ts .cts .mts（含 .d.ts 类型声明）、.map、.md、.exe .dll .pdb（Windows 原生二进制）
//   注意：**不删 src/ 目录**。koffi 的入口 `index.js` 就是 `export … from "./src/koffi/index.js"`，
//   按目录删 src 会把它打断（实测 ERR_MODULE_NOT_FOUND）；按扩展名删 .ts 才安全。
// 用法：node tools/t62-prune-tree.mjs <treeRoot> [--dry]
import { readdirSync, rmSync, statSync, existsSync } from 'node:fs';
import { join, extname, sep } from 'node:path';

const tree = process.argv[2] ?? 'artifacts/stage/dsh';
const dry = process.argv.includes('--dry');
const nm = join(tree, 'node_modules');

const DROP_PACKAGES = [
  '@deepseek-ai/libreoffice-kit-win32-x64',
];
const DROP_EXT = new Set(['.ts', '.cts', '.mts', '.map', '.md', '.exe', '.dll', '.pdb']);

let removedFiles = 0;
let removedBytes = 0;
const failed = [];

function drop(p) {
  let st;
  try { st = statSync(p); } catch { return; }
  if (st.isDirectory()) {
    let size = 0;
    let count = 0;
    (function acc(d) {
      for (const e of readdirSync(d, { withFileTypes: true })) {
        const q = join(d, e.name);
        if (e.isDirectory()) acc(q);
        else { try { const s = statSync(q); size += s.size; count++; } catch {} }
      }
    })(p);
    if (dry) { removedFiles += count; removedBytes += size; return; }
    try { rmSync(p, { recursive: true, force: true, maxRetries: 3 }); removedFiles += count; removedBytes += size; }
    catch (err) { failed.push(`${p}: ${err.message}`); }
    return;
  }
  try {
    if (dry) { removedFiles++; removedBytes += st.size; return; }
    rmSync(p, { force: true });
    removedFiles++; removedBytes += st.size;
  } catch (err) { failed.push(`${p}: ${err.message}`); }
}

for (const name of DROP_PACKAGES) {
  const p = join(nm, name);
  if (existsSync(p)) { drop(p); console.log('[drop-pkg]', name); }
}

function walk(dir) {
  let entries;
  try { entries = readdirSync(dir, { withFileTypes: true }); } catch { return; }
  for (const e of entries) {
    const p = join(dir, e.name);
    if (e.isDirectory()) {
      if (e.name === 'node_modules') continue; // 顶层已单独遍历，嵌套依赖下面另处理
      walk(p);
      continue;
    }
    // T-76：office 技能靠 dsh-skill-office/assets/<skill>/SKILL.md 加载，删了技能就空了 → office 工具不声明。
    // 所以 skill 资产目录下的 .md 必须保留（其余 .md 仍按规则删）。
    const keepSkillAsset = p.includes('dsh-skill-office') && p.includes(`${sep}assets${sep}`);
    if (DROP_EXT.has(extname(e.name).toLowerCase()) && !keepSkillAsset) drop(p);
  }
}

function walkNodeModules(dir) {
  let entries;
  try { entries = readdirSync(dir, { withFileTypes: true }); } catch { return; }
  for (const e of entries) {
    if (!e.isDirectory()) continue;
    const p = join(dir, e.name);
    if (e.name.startsWith('@')) { walkNodeModules(p); continue; }
    walk(p);
    const nested = join(p, 'node_modules');
    if (existsSync(nested)) walkNodeModules(nested);
  }
}

walkNodeModules(nm);

console.log(JSON.stringify({ dry, removedFiles, removedMB: +(removedBytes / 1048576).toFixed(1), failed: failed.slice(0, 10), failedCount: failed.length }, null, 1));
