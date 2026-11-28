// T-62 树裁剪分析：找出「入口指向 .ts / src」的包、按类别统计可删体积。
// 只读，不修改任何文件。用法：node tools/t62-analyze-tree.mjs <treeRoot>
import { readdirSync, readFileSync, statSync } from 'node:fs';
import { join, extname, basename } from 'node:path';

const root = process.argv[2] ?? 'artifacts/stage/dsh/node_modules';
const pkgDirs = [];

function walk(dir) {
  let entries;
  try { entries = readdirSync(dir, { withFileTypes: true }); } catch { return; }
  if (entries.some((e) => e.isFile() && e.name === 'package.json')) pkgDirs.push(dir);
  for (const e of entries) {
    if (e.isDirectory() && e.name !== 'node_modules') walk(join(dir, e.name));
    if (e.isDirectory() && e.name === 'node_modules') {
      // 嵌套依赖也算独立包根
      const nm = join(dir, 'node_modules');
      for (const d of readdirSync(nm, { withFileTypes: true })) {
        if (!d.isDirectory()) continue;
        if (d.name.startsWith('@')) {
          for (const s of readdirSync(join(nm, d.name), { withFileTypes: true })) {
            if (s.isDirectory()) walk(join(nm, d.name, s.name));
          }
        } else walk(join(nm, d.name));
      }
    }
  }
}
// 顶层扫描（避免重复进入 node_modules 嵌套时递归过深）
function scanTop(dir) {
  let entries;
  try { entries = readdirSync(dir, { withFileTypes: true }); } catch { return; }
  for (const e of entries) {
    if (!e.isDirectory()) continue;
    if (e.name.startsWith('@')) {
      for (const s of readdirSync(join(dir, e.name), { withFileTypes: true })) {
        if (s.isDirectory()) pkgDirs.push(join(dir, e.name, s.name));
      }
    } else pkgDirs.push(join(dir, e.name));
  }
}
scanTop(root);

let bad = 0;
for (const dir of pkgDirs) {
  let pkg;
  try { pkg = JSON.parse(readFileSync(join(dir, 'package.json'), 'utf8')); } catch { continue; }
  const fields = [pkg.main, pkg.module, pkg.types, pkg.typings];
  const exps = JSON.stringify(pkg.exports ?? '');
  const targets = fields.filter(Boolean).join(' ') + ' ' + exps;
  if (/\.(ts|cts|mts)\b/.test(targets) && !/\.d\.ts/.test(fields.filter(Boolean).join(' '))) {
    console.log('[ENTRY-POINTS-TO-TS]', dir, targets.slice(0, 160));
    bad++;
  }
}
console.log('packages:', pkgDirs.length, 'entry-to-ts:', bad);

// 类别统计
const cats = new Map();
const big = [];
const add = (k, n) => cats.set(k, (cats.get(k) ?? 0) + n);
function walkAll(dir) {
  let entries;
  try { entries = readdirSync(dir, { withFileTypes: true }); } catch { return; }
  for (const e of entries) {
    const p = join(dir, e.name);
    if (e.isDirectory()) { walkAll(p); continue; }
    let st;
    try { st = statSync(p); } catch { continue; }
    const ext = extname(e.name).toLowerCase();
    const n = st.size;
    if (ext === '.ts' || ext === '.cts' || ext === '.mts') add('ts-source+types', n);
    else if (ext === '.map') add('sourcemap', n);
    else if (ext === '.exe' || ext === '.dll' || ext === '.pdb') add('win-binary', n);
    else if (ext === '.wasm') { add('wasm', n); big.push([n, p]); }
    else if (ext === '.js' || ext === '.cjs' || ext === '.mjs') add('js-runtime', n);
    else if (ext === '.md') add('markdown', n);
    else if (ext === '.node') { add('native-module', n); big.push([n, p]); }
    else add('other', n);
  }
}
walkAll(root);
for (const [k, v] of [...cats].sort((a, b) => b[1] - a[1])) {
  console.log(`${k.padEnd(18)} ${(v / 1048576).toFixed(1).padStart(8)} MB`);
}
console.log('--- big binaries ---');
for (const [n, p] of big.sort((a, b) => b[0] - a[0]).slice(0, 15)) console.log(`${(n / 1048576).toFixed(1).padStart(7)} MB ${p}`);
