import test from 'node:test'
import assert from 'node:assert/strict'
import { mkdtempSync, readFileSync, rmSync } from 'node:fs'
import { tmpdir } from 'node:os'
import { join } from 'node:path'

import {
  AttemptLimiter,
  DeviceStore,
  PairingCodes,
  hashToken,
  newToken,
  tokenMatches,
} from '../lib/index.js'

const MINUTE = 60 * 1000
const DAY = 24 * 60 * MINUTE

function tempFile(name = 'devices.json') {
  const dir = mkdtempSync(join(tmpdir(), 'dshm-device-auth-'))
  return { dir, file: join(dir, name) }
}

test('配对码：一次性、过期、未知码', () => {
  let now = 1_000_000
  const codes = new PairingCodes(5 * MINUTE, () => now)
  const issued = codes.issue()
  assert.match(issued.code, /^[2-9A-HJ-NP-Z]{4}-[2-9A-HJ-NP-Z]{4}$/)
  assert.equal(codes.redeem(issued.code).ok, true)
  assert.deepEqual(codes.redeem(issued.code), { ok: false, error: 'code_invalid' })

  const second = codes.issue()
  now += 5 * MINUTE + 1
  assert.deepEqual(codes.redeem(second.code), { ok: false, error: 'code_expired' })

  assert.deepEqual(codes.redeem('ZZZZ-ZZZZ'), { ok: false, error: 'code_invalid' })
})

test('配对码：连续错 5 次锁 10 分钟，正确码也拒绝', () => {
  let now = 2_000_000
  const limiter = new AttemptLimiter(5, 10 * MINUTE, () => now)
  const key = '10.0.0.9'
  for (let i = 0; i < 5; i++) limiter.fail(key)
  assert.equal(limiter.locked(key), true)
  now += 10 * MINUTE - 1
  assert.equal(limiter.locked(key), true)
  now += 2
  assert.equal(limiter.locked(key), false)

  limiter.fail(key)
  limiter.reset(key)
  assert.equal(limiter.locked(key), false)
})

test('配对成功：只落盘 sha256，串不出现明文 token', () => {
  const { dir, file } = tempFile()
  try {
    const store = new DeviceStore(file, 90, 5, () => 10 * DAY)
    const { device, token } = store.add({ name: 'Pixel', platform: 'android', appVersion: '1.0' })
    assert.match(device.deviceId, /^dev_[a-f0-9]{16}$/)
    assert.equal(token.length, 43)
    assert.equal(device.tokenHash, hashToken(token))
    assert.equal(tokenMatches(device.tokenHash, token), true)
    assert.equal(tokenMatches(device.tokenHash, token + 'x'), false)

    const raw = readFileSync(file, 'utf8')
    assert.equal(raw.includes(token), false)
    assert.equal(raw.includes(device.tokenHash), true)

    const found = store.authenticate(token)
    assert.equal(found?.deviceId, device.deviceId)
  } finally {
    rmSync(dir, { recursive: true, force: true })
  }
})

test('吊销后校验失败（路由层映射为 401）', () => {
  const { dir, file } = tempFile()
  try {
    const store = new DeviceStore(file, 90, 5, () => 10 * DAY)
    const { device, token } = store.add({ name: 'Pixel', platform: 'android', appVersion: '1.0' })
    assert.ok(store.authenticate(token))
    assert.equal(store.revoke(device.deviceId), true)
    assert.equal(store.authenticate(token), undefined)
    assert.equal(store.revoke(device.deviceId), false)
    assert.equal(store.list()[0]?.revoked, true)
  } finally {
    rmSync(dir, { recursive: true, force: true })
  }
})

test('令牌 90 天滑动过期', () => {
  const { dir, file } = tempFile()
  let now = 100 * DAY
  try {
    const store = new DeviceStore(file, 90, 5, () => now)
    const { token } = store.add({ name: 'Pixel', platform: 'android', appVersion: '1.0' })
    now += 89 * DAY
    assert.ok(store.authenticate(token), '第 89 天仍有效并续期')
    now += 89 * DAY
    assert.ok(store.authenticate(token), '滑动续期后仍有效')
    now += 91 * DAY
    assert.equal(store.authenticate(token), undefined)
  } finally {
    rmSync(dir, { recursive: true, force: true })
  }
})

test('最多 5 台，满了报 already_paired_max', () => {
  const { dir, file } = tempFile()
  try {
    const store = new DeviceStore(file, 90, 2, () => 1)
    store.add({ name: 'A', platform: 'android', appVersion: '' })
    store.add({ name: 'B', platform: 'android', appVersion: '' })
    assert.throws(() => store.add({ name: 'C', platform: 'android', appVersion: '' }), /already_paired_max/)
  } finally {
    rmSync(dir, { recursive: true, force: true })
  }
})

test('token 生成唯一且是 base64url', () => {
  const a = newToken()
  const b = newToken()
  assert.notEqual(a, b)
  assert.match(a, /^[A-Za-z0-9_-]{43}$/)
})
