/**
 * generate.mjs —— 生成 dsh 内建 TLS 用的自签证书（含 SAN：IP + DNS）。
 *
 * 输出（默认 artifacts\certs\）：
 *   dsh-dev-cert.pem  —— 证书链（只有一张自签证书）
 *   dsh-dev-key.pem   —— 未加密私钥
 *   dsh-dev-root.pem  —— 同一张证书，给手机「安装 CA 证书」用
 *
 * 用法：node generate.mjs --ip 10.211.105.190 --dns dsh.local --days 825 --out <dir>
 * 依据：dsh web --tls-cert/--tls-key 需要 PEM 证书链与未加密私钥（dsh web --help 输出）。
 */
import { writeFileSync, mkdirSync } from 'node:fs'
import { resolve, join } from 'node:path'
import { fileURLToPath } from 'node:url'
import selfsigned from 'selfsigned'

const here = resolve(fileURLToPath(import.meta.url), '..')
const workspaceRoot = resolve(here, '..', '..')

const args = process.argv.slice(2)
const opt = (name, fallback) => {
  const i = args.indexOf(`--${name}`)
  return i >= 0 && args[i + 1] ? args[i + 1] : fallback
}

const ip = opt('ip', '127.0.0.1')
const dns = opt('dns', 'dsh.local')
const days = Number(opt('days', '825'))
const outDir = resolve(opt('out', join(workspaceRoot, 'artifacts', 'certs')))

const attrs = [{ name: 'commonName', value: ip }]
const extensions = [
  { name: 'basicConstraints', cA: true },
  { name: 'keyUsage', digitalSignature: true, keyEncipherment: true, keyCertSign: true },
  { name: 'extKeyUsage', serverAuth: true },
  {
    name: 'subjectAltName',
    altNames: [
      { type: 7, ip },
      ...(dns ? [{ type: 2, value: dns }] : []),
    ],
  },
]

const pems = await selfsigned.generate(attrs, {
  days,
  keySize: 2048,
  algorithm: 'sha256',
  extensions,
})

mkdirSync(outDir, { recursive: true })
writeFileSync(join(outDir, 'dsh-dev-cert.pem'), pems.cert, 'utf8')
writeFileSync(join(outDir, 'dsh-dev-key.pem'), pems.private, 'utf8')
writeFileSync(join(outDir, 'dsh-dev-root.pem'), pems.cert, 'utf8')

console.log(`[ok] 证书已生成：${outDir}`)
console.log(`     SAN: IP ${ip}${dns ? `, DNS ${dns}` : ''}`)
console.log(`     有效期: ${days} 天`)
console.log('     dsh 启动参数：')
console.log(`       --tls-cert "${join(outDir, 'dsh-dev-cert.pem')}" --tls-key "${join(outDir, 'dsh-dev-key.pem')}"`)
console.log('     手机安装用：artifacts\\certs\\dsh-dev-root.pem（设置 → 安全 → 安装 CA 证书）')
