// T-62 完整性检查：找出 package.json 的 main / exports / bin 指向 src/ 的包，
// 并检查这些路径在裁剪后的树里是否还在（被误删就从原树恢复）。
// 用法：node tools/t62-check-src-refs.mjs <stageTree> <sourceTree> [--fix]
import { readdirSync, readFileSync, existsSync, cpSync, statSync } from 'node:fs';
import { join, dirname } from 'node:path';

const stage = process.argv[2] ?? 'artifacts/stage/dsh/node_modules';
const source = process.argv[3] ?? 'artifacts/dsh-run/node_modules';
const fix = process.argv.includes('--fix');

const pkgs = [];
function collect(dir) {
  for (const e of readdirSync(dir, { withFileTypes: true })) {
    if (!e.isDirectory()) continue;
    const p = join(dir, e.name);
    if (e.name.startsWith('@')) { collect(p); continue; }
    if (existsSync(join(p, 'package.json'))) pkgs.push(p);
    const nested = join(p, 'node_modules');
    if (existsSync(nested)) {
      for (const d of readdirSync(nested, { withFileTypes: true })) {
        if (!d.isDirectory()) continue;
        if (d.name.startsWith('@')) {
          for (const s of readdirSync(join(nested, d.name), { withFileTypes: true })) {
            if (s.isDirectory() && existsSync(join(nested, d.name, s.name, 'package.json'))) pkgs.push(join(nested, d.name, s.name));
          }
        } else if (existsSync(join(nested, d.name, 'package.json'))) pkgs.push(join(nested, d.name));
      }
    }
  }
}
collect(stage);

let broken = 0;
for (const dir of pkgs) {
  let pkg;
  try { pkg = JSON.parse(readFileSync(join(dir, 'package.json'), 'utf8')); } catch { continue; }
  const refs = [];
  const push = (v) => {
    if (typeof v === 'string' && /(^|\/)src\//.test(v) && /\.(js|cjs|mjs|ts|node)$/.test(v)) refs.push(v);
    else if (v && typeof v === 'object') for (const x of Object.values(v)) push(x);
  };
  push(pkg.main); push(pkg.module); push(pkg.exports); push(pkg.bin);
  if (refs.length === 0) continue;
  const missing = refs.filter((r) => !existsSync(join(dir, r.replace(/^\.\//, ''))));
  if (missing.length === 0) continue;
  broken++;
  console.log(`[BROKEN] ${dir}`);
  console.log(`         missing: ${missing.join(', ')}`);
  if (fix) {
    const rel = dir.slice(stage.length + 1);
    for (const r of missing) {
      const src = join(source, rel, r.replace(/^\.\//, ''));
      const dst = join(dir, r.replace(/^\.\//, ''));
      if (!existsSync(src)) { console.log(`         source missing too: ${src}`); continue; }
      cpSync(src, dst);
      console.log(`         restored ${dst}`);
    }
  }
}
console.log(broken === 0 ? '[OK] 没有 entry 指向已被删除的 src 文件' : `broken=${broken}`);
