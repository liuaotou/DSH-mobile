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
export declare const name = "@dsh-mobile/android-sandbox";
/** 被拒时写进 stderr 的签名（dsh 用它把「策略拒绝」和「命令失败」区分开）。 */
export declare const DENIAL_SIGNATURE = "dshm-sandbox: denied";
export type SandboxMode = 'read-only' | 'workspace-write' | 'danger-full-access';
export interface Policy {
    mode: SandboxMode;
    workspaceRoot: string;
    additionalWritableRoots?: string[];
}
export interface Deny {
    rule: string;
    detail?: string;
    path?: string;
}
/** 找出命令里会被写的绝对路径。 */
export declare function findWriteTargets(command: string): string[];
/** read-only 模式用：命令里有没有「想写」的迹象（不看路径，相对路径也算）。 */
export declare function hasWriteIntent(command: string): boolean;
/**
 * 分析一条命令：返回拒绝原因，或 null（放行）。
 * 导出的目的是单测：不依赖宿主就能验证规则。
 */
export declare function analyzeCommand(command: string, policy: Policy): Deny | null;
export interface Config {
    /** 覆盖工作区（默认取 sandboxPolicy.resolve()，再退到 process.cwd()）。 */
    workspaceRoot?: string;
}
/**
 * Cordis 插件入口。
 *
 * 用 `ctx.provide('sandbox', …)` 顶替 `dsh-sandbox-local`（profile 里原行 disabled），
 * 再往 systemPrompt 里加一节静态说明 + 一条动态上下文。
 */
export declare function apply(ctx: any, config?: Config): void;
