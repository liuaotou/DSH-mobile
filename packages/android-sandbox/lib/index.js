/**
 * @dsh-mobile/android-sandbox —— Android 上的「软围栏」sandbox provider。
 *
 * 解决什么问题：
 *   1. Android 没有 bwrap / Landlock，`dsh-sandbox-local` 的平台表里没有 android，
 *      workspace-write 下每条命令都会抛 `SandboxUnavailableError`（命令根本跑不了）。
 *   2. 之前用 `DSH_PERMISSION_MODE=danger-full-access` 绕过去，代价是命令和文件都没有边界。
 *   3. 这个插件把 `ctx.sandbox` 换成一个「检查式」provider：允许命令跑，但在执行前
 *      分析命令文本，越界/危险的操作直接拒绝，并给模型一段能理解的原因。
 *
 * 它不是内核沙箱（这一点必须诚实）：
 *   - 静态分析挡的是「模型手滑」和「提示词被骗」，挡不住刻意绕过
 *     （`python -c`、变量拼接、base64 解码执行等）。
 *   - 只做命令层；文件层由 `dsh-fs-sandbox` 在 workspace-write 下自己围栏。
 *
 * 给模型的两层提示：
 *   - 系统提示（静态）：这是 Android 手机、工作区在哪、什么会被拒、没有 pty/Office；
 *   - 运行时上下文（动态）：当前工作区、最近被拒记录。
 *   - 拒绝时 stderr 里带 `dshm-sandbox: denied:` 签名，dsh 会追加标准的
 *     `[sandbox: file access denied under <mode> mode]` 和升级提示，模型据此自我纠正。
 *
 * 零依赖：不 import 任何 @deepseek-ai 包，避免 profile 与安装目录的模块解析问题。
 */
import { isAbsolute, resolve, sep } from 'node:path';
export const name = '@dsh-mobile/android-sandbox';
/** 被拒时写进 stderr 的签名（dsh 用它把「策略拒绝」和「命令失败」区分开）。 */
export const DENIAL_SIGNATURE = 'dshm-sandbox: denied';
/** 永远拒绝的命令（与 mode 无关）。 */
const FORBIDDEN = [
    { rule: 'filesystem-format', re: /\b(mkfs(\.\w+)?|mke2fs|fdisk|parted|wipefs)\b/ },
    { rule: 'reboot-or-shutdown', re: /\b(reboot|shutdown|poweroff|halt)\b/ },
    { rule: 'mount-or-umount', re: /\b(mount|umount)\b/ },
    { rule: 'privilege-escalation', re: /(^|[\s;|&])(su|sudo)([\s;|&]|$)/ },
    { rule: 'android-system-settings', re: /(^|[\s;|&])(setprop|settings|svc|pm|am|content)([\s;|&]|$)/ },
    { rule: 'device-node-write', re: /\bdd\b[^;|&]*\bof=\/(dev|sys|proc)\b/ },
    { rule: 'root-wipe', re: /(^|[\s;|&])rm\s+(-[a-zA-Z-]+\s+)*\/(\s|$)/ },
];
/** 可能写文件的命令：只检查它们的绝对路径参数。 */
const WRITE_COMMANDS = new Set([
    'rm', 'rmdir', 'mv', 'cp', 'mkdir', 'touch', 'chmod', 'chown', 'chgrp',
    'ln', 'tee', 'truncate', 'shred', 'install', 'unlink', 'dd', 'sed',
]);
/** 最近被拒记录（给运行时上下文用，最多 5 条）。 */
const recentDenials = [];
function recordDenial(deny) {
    recentDenials.push({ rule: deny.rule, path: deny.path, at: Date.now() });
    if (recentDenials.length > 5)
        recentDenials.shift();
}
function shQuote(text) {
    return `'${text.replace(/'/g, `'\\''`)}'`;
}
/** 极简分词：按空白切，保留引号里的内容（够做路径检查用）。 */
function tokenize(input) {
    const out = [];
    let current = '';
    let quote = null;
    for (const ch of input) {
        if (quote) {
            if (ch === quote)
                quote = null;
            else
                current += ch;
            continue;
        }
        if (ch === '"' || ch === "'") {
            quote = ch;
            continue;
        }
        if (/\s/.test(ch)) {
            if (current) {
                out.push(current);
                current = '';
            }
            continue;
        }
        current += ch;
    }
    if (current)
        out.push(current);
    return out;
}
function normalize(path) {
    try {
        return resolve(path);
    }
    catch {
        return path;
    }
}
function isUnder(root, target) {
    const r = normalize(root);
    const t = normalize(target);
    return t === r || t.startsWith(r.endsWith(sep) ? r : r + sep);
}
/** 允许写的位置：工作区 + 额外可写根 + 临时目录。 */
function allowedWriteRoots(policy) {
    const roots = [policy.workspaceRoot, ...(policy.additionalWritableRoots ?? [])];
    for (const dir of [process.env.TMPDIR, process.env.TMP, process.env.TEMP]) {
        if (dir && isAbsolute(dir))
            roots.push(dir);
    }
    return roots.map(normalize);
}
const DEVICE_SINKS = new Set(['/dev/null', '/dev/stdout', '/dev/stderr', '/dev/tty']);
/** 找出命令里会被写的绝对路径。 */
export function findWriteTargets(command) {
    const targets = [];
    // 重定向：> /x、>> /x、2> /x、&> /x（`>>?` = 一个或两个 `>`）
    for (const m of command.matchAll(/(?:^|[^0-9>&])>>?\s*([^\s;|&<>()"']+)/g)) {
        const value = m[1];
        if (isAbsolute(value))
            targets.push(value);
    }
    // dd of=/x
    for (const m of command.matchAll(/\bof=([^\s;|&"']+)/g)) {
        if (isAbsolute(m[1]))
            targets.push(m[1]);
    }
    // 写类命令的绝对路径参数
    for (const m of command.matchAll(/(?:^|[;|&\n]|\bthen\s|\bdo\s)\s*([a-z][\w.-]*)([^;|&\n]*)/g)) {
        const cmd = m[1];
        if (!WRITE_COMMANDS.has(cmd))
            continue;
        const args = tokenize(m[2] ?? '');
        if (cmd === 'sed' && !args.some((a) => a === '-i' || a.startsWith('--in-place')))
            continue;
        if (cmd === 'cp' || cmd === 'mv' || cmd === 'ln' || cmd === 'install') {
            const last = args[args.length - 1];
            if (last && isAbsolute(last))
                targets.push(last);
            continue;
        }
        for (const arg of args) {
            if (isAbsolute(arg))
                targets.push(arg);
        }
    }
    return [...new Set(targets)];
}
/** read-only 模式用：命令里有没有「想写」的迹象（不看路径，相对路径也算）。 */
export function hasWriteIntent(command) {
    if (/(?:^|[^0-9>&])>>?\s*\S/.test(command))
        return true;
    if (/\bof=\S/.test(command))
        return true;
    for (const m of command.matchAll(/(?:^|[;|&\n]|\bthen\s|\bdo\s)\s*([a-z][\w.-]*)/g)) {
        const cmd = m[1];
        if (!WRITE_COMMANDS.has(cmd))
            continue;
        if (cmd === 'sed' && !/\bsed\b[^;|&\n]*\s-i/.test(command))
            continue;
        return true;
    }
    return false;
}
/**
 * 分析一条命令：返回拒绝原因，或 null（放行）。
 * 导出的目的是单测：不依赖宿主就能验证规则。
 */
export function analyzeCommand(command, policy) {
    for (const item of FORBIDDEN) {
        if (item.re.test(command))
            return { rule: item.rule };
    }
    if (policy.mode === 'danger-full-access')
        return null;
    if (policy.mode === 'read-only') {
        if (!hasWriteIntent(command))
            return null;
        const targets = findWriteTargets(command);
        return { rule: 'read-only-write', path: targets[0] };
    }
    const targets = findWriteTargets(command);
    const roots = allowedWriteRoots(policy);
    for (const target of targets) {
        if (DEVICE_SINKS.has(target))
            continue;
        if (!roots.some((root) => isUnder(root, target))) {
            return { rule: 'outside-workspace', path: target };
        }
    }
    return null;
}
function denyArgv(deny, policy) {
    const parts = [
        `${DENIAL_SIGNATURE}: rule=${deny.rule}`,
        deny.path ? `path=${deny.path}` : '',
        `workspace=${policy.workspaceRoot}`,
        `mode=${policy.mode}`,
        'hint=use a path inside the workspace, or retry the same command once with sandbox_permissions (wider mode) + a justification; the user will be asked to approve',
    ].filter(Boolean);
    const script = `printf '%s\\n' ${shQuote(parts.join('; '))} >&2; exit 126`;
    return ['bash', '-c', script];
}
function createSandbox() {
    return {
        async confine(argv, policy, signal) {
            signal?.throwIfAborted?.();
            const base = {
                argv,
                enforcement: 'partial',
                denialSignatures: [DENIAL_SIGNATURE],
                runnerFailureRules: [],
            };
            if (policy.mode === 'danger-full-access')
                return { ...base, enforcement: 'full' };
            const command = argv.length >= 3 && argv[1] === '-c' ? argv[2] : argv.join(' ');
            const deny = analyzeCommand(command, policy);
            if (deny === null)
                return base;
            recordDenial(deny);
            return { ...base, argv: denyArgv(deny, policy) };
        },
    };
}
function sectionText(policy) {
    return [
        '## Mobile environment (Android)',
        'You are running inside the DSH Android app (local mode), not on a desktop Linux/macOS machine.',
        `- Workspace (the only writable root): ${policy.workspaceRoot}`,
        "- Commands run as the app's own Android user. There is no kernel sandbox on Android (no bwrap/Landlock); a command fence checks each command before it runs.",
        '- Refused automatically: writes outside the workspace (redirections, cp/mv/rm/tee/mkdir/... targets), filesystem formatting, reboot/shutdown, mount/umount, su/sudo, and Android system commands (pm/am/settings/setprop/svc/content).',
        '- When a command is refused, stderr starts with `dshm-sandbox: denied:` and names the rule and path. Adapt with a workspace path, or retry the exact command once with sandbox_permissions + a justification (the user is asked to approve).',
        '- No pty: interactive programs (vim, top, ssh, python REPL, npm init) are unavailable. Use non-interactive forms (`top -b -n 1`, `ssh -o BatchMode=yes`, `-y` flags, scripts).',
        '- Office: docx/xlsx/pptx preview works via the host office-kit (open the file in the file browser). To convert/render with office_convert / office_render / office_recalculate, first load the `office` skill (or office-docx / office-xlsx / office-pptx) with the skill tool; those tools are declared from the next step.',
        "- Files and sessions live in the app's private storage; uninstalling the app deletes them. Do not assume any cloud backup.",
    ].join('\n');
}
function contextText(policy, startedAt) {
    const minutes = Math.max(0, Math.round((Date.now() - startedAt) / 60000));
    const recent = recentDenials
        .slice(-3)
        .map((d) => `${d.rule}${d.path ? `(${d.path})` : ''}`)
        .join(', ');
    return [
        '## Current mobile runtime',
        `- mode: ${policy.mode}; workspace: ${policy.workspaceRoot}`,
        `- host uptime: ${minutes} min; terminal: unavailable` ,
        recent ? `- recent sandbox refusals: ${recent}` : '- no sandbox refusals so far this run',
    ].join('\n');
}
/**
 * Cordis 插件入口。
 *
 * 用 `ctx.provide('sandbox', …)` 顶替 `dsh-sandbox-local`（profile 里原行 disabled），
 * 再往 systemPrompt 里加一节静态说明 + 一条动态上下文。
 */
export function apply(ctx, config = {}) {
    const startedAt = Date.now();
    const fallback = {
        mode: 'workspace-write',
        workspaceRoot: config.workspaceRoot ?? process.cwd(),
        additionalWritableRoots: [],
    };
    const resolvePolicy = () => {
        try {
            const resolved = ctx.sandboxPolicy?.resolve?.();
            if (resolved && typeof resolved.workspaceRoot === 'string') {
                return {
                    mode: resolved.mode ?? fallback.mode,
                    workspaceRoot: resolved.workspaceRoot,
                    additionalWritableRoots: resolved.additionalWritableRoots ?? [],
                };
            }
        }
        catch {
            // 拿不到策略就用保守默认（workspace-write + cwd）
        }
        return config.workspaceRoot ? { ...fallback, workspaceRoot: config.workspaceRoot } : fallback;
    };
    const provide = ctx.provide?.bind(ctx) ?? ctx.reflect?.provide?.bind(ctx.reflect);
    if (!provide)
        throw new Error('android-sandbox: 宿主没有 ctx.provide，无法注册 sandbox 服务');
    provide('sandbox', createSandbox());
    ctx.inject(['systemPrompt'], (scope) => {
        const policy = resolvePolicy();
        scope.systemPrompt.section({
            name: 'deployment:android-environment',
            order: 450,
            text: sectionText(policy),
        });
        scope.systemPrompt.context({
            name: 'deployment:android-runtime',
            order: 9000,
            text: () => contextText(resolvePolicy(), startedAt),
        });
    });
}
