/**
 * @dsh-mobile/client-ui-mobile —— Host 半边（T-11 骨架）。
 *
 * 为什么要有它：dsh-client-modules 只扫描「Loader 里真实存在且没被 disabled 的行」，
 * 而 Loader 行 import 的是本包的 host 入口（package.json 的 `main`）。
 * 只发布 `./client`、没有 host 半边的包，浏览器永远拿不到它的 bundle。
 * 依据：notes/T-10-客户端插件机制.md §4 第 3 条（index.js:833-839）。
 *
 * 本包不提供任何 host 能力，所以这里是一个空实现。
 */
/** Host 插件入口：故意为空，只为让 Loader 有这一行。 */
export declare function apply(): void;
