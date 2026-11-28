/**
 * @dsh-mobile/device-auth —— Host 侧设备配对与设备令牌（T-34）。
 *
 * 解决什么问题：
 *   dsh 的 `?token=` 是「进程启动令牌」，Host 一重启就换一把；手机每次都要重新扫码。
 *   这个插件给手机发一把 **长期设备令牌**（90 天、滑动续期、可吊销），并用它换一条
 *   当次进程的登录 URL（`/pair/session`），手机据此重新建立登录 cookie，不用再扫。
 *
 * 协议（docs/03 §1.4）：
 *   POST   /pair                     { code, deviceName, platform, appVersion }
 *                                    → { deviceId, token, hostName, hostVersion, loginUrl }
 *   POST   /pair/session             Bearer → { url, deviceId, expiresAt }（Host 重启后免扫）
 *   POST   /pair/code                loopback only → { code, expiresAt }（配对页/薄壳生成二维码用）
 *   GET    /pair/me                  Bearer → 当前设备信息（也用于验证吊销后 401）
 *   GET    /pair/devices             loopback 或 Bearer → 设备列表（不含 token）
 *   DELETE /pair/devices/<deviceId>  loopback 或 Bearer → 吊销
 *
 * 数据：
 *   `$DSH_HOME/devices.json`，只存 `sha256(token)`，不存明文；pairingCode 只放内存（重启失效）。
 *
 * 安全边界：
 *   - 令牌 32 字节随机 base64url；比较用常量时间；
 *   - 同一客户端连续错 5 次锁 10 分钟；code 5 分钟、用后即焚；
 *   - 非 loopback 默认要求 TLS（`allowInsecure: true` 仅为开发期，T-38 会收紧）；
 *   - 吊销立即生效（校验不走缓存，只有 lastSeenAt 落盘做 60 秒节流）。
 *
 * 零依赖（只用 node 内置），和 android-sandbox / mode-control 同款发布方式。
 */
import { createHash, randomBytes, timingSafeEqual } from 'node:crypto';
import { chmodSync, existsSync, mkdirSync, readFileSync, renameSync, writeFileSync } from 'node:fs';
import { homedir, hostname } from 'node:os';
import { dirname, join } from 'node:path';
export const name = '@dsh-mobile/device-auth';
export const VERSION = '0.1.0';
const DAY_MS = 24 * 60 * 60 * 1000;
const MINUTE_MS = 60 * 1000;
const HASH_RE = /^[a-f0-9]{64}$/;
export function hashToken(token) {
    return createHash('sha256').update(token, 'utf8').digest('hex');
}
export function newToken() {
    return randomBytes(32).toString('base64url');
}
export function tokenMatches(storedHash, token) {
    if (!HASH_RE.test(storedHash) || token.length === 0)
        return false;
    const a = Buffer.from(storedHash, 'utf8');
    const b = Buffer.from(hashToken(token), 'utf8');
    return a.length === b.length && timingSafeEqual(a, b);
}
/** 设备仓库：落盘 JSON，只有 sha256。测试可注入 now 与临时路径。 */
export class DeviceStore {
    file;
    tokenTtlDays;
    maxDevices;
    now;
    data;
    constructor(file, tokenTtlDays = 90, maxDevices = 5, now = Date.now) {
        this.file = file;
        this.tokenTtlDays = tokenTtlDays;
        this.maxDevices = maxDevices;
        this.now = now;
    }
    load() {
        if (this.data !== undefined)
            return this.data;
        try {
            if (!existsSync(this.file)) {
                this.data = { version: 1, devices: [] };
                return this.data;
            }
            const parsed = JSON.parse(readFileSync(this.file, 'utf8'));
            if (parsed?.version !== 1 || !Array.isArray(parsed.devices))
                throw new Error('bad devices.json');
            this.data = { version: 1, devices: parsed.devices.filter((d) => d && typeof d.tokenHash === 'string') };
        }
        catch {
            this.data = { version: 1, devices: [] };
        }
        return this.data;
    }
    save() {
        const data = this.load();
        const dir = dirname(this.file);
        mkdirSync(dir, { recursive: true });
        const tmp = `${this.file}.tmp-${process.pid}`;
        writeFileSync(tmp, JSON.stringify(data, null, 2), { encoding: 'utf8', mode: 0o600 });
        renameSync(tmp, this.file);
        try {
            chmodSync(this.file, 0o600);
        }
        catch {
            // Windows 上 chmod 无意义；Android 上失败也不影响可用性
        }
    }
    add(input) {
        const data = this.load();
        const active = data.devices.filter((d) => !d.revoked).length;
        if (active >= this.maxDevices)
            throw new Error('already_paired_max');
        const token = newToken();
        const at = this.now();
        const device = {
            deviceId: `dev_${randomBytes(8).toString('hex')}`,
            name: input.name.slice(0, 80) || 'Android device',
            platform: input.platform.slice(0, 32) || 'android',
            appVersion: input.appVersion.slice(0, 32),
            tokenHash: hashToken(token),
            createdAt: at,
            lastSeenAt: at,
            revoked: false,
            revokedAt: null,
        };
        data.devices.push(device);
        this.save();
        return { device, token };
    }
    /** 校验 Bearer 令牌；成功时滑动续期（lastSeenAt 最多 60 秒落一次盘）。 */
    authenticate(token) {
        if (token.length === 0)
            return undefined;
        const data = this.load();
        const device = data.devices.find((d) => tokenMatches(d.tokenHash, token));
        if (device === undefined || device.revoked)
            return undefined;
        const at = this.now();
        if (at - device.lastSeenAt > this.tokenTtlDays * DAY_MS)
            return undefined;
        if (at - device.lastSeenAt >= MINUTE_MS) {
            device.lastSeenAt = at;
            this.save();
        }
        return device;
    }
    list() {
        const ttl = this.tokenTtlDays * DAY_MS;
        return this.load()
            .devices.map((d) => ({
            deviceId: d.deviceId,
            name: d.name,
            platform: d.platform,
            appVersion: d.appVersion,
            createdAt: d.createdAt,
            lastSeenAt: d.lastSeenAt,
            revoked: d.revoked,
            revokedAt: d.revokedAt,
            expiresAt: d.lastSeenAt + ttl,
        }))
            .sort((a, b) => b.createdAt - a.createdAt);
    }
    revoke(deviceId) {
        const data = this.load();
        const device = data.devices.find((d) => d.deviceId === deviceId);
        if (device === undefined || device.revoked)
            return false;
        device.revoked = true;
        device.revokedAt = this.now();
        this.save();
        return true;
    }
}
/** 一次性 pairingCode：5 分钟、用后即焚、只放内存。 */
export class PairingCodes {
    ttlMs;
    now;
    entries = new Map();
    constructor(ttlMs = 5 * MINUTE_MS, now = Date.now) {
        this.ttlMs = ttlMs;
        this.now = now;
    }
    issue() {
        const at = this.now();
        for (const [code, entry] of this.entries)
            if (entry.expiresAt <= at)
                this.entries.delete(code);
        let code = '';
        do {
            code = randomCode();
        } while (this.entries.has(code));
        const expiresAt = at + this.ttlMs;
        this.entries.set(code, { code, expiresAt });
        return { code, expiresAt };
    }
    /** 只检查不消费：用于「先建设备、成功后再烧码」，避免限额失败把码浪费掉。 */
    check(input) {
        const code = input.trim().toUpperCase();
        const entry = this.entries.get(code);
        if (entry === undefined)
            return { ok: false, error: 'code_invalid' };
        if (entry.expiresAt <= this.now()) {
            this.entries.delete(code);
            return { ok: false, error: 'code_expired' };
        }
        return { ok: true };
    }
    consume(input) {
        this.entries.delete(input.trim().toUpperCase());
    }
    redeem(input) {
        const checked = this.check(input);
        if (!checked.ok)
            return checked;
        this.consume(input);
        return { ok: true };
    }
    size() {
        return this.entries.size;
    }
}
/** 按客户端地址限速：连续 5 次失败锁 10 分钟。 */
export class AttemptLimiter {
    maxFailures;
    lockoutMs;
    now;
    state = new Map();
    constructor(maxFailures = 5, lockoutMs = 10 * MINUTE_MS, now = Date.now) {
        this.maxFailures = maxFailures;
        this.lockoutMs = lockoutMs;
        this.now = now;
    }
    locked(key) {
        const s = this.state.get(key);
        if (s === undefined || s.lockedUntil === 0)
            return false;
        if (s.lockedUntil > this.now())
            return true;
        this.state.delete(key);
        return false;
    }
    fail(key) {
        const s = this.state.get(key) ?? { failures: 0, lockedUntil: 0 };
        s.failures += 1;
        if (s.failures >= this.maxFailures)
            s.lockedUntil = this.now() + this.lockoutMs;
        this.state.set(key, s);
    }
    reset(key) {
        this.state.delete(key);
    }
}
function randomCode() {
    const alphabet = '23456789ABCDEFGHJKLMNPQRSTUVWXYZ';
    const bytes = randomBytes(8);
    let out = '';
    for (let i = 0; i < 8; i++) {
        if (i === 4)
            out += '-';
        out += alphabet[bytes[i] % alphabet.length];
    }
    return out;
}
// ---------------------------------------------------------------- HTTP
function sendJson(res, status, body) {
    const text = JSON.stringify(body);
    res.statusCode = status;
    res.setHeader('content-type', 'application/json; charset=utf-8');
    res.setHeader('cache-control', 'no-store');
    res.setHeader('content-length', Buffer.byteLength(text));
    res.end(text);
}
function fail(res, status, error, extra = {}) {
    sendJson(res, status, { error, ...extra });
}
function remoteAddress(req) {
    return String(req.socket?.remoteAddress ?? '');
}
function isLoopback(req) {
    const addr = remoteAddress(req);
    return addr === '127.0.0.1' || addr === '::1' || addr === '::ffff:127.0.0.1';
}
function isSecure(req) {
    if (req.socket?.encrypted === true)
        return true;
    const proto = String(req.headers?.['x-forwarded-proto'] ?? '').split(',')[0]?.trim().toLowerCase();
    return proto === 'https';
}
function bearer(req) {
    const raw = req.headers?.authorization;
    if (typeof raw !== 'string')
        return undefined;
    const match = /^Bearer\s+(.+)$/i.exec(raw.trim());
    return match?.[1]?.trim();
}
const MAX_BODY_BYTES = 8 * 1024;
function readJson(req) {
    return new Promise((resolve, reject) => {
        const chunks = [];
        let size = 0;
        req.on('data', (chunk) => {
            size += chunk.length;
            if (size > MAX_BODY_BYTES) {
                reject(new Error('body too large'));
                req.destroy();
                return;
            }
            chunks.push(chunk);
        });
        req.on('end', () => {
            if (chunks.length === 0)
                return resolve({});
            try {
                resolve(JSON.parse(Buffer.concat(chunks).toString('utf8')));
            }
            catch {
                reject(new Error('invalid json'));
            }
        });
        req.on('error', reject);
    });
}
function baseUrl(req, webServer) {
    const protocol = webServer.protocol ?? 'http:';
    const host = webServer.host;
    const port = webServer.port;
    const defaultPort = (protocol === 'https:' && port === 443) || (protocol === 'http:' && port === 80);
    return `${protocol}//${host}${defaultPort ? '' : `:${port}`}`;
}
function defaultDevicesFile() {
    // 实验/测试可指到工作区，避免往用户真实 .dsh 写设备；生产默认 DSH_HOME。
    if (process.env.DSHM_DEVICES_FILE)
        return process.env.DSHM_DEVICES_FILE;
    const home = process.env.DSH_HOME ?? join(homedir(), '.dsh');
    return join(home, 'devices.json');
}
/**
 * Cordis 插件入口。与 android-sandbox 同款：真实目录随 profile 发布。
 */
export function apply(ctx, config = {}) {
    const store = new DeviceStore(config.devicesFile ?? defaultDevicesFile(), config.tokenTtlDays ?? 90, config.maxDevices ?? 5);
    const codes = new PairingCodes(config.codeTtlMs ?? 5 * MINUTE_MS);
    const limiter = new AttemptLimiter(config.maxFailures ?? 5, config.lockoutMs ?? 10 * MINUTE_MS);
    const allowInsecure = config.allowInsecure ?? true;
    const service = {
        issuePairCode: () => codes.issue(),
        listDevices: () => store.list(),
        revokeDevice: (deviceId) => store.revoke(deviceId),
        authenticate: (req) => {
            const token = bearer(req);
            return token === undefined ? undefined : store.authenticate(token);
        },
    };
    ctx.provide?.('deviceAuth', service);
    if (config.allowInsecure !== false) {
        ctx.logger?.warn?.('device-auth: allowInsecure=true（开发期）。正式使用请走 TLS（T-38 后默认关闭）');
    }
    ctx.inject(['webServer', 'connection'], (scope) => {
        const register = (path, kind, handler) => scope.effect(() => scope.webServer.register({ kind, path, handler }), `device-auth: ${kind} ${path}`);
        const guardTransport = (req, res) => {
            if (allowInsecure || isLoopback(req) || isSecure(req))
                return true;
            fail(res, 426, 'tls_required');
            return false;
        };
        register('/pair/code', 'exact', (req, res) => {
            if (!isLoopback(req))
                return fail(res, 403, 'forbidden');
            if (req.method !== 'POST') {
                res.setHeader('allow', 'POST');
                return fail(res, 405, 'bad_request');
            }
            const issued = codes.issue();
            sendJson(res, 200, { code: issued.code, expiresAt: issued.expiresAt });
        });
        register('/pair', 'exact', (req, res) => {
            if (req.method !== 'POST') {
                res.setHeader('allow', 'POST');
                return fail(res, 405, 'bad_request');
            }
            if (!guardTransport(req, res))
                return;
            void (async () => {
                try {
                    const body = await readJson(req);
                    const code = typeof body.code === 'string' ? body.code : '';
                    const key = remoteAddress(req);
                    if (limiter.locked(key))
                        return fail(res, 429, 'code_locked');
                    const redeemed = codes.check(code);
                    if (!redeemed.ok) {
                        limiter.fail(key);
                        const status = redeemed.error === 'code_expired' ? 410 : 400;
                        return fail(res, status, redeemed.error);
                    }
                    const deviceName = typeof body.deviceName === 'string' ? body.deviceName : 'Android device';
                    const platform = typeof body.platform === 'string' ? body.platform : 'android';
                    const appVersion = typeof body.appVersion === 'string' ? body.appVersion : '';
                    let created;
                    try {
                        created = store.add({ name: deviceName, platform, appVersion });
                    }
                    catch (error) {
                        if (error instanceof Error && error.message === 'already_paired_max') {
                            return fail(res, 409, 'already_paired_max');
                        }
                        throw error;
                    }
                    // 设备建成功后才烧码：限额失败时配对码还能继续用（直到过期）。
                    codes.consume(code);
                    limiter.reset(key);
                    sendJson(res, 200, {
                        deviceId: created.device.deviceId,
                        token: created.token,
                        hostName: hostname(),
                        hostVersion: process.env.DSH_VERSION ?? 'unknown',
                        loginUrl: scope.connection?.authenticatedUrl?.(baseUrl(req, scope.webServer)) ?? undefined,
                    });
                }
                catch (error) {
                    scope.logger?.warn?.(error instanceof Error ? error : new Error(String(error)));
                    fail(res, 400, 'bad_request');
                }
            })();
        });
        register('/pair/session', 'exact', (req, res) => {
            if (req.method !== 'POST') {
                res.setHeader('allow', 'POST');
                return fail(res, 405, 'bad_request');
            }
            if (!guardTransport(req, res))
                return;
            const device = service.authenticate(req);
            if (device === undefined)
                return fail(res, 401, 'device_revoked');
            sendJson(res, 200, {
                deviceId: device.deviceId,
                url: scope.connection?.authenticatedUrl?.(baseUrl(req, scope.webServer)) ?? undefined,
                expiresAt: device.lastSeenAt + (config.tokenTtlDays ?? 90) * DAY_MS,
            });
        });
        register('/pair/me', 'exact', (req, res) => {
            if (req.method !== 'GET') {
                res.setHeader('allow', 'GET');
                return fail(res, 405, 'bad_request');
            }
            if (!guardTransport(req, res))
                return;
            const device = service.authenticate(req);
            if (device === undefined)
                return fail(res, 401, 'device_revoked');
            sendJson(res, 200, {
                deviceId: device.deviceId,
                name: device.name,
                platform: device.platform,
                appVersion: device.appVersion,
                createdAt: device.createdAt,
                lastSeenAt: device.lastSeenAt,
            });
        });
        register('/pair/devices', 'prefix', (req, res) => {
            const path = String(req.url ?? '/').split('?')[0] ?? '/';
            const suffix = path.startsWith('/pair/devices/') ? path.slice('/pair/devices/'.length) : '';
            const allowed = isLoopback(req) || service.authenticate(req) !== undefined;
            if (!allowed)
                return fail(res, 401, 'device_revoked');
            if (req.method === 'GET' && suffix === '') {
                sendJson(res, 200, { devices: store.list() });
                return;
            }
            if (req.method === 'DELETE' && suffix !== '') {
                const id = decodeURIComponent(suffix);
                if (!store.revoke(id))
                    return fail(res, 404, 'device_revoked');
                sendJson(res, 200, { ok: true, deviceId: id });
                return;
            }
            if (req.method !== 'GET' && req.method !== 'DELETE') {
                res.setHeader('allow', 'GET, DELETE');
            }
            fail(res, 405, 'bad_request');
        });
    });
    return service;
}
