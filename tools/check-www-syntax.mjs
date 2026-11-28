// 检查 app/www/*.html 里内联 <script> 的语法（本机模式按钮那次就是被一个折断的换行整段干掉，
// 页面能显示、按钮却完全没反应）。用法：node tools/check-www-syntax.mjs
import { readFileSync, readdirSync } from 'node:fs';
import { join } from 'node:path';

const dir = 'app/www';
let bad = 0;
for (const name of readdirSync(dir).filter((f) => f.endsWith('.html'))) {
  const html = readFileSync(join(dir, name), 'utf8');
  const scripts = [...html.matchAll(/<script>([\s\S]*?)<\/script>/g)];
  scripts.forEach((m, i) => {
    try {
      new Function(m[1]);
      console.log(`[OK] ${name} script#${i} (${m[1].length} chars)`);
    } catch (e) {
      bad++;
      console.log(`[SYNTAX ERROR] ${name} script#${i}: ${e.message}`);
    }
  });
}
process.exit(bad === 0 ? 0 : 1);
