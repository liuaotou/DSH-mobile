/** Cordis 服务注入：connection 给 token URL，webServer 给绑定地址。 */
export declare const inject: string[];
interface WebServerLike {
    host: string;
    port: number;
}
interface ConnectionLike {
    authenticatedUrl(baseUrl: string): string;
}
interface ApplyContext {
    webServer: WebServerLike;
    connection: ConnectionLike;
    effect(callback: () => () => void, label?: string): void;
    logger: {
        info(message: string): void;
        warn(message: string | Error): void;
    };
    get(name: string): any;
}
/**
 * Host 插件入口。
 * @param ctx Cordis host 上下文（注入 connection / webServer）。
 */
export declare function apply(ctx: ApplyContext): void;
export {};
