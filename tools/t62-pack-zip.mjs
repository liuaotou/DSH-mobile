// T-62：把裁剪后的 dsh 树 + home 模板打成 assets/dsh-tree.zip。
// 自己写 zip（不用外部 7z/tar：本机上它们在这个 9 万文件目录会卡住，实测 7z 1 分钟只写 1 MB）。
// 只依赖 Node 内置 zlib；不使用 Zip64（本次 3.1 万文件 / <4GB）。
// 用法：node tools/t62-pack-zip.mjs <outZip> <inDir>
import { createWriteStream, readdirSync, readFileSync, statSync } from 'node:fs';
import { join, relative, sep } from 'node:path';
import { deflateRawSync } from 'node:zlib';

const outPath = process.argv[2] ?? 'app/android/app/src/main/assets/dsh-tree.zip';
const root = process.argv[3] ?? 'artifacts/stage';
const roots = ['dsh', 'home'];

const CRC_TABLE = (() => {
  const t = new Int32Array(256);
  for (let n = 0; n < 256; n++) {
    let c = n;
    for (let k = 0; k < 8; k++) c = c & 1 ? 0xedb88320 ^ (c >>> 1) : c >>> 1;
    t[n] = c;
  }
  return t;
})();
function crc32(buf) {
  let c = -1;
  for (let i = 0; i < buf.length; i++) c = CRC_TABLE[(c ^ buf[i]) & 0xff] ^ (c >>> 8);
  return (c ^ -1) >>> 0;
}
function dosTime(d) {
  const time = ((d.getHours() & 31) << 11) | ((d.getMinutes() & 63) << 5) | ((d.getSeconds() / 2) & 31);
  const date = (((d.getFullYear() - 1980) & 127) << 9) | (((d.getMonth() + 1) & 15) << 5) | (d.getDate() & 31);
  return { time, date };
}

const out = createWriteStream(outPath);
const write = (buf) => new Promise((res, rej) => out.write(buf, (e) => (e ? rej(e) : res())));

const central = [];
let offset = 0;
let count = 0;
let rawBytes = 0;

async function addEntry(name, entry) {
  const nameBuf = Buffer.from(name, 'utf8');
  const isDir = entry.dir;
  const data = isDir ? Buffer.alloc(0) : readFileSync(entry.path);
  rawBytes += data.length;
  const comp = isDir ? Buffer.alloc(0) : deflateRawSync(data, { level: 1 });
  const crc = isDir ? 0 : crc32(data);
  const { time, date } = dosTime(entry.mtime);
  const flags = 0x0800; // UTF-8 名字
  const method = isDir ? 0 : 8;

  const local = Buffer.alloc(30);
  local.writeUInt32LE(0x04034b50, 0);
  local.writeUInt16LE(20, 4);
  local.writeUInt16LE(flags, 6);
  local.writeUInt16LE(method, 8);
  local.writeUInt16LE(time, 10);
  local.writeUInt16LE(date, 12);
  local.writeUInt32LE(crc, 14);
  local.writeUInt32LE(comp.length, 18);
  local.writeUInt32LE(data.length, 22);
  local.writeUInt16LE(nameBuf.length, 26);
  local.writeUInt16LE(0, 28);
  await write(local);
  await write(nameBuf);
  if (comp.length) await write(comp);

  const cd = Buffer.alloc(46);
  cd.writeUInt32LE(0x02014b50, 0);
  cd.writeUInt16LE(20, 4);
  cd.writeUInt16LE(20, 6);
  cd.writeUInt16LE(flags, 8);
  cd.writeUInt16LE(method, 10);
  cd.writeUInt16LE(time, 12);
  cd.writeUInt16LE(date, 14);
  cd.writeUInt32LE(crc, 16);
  cd.writeUInt32LE(comp.length, 20);
  cd.writeUInt32LE(data.length, 24);
  cd.writeUInt16LE(nameBuf.length, 28);
  cd.writeUInt16LE(0, 30);
  cd.writeUInt16LE(0, 32);
  cd.writeUInt16LE(0, 34);
  cd.writeUInt16LE(0, 36);
  cd.writeUInt32LE(isDir ? 0x10 : 0, 38);
  cd.writeUInt32LE(offset, 42);
  central.push(Buffer.concat([cd, nameBuf]));

  offset += local.length + nameBuf.length + comp.length;
  count++;
  if (count % 3000 === 0) console.log(`[zip] ${count} entries, ${(rawBytes / 1048576).toFixed(1)} MB raw`);
}

for (const r of roots) {
  const base = join(root, r);
  // 目录本身
  await addEntry(`${r}/`, { dir: true, mtime: statSync(base).mtime });
  const stack = [base];
  while (stack.length) {
    const dir = stack.pop();
    for (const e of readdirSync(dir, { withFileTypes: true })) {
      const p = join(dir, e.name);
      const rel = relative(root, p).split(sep).join('/');
      if (e.isDirectory()) {
        stack.push(p);
        await addEntry(rel + '/', { dir: true, mtime: statSync(p).mtime });
      } else if (e.isFile()) {
        const st = statSync(p);
        await addEntry(rel, { dir: false, path: p, mtime: st.mtime });
      }
    }
  }
}

const cdBuf = Buffer.concat(central);
if (count > 65535) throw new Error(`entries ${count} > 65535，需要 Zip64；先再裁剪一层`);
await write(cdBuf);
const end = Buffer.alloc(22);
end.writeUInt32LE(0x06054b50, 0);
end.writeUInt16LE(0, 4);
end.writeUInt16LE(0, 6);
end.writeUInt16LE(count, 8);
end.writeUInt16LE(count, 10);
end.writeUInt32LE(cdBuf.length, 12);
end.writeUInt32LE(offset, 16);
end.writeUInt16LE(0, 20);
await write(end);
await new Promise((res) => out.end(res));
console.log(JSON.stringify({ entries: count, rawMB: +(rawBytes / 1048576).toFixed(1), zipBytes: offset + cdBuf.length + 22 }));
