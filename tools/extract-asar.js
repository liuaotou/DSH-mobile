#!/usr/bin/env node
/**
 * extract-asar.js — 把 Electron 的 app.asar 解包成可读源码。
 *
 * 用法：
 *   node tools/extract-asar.js
 *   node tools/extract-asar.js -Asar "D:\dsh\resources\app.asar" -Out "artifacts\src"
 *
 * 说明：
 *   - asar 头部是「pickle 格式」：偏移 12 处是 header JSON 的长度，JSON 从偏移 16 开始。
 *   - 标了 `unpacked: true` 的条目（原生模块）实际在 app.asar.unpacked 目录，
 *     本脚本跳过它们——它们不是缺失，别当成错误。
 *   - 只读操作：不会修改原 asar。
 */

import fs from 'node:fs';
import path from 'node:path';
import process from 'node:process';

function parseArgs(argv) {
  const out = {
    asar: 'D:\\dsh\\resources\\app.asar',
    out: path.resolve('artifacts', 'src'),
  };
  for (let i = 0; i < argv.length; i++) {
    const a = argv[i];
    if ((a === '-Asar' || a === '--asar') && argv[i + 1]) out.asar = argv[++i];
    else if ((a === '-Out' || a === '--out') && argv[i + 1]) out.out = path.resolve(argv[++i]);
    else if (a === '-h' || a === '--help') {
      console.log('usage: node tools/extract-asar.js [-Asar <app.asar>] [-Out <dir>]');
      process.exit(0);
    }
  }
  return out;
}

const { asar, out } = parseArgs(process.argv.slice(2));

if (!fs.existsSync(asar)) {
  console.error(`ERROR: asar not found: ${asar}`);
  process.exit(1);
}

const fd = fs.openSync(asar, 'r');
const head = Buffer.alloc(16);
fs.readSync(fd, head, 0, 16, 0);
const headerSize = head.readUInt32LE(12);
if (headerSize <= 0 || headerSize > 64 * 1024 * 1024) {
  console.error(`ERROR: bad asar header size: ${headerSize}`);
  process.exit(1);
}
const headerBuf = Buffer.alloc(headerSize);
fs.readSync(fd, headerBuf, 0, headerSize, 16);
const header = JSON.parse(headerBuf.toString('utf8'));
const baseOffset = 16 + headerSize;

let files = 0;
let skipped = 0;

function walk(node, rel) {
  if (node.files) {
    for (const [name, child] of Object.entries(node.files)) {
      walk(child, rel ? `${rel}/${name}` : name);
    }
    return;
  }
  if (node.unpacked) { skipped++; return; }
  if (node.link) return;

  const dest = path.join(out, rel);
  fs.mkdirSync(path.dirname(dest), { recursive: true });

  const size = node.size || 0;
  const start = Number(node.offset) + baseOffset;
  const outFd = fs.openSync(dest, 'w');
  const CHUNK = 1024 * 1024;
  let done = 0;
  while (done < size) {
    const len = Math.min(CHUNK, size - done);
    const buf = Buffer.alloc(len);
    fs.readSync(fd, buf, 0, len, start + done);
    fs.writeSync(outFd, buf);
    done += len;
  }
  fs.closeSync(outFd);
  files++;
}

walk(header, '');
fs.closeSync(fd);

console.log(`DONE: extracted ${files} files, skipped ${skipped} unpacked entries`);
console.log(`OUT: ${out}`);
console.log(`TIP: key file: ${path.join(out, 'dsh', 'node_modules', '@deepseek-ai', 'dsh-web-app', 'cordis.patch.yml')}`);
