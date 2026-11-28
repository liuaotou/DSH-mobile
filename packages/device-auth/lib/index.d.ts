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
export declare const name = "@dsh-mobile/device-auth";
export declare const VERSION = "0.1.0";
export type ErrorCode = 'code_invalid' | 'code_expired' | 'code_locked' | 'already_paired_max' | 'bad_request' | 'device_revoked' | 'device_expired' | 'forbidden' | 'tls_required';
export interface DeviceRecord {
    deviceId: string;
    name: string;
    platform: string;
    appVersion: string;
    tokenHash: string;
    createdAt: number;
    lastSeenAt: number;
    revoked: boolean;
    revokedAt: number | null;
}
export interface PublicDevice {
    deviceId: string;
    name: string;
    platform: string;
    appVersion: string;
    createdAt: number;
    lastSeenAt: number;
    revoked: boolean;
    revokedAt: number | null;
    expiresAt: number;
}
export declare function hashToken(token: string): string;
export declare function newToken(): string;
export declare function tokenMatches(storedHash: string, token: string): boolean;
/** 设备仓库：落盘 JSON，只有 sha256。测试可注入 now 与临时路径。 */
export declare class DeviceStore {
    readonly file: string;
    private readonly tokenTtlDays;
    private readonly maxDevices;
    private readonly now;
    private data;
    constructor(file: string, tokenTtlDays?: number, maxDevices?: number, now?: () => number);
    private load;
    private save;
    add(input: {
        name: string;
        platform: string;
        appVersion: string;
    }): {
        device: DeviceRecord;
        token: string;
    };
    /** 校验 Bearer 令牌；成功时滑动续期（lastSeenAt 最多 60 秒落一次盘）。 */
    authenticate(token: string): DeviceRecord | undefined;
    list(): PublicDevice[];
    revoke(deviceId: string): boolean;
}
/** 一次性 pairingCode：5 分钟、用后即焚、只放内存。 */
export declare class PairingCodes {
    private readonly ttlMs;
    private readonly now;
    private readonly entries;
    constructor(ttlMs?: number, now?: () => number);
    issue(): {
        code: string;
        expiresAt: number;
    };
    /** 只检查不消费：用于「先建设备、成功后再烧码」，避免限额失败把码浪费掉。 */
    check(input: string): {
        ok: true;
    } | {
        ok: false;
        error: 'code_invalid' | 'code_expired';
    };
    consume(input: string): void;
    redeem(input: string): {
        ok: true;
    } | {
        ok: false;
        error: 'code_invalid' | 'code_expired';
    };
    size(): number;
}
/** 按客户端地址限速：连续 5 次失败锁 10 分钟。 */
export declare class AttemptLimiter {
    private readonly maxFailures;
    private readonly lockoutMs;
    private readonly now;
    private readonly state;
    constructor(maxFailures?: number, lockoutMs?: number, now?: () => number);
    locked(key: string): boolean;
    fail(key: string): void;
    reset(key: string): void;
}
export interface DeviceAuthConfig {
    maxDevices?: number;
    tokenTtlDays?: number;
    codeTtlMs?: number;
    maxFailures?: number;
    lockoutMs?: number;
    /** 开发期允许明文 HTTP 配对（默认 true）；T-38 收紧为 false。 */
    allowInsecure?: boolean;
    devicesFile?: string;
}
export interface DeviceAuthService {
    issuePairCode(): {
        code: string;
        expiresAt: number;
    };
    listDevices(): PublicDevice[];
    revokeDevice(deviceId: string): boolean;
    authenticate(req: any): DeviceRecord | undefined;
}
/**
 * Cordis 插件入口。与 android-sandbox 同款：真实目录随 profile 发布。
 */
export declare function apply(ctx: any, config?: DeviceAuthConfig): DeviceAuthService;
