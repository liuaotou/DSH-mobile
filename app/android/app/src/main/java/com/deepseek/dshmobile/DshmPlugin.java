package com.deepseek.dshmobile;

import android.Manifest;

import com.getcapacitor.JSObject;
import com.getcapacitor.PermissionState;
import com.getcapacitor.Plugin;
import com.getcapacitor.PluginCall;
import com.getcapacitor.PluginMethod;
import com.getcapacitor.annotation.CapacitorPlugin;
import com.getcapacitor.annotation.Permission;
import com.getcapacitor.annotation.PermissionCallback;

/**
 * 最小原生桥（T-31 / T-32 / T-33）。
 *
 * 为什么需要它：连接页在 https://localhost，DSH 在 http://<电脑IP>:3080，两者不同源。
 * 如果页面用 location.replace / location.href 跳过去，WebView 会在跨站跳转里把
 * Set-Cookie 丢掉，Host 的 / 立刻 401（实测：REQ / cookie=no → RES 401）。
 * 改由原生 webView.loadUrl() 发起顶层导航，就和 adb 深链那条已验证通路一致。
 *
 * 另外提供：
 * - reload()：用上次那条 token URL 重新导航（前台刷新 / 回到前台补课）；
 * - requestCamera()：扫码页要相机权限（WebView 的 getUserMedia 需要它）。
 */
@CapacitorPlugin(
        name = "Dshm",
        permissions = {
                @Permission(alias = "camera", strings = { Manifest.permission.CAMERA })
        }
)
public class DshmPlugin extends Plugin {

    /** connect({ url }) —— 用原生顶层导航打开 Host。 */
    @PluginMethod
    public void connect(PluginCall call) {
        String url = call.getString("url");
        if (url == null || url.isEmpty()) {
            call.reject("url required");
            return;
        }
        if (!ConnectionPolicy.allowed(getContext(), url)) {
            call.reject(ConnectionPolicy.rejection(url));
            return;
        }
        getActivity().runOnUiThread(() -> {
            if (getBridge() != null && getBridge().getWebView() != null) {
                // 带 token 说明是新凭证：先清掉旧 cookie，否则旧 cookie 会把这次带 token 的导航顶成 401。
                if (url.contains("token=")) {
                    android.webkit.CookieManager cm = android.webkit.CookieManager.getInstance();
                    cm.removeAllCookies(null);
                    cm.flush();
                }
                getContext().getSharedPreferences("dshm", android.content.Context.MODE_PRIVATE)
                        .edit().putString("lastTokenUrl", url).apply();
                rememberMode(url);
                getBridge().getWebView().loadUrl(url);
            }
        });
        call.resolve(new JSObject().put("ok", true));
    }

    /** reload() —— 用上次那条带 token 的 URL 重新导航（WebView 挂起后事件流会断，靠它补课）。 */
    @PluginMethod
    public void reload(PluginCall call) {
        String last = getContext().getSharedPreferences("dshm", android.content.Context.MODE_PRIVATE)
                .getString("lastTokenUrl", null);
        getActivity().runOnUiThread(() -> {
            if (getBridge() == null || getBridge().getWebView() == null) return;
            if (last != null && !last.isEmpty()) {
                getBridge().getWebView().loadUrl(last);
            } else {
                getBridge().getWebView().reload();
            }
        });
        call.resolve();
    }

    /** requestCamera() —— 扫码页调用：没有权限就弹系统授权。 */
    @PluginMethod
    public void requestCamera(PluginCall call) {
        if (getPermissionState("camera") == PermissionState.GRANTED) {
            call.resolve(new JSObject().put("granted", true));
            return;
        }
        requestPermissionForAlias("camera", call, "cameraCallback");
    }

    /** 相机授权结果回调。 */
    @PermissionCallback
    private void cameraCallback(PluginCall call) {
        boolean granted = getPermissionState("camera") == PermissionState.GRANTED;
        if (granted) {
            call.resolve(new JSObject().put("granted", true));
        } else {
            call.reject("camera permission denied");
        }
    }

    /** clearCookies() —— 调试用：清掉 WebView 的 cookie。 */
    @PluginMethod
    public void clearCookies(PluginCall call) {
        android.webkit.CookieManager cm = android.webkit.CookieManager.getInstance();
        cm.removeAllCookies(null);
        cm.flush();
        call.resolve();
    }

    // ---------------------------------------------------------------- T-62 本机模式

    /** 记下当前模式，供 T-69 的切换按钮与冷启动使用（本机 = 127.0.0.1）。 */
    private void rememberMode(String url) {
        boolean local = url.contains("//127.0.0.1") || url.contains("//localhost");
        android.content.SharedPreferences.Editor e = getContext()
                .getSharedPreferences("dshm", android.content.Context.MODE_PRIVATE).edit();
        e.putString("lastMode", local ? "local" : "computer");
        if (!local) e.putString("lastComputerUrl", url);
        e.apply();
    }

    private JSObject localHostStatusObject() {
        JSObject out = new JSObject();
        out.put("phase", LocalHost.phase().name());
        out.put("running", LocalHost.running());
        out.put("url", LocalHost.url());
        out.put("port", LocalHost.port());
        out.put("error", LocalHost.error());
        out.put("restarts", LocalHost.restarts());
        out.put("treeVersion", LocalHost.TREE_VERSION);
        out.put("extracted", LocalHost.extractCount());
        out.put("waitingForIdle", LocalHost.stoppingWhenIdle());
        return out;
    }

    /** localHostStatus() —— 连接页轮询：解压/启动/运行中/失败。 */
    @PluginMethod
    public void localHostStatus(PluginCall call) {
        call.resolve(localHostStatusObject());
    }

    /**
     * localHostStart() —— 起前台服务托管本机 Host，等它打印出带 token 的 URL 再返回。
     * 首次调用要先解压 296 MB 的 dsh 树（约 1 分钟），所以超时给到 180 秒。
     */
    @PluginMethod
    public void localHostStart(PluginCall call) {
        android.content.Context ctx = getContext();
        LocalHost.resetRestarts();
        android.content.Intent intent = new android.content.Intent(ctx, LocalHostService.class);
        intent.setAction(LocalHostService.ACTION_START);
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
            ctx.startForegroundService(intent);
        } else {
            ctx.startService(intent);
        }
        new Thread(() -> {
            long deadline = System.currentTimeMillis() + 180_000;
            while (System.currentTimeMillis() < deadline) {
                if (LocalHost.running() && LocalHost.url() != null) {
                    call.resolve(localHostStatusObject());
                    return;
                }
                if (LocalHost.phase() == LocalHost.Phase.ERROR) {
                    call.reject("本机 Host 启动失败：" + LocalHost.error());
                    return;
                }
                try {
                    Thread.sleep(500);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    break;
                }
            }
            call.reject("等待本机 Host 超时（180 秒），可看 logcat tag=DshmLocal");
        }, "dshm-local-host-start").start();
    }

    /** localHostStop() —— 停掉前台服务与 Host 进程。 */
    @PluginMethod
    public void localHostStop(PluginCall call) {
        android.content.Context ctx = getContext();
        android.content.Intent intent = new android.content.Intent(ctx, LocalHostService.class);
        intent.setAction(LocalHostService.ACTION_STOP);
        ctx.startService(intent);
        call.resolve(new JSObject().put("ok", true));
    }

    /**
     * setMode({ mode }) —— T-69：连接页选了「本机 / 电脑」后同步给原生。
     * 连接页的 localStorage 与 Host 页不同源，冷启动要以原生记录为准。
     */
    @PluginMethod
    public void setMode(PluginCall call) {
        String mode = call.getString("mode");
        if (!"local".equals(mode) && !"computer".equals(mode)) {
            call.reject("mode must be local or computer");
            return;
        }
        getContext().getSharedPreferences("dshm", android.content.Context.MODE_PRIVATE)
                .edit().putString("lastMode", mode).apply();
        call.resolve(new JSObject().put("ok", true));
    }

    /**
     * localHostStopWhenIdle() —— T-69：切到电脑模式时调用。
     * 不立即杀 Host；前台服务每 2 秒问一次 /dshm/turn-state，本轮跑完再优雅退出。
     */
    @PluginMethod
    public void localHostStopWhenIdle(PluginCall call) {
        android.content.Context ctx = getContext();
        android.content.Intent intent = new android.content.Intent(ctx, LocalHostService.class);
        intent.setAction(LocalHostService.ACTION_STOP_WHEN_IDLE);
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
            ctx.startForegroundService(intent);
        } else {
            ctx.startService(intent);
        }
        call.resolve(new JSObject().put("ok", true));
    }

    /**
     * pairDevice({ url, code }) —— T-35：扫到 `{v:1,url,code}` 后配对。
     * 令牌只存在 Java 侧（Keystore 加密），成功后直接用 loginUrl 打开 Host。
     */
    @PluginMethod
    public void pairDevice(PluginCall call) {
        final String base = call.getString("url");
        final String code = call.getString("code");
        if (base == null || base.isEmpty() || code == null || code.isEmpty()) {
            call.reject("url 和 code 都要有");
            return;
        }
        if (!ConnectionPolicy.allowed(getContext(), base)) {
            call.reject(ConnectionPolicy.rejection(base) + "（配对地址也必须是 HTTPS）");
            return;
        }
        final android.content.Context ctx = getContext();
        new Thread(() -> {
            DevicePairing.Result result = DevicePairing.pair(ctx, base, code);
            if (result.url == null) {
                call.reject(result.error == null ? "配对失败" : result.error);
                return;
            }
            final String loginUrl = result.url;
            final String deviceId = result.deviceId;
            getActivity().runOnUiThread(() -> {
                if (getBridge() != null && getBridge().getWebView() != null) {
                    android.webkit.CookieManager cm = android.webkit.CookieManager.getInstance();
                    cm.removeAllCookies(null);
                    cm.flush();
                    getContext().getSharedPreferences("dshm", android.content.Context.MODE_PRIVATE)
                            .edit()
                            .putString("lastTokenUrl", loginUrl)
                            .putString("lastComputerUrl", DevicePairing.normalizeBase(base) + "/")
                            .putString("lastMode", "computer")
                            .apply();
                    getBridge().getWebView().loadUrl(loginUrl);
                }
            });
            call.resolve(new JSObject().put("ok", true).put("deviceId", deviceId));
        }, "dshm-pair").start();
    }

    /** deviceReconnect() —— T-35：用已存设备令牌换新登录 URL（Host 重启后免扫）。 */
    @PluginMethod
    public void deviceReconnect(PluginCall call) {
        final android.content.Context ctx = getContext();
        new Thread(() -> {
            DevicePairing.SessionResult result = DevicePairing.session(ctx);
            if (result.url == null) {
                if (result.unauthorized) {
                    // 设备被电脑端吊销：清 cookie 回连接页，别让旧 cookie 继续用。
                    getActivity().runOnUiThread(() -> {
                        android.webkit.CookieManager cm = android.webkit.CookieManager.getInstance();
                        cm.removeAllCookies(null);
                        cm.flush();
                        if (getBridge() != null && getBridge().getWebView() != null) {
                            getBridge().getWebView().loadUrl(getBridge().getLocalUrl() + "/?expired=1");
                        }
                    });
                    call.reject("设备已被移除，请重新扫码配对");
                    return;
                }
                call.reject(DevicePairing.hasToken(ctx) ? "设备令牌过期或电脑不可达" : "还没有配对过的设备");
                return;
            }
            final String url = result.url;
            getActivity().runOnUiThread(() -> {
                if (getBridge() != null && getBridge().getWebView() != null) {
                    getContext().getSharedPreferences("dshm", android.content.Context.MODE_PRIVATE)
                            .edit().putString("lastTokenUrl", url).putString("lastMode", "computer").apply();
                    getBridge().getWebView().loadUrl(url);
                }
            });
            call.resolve(new JSObject().put("ok", true).put("url", url));
        }, "dshm-device-reconnect").start();
    }

    /** deviceStatus() —— 连接页显示「已配对设备」。 */
    @PluginMethod
    public void deviceStatus(PluginCall call) {
        JSObject out = new JSObject();
        out.put("paired", DevicePairing.hasToken(getContext()));
        out.put("deviceId", DevicePairing.deviceId(getContext()));
        out.put("baseUrl", DevicePairing.baseUrl(getContext()));
        call.resolve(out);
    }

    /** deviceForget() —— 忘掉本地设备令牌（吊销后可在这里清）。 */
    @PluginMethod
    public void deviceForget(PluginCall call) {
        DevicePairing.forget(getContext());
        call.resolve(new JSObject().put("ok", true));
    }

    /**
     * localShellProbe({ cmd }) —— T-62 的验收钩子：直接验证 dsh 要用的 bash 能不能被执行。
     *
     * 为什么要单独验：dsh 的 bash 执行器写死 spawn("bash")，而 bash 只能放在 nativeLibraryDir
     * （Android 10+ W^X 不允许执行 App 私有目录里的文件）。这里走的是和生产完全相同的通路：
     * filesDir/bin/bash（软链接）→ nativeLibraryDir/libbashexec.so + LD_LIBRARY_PATH。
     */
    @PluginMethod
    public void localShellProbe(PluginCall call) {
        final String cmd = call.getString("cmd", "echo dshm-bash-ok; uname -m");
        new Thread(() -> {
            try {
                LocalRuntime.extractLibs(getContext());
                LocalHost.ensureBash(getContext());
                java.io.File link = new java.io.File(getContext().getFilesDir(), "bin/bash");
                ProcessBuilder pb = new ProcessBuilder(link.getAbsolutePath(), "-c", cmd);
                pb.redirectErrorStream(true);
                pb.environment().put("LD_LIBRARY_PATH",
                        new java.io.File(getContext().getFilesDir(), "runtime/lib").getAbsolutePath());
                pb.environment().put("PATH", "/system/bin:/system/xbin");
                Process p = pb.start();
                java.io.BufferedReader reader = new java.io.BufferedReader(
                        new java.io.InputStreamReader(p.getInputStream(), java.nio.charset.StandardCharsets.UTF_8));
                StringBuilder sb = new StringBuilder();
                String line;
                while ((line = reader.readLine()) != null) sb.append(line).append('\n');
                int code = p.waitFor();
                JSObject out = new JSObject();
                out.put("exit", code);
                out.put("output", sb.toString().trim());
                out.put("bash", link.getAbsolutePath());
                call.resolve(out);
            } catch (Exception e) {
                call.reject("bash 探针失败：" + e.getClass().getSimpleName() + ": " + e.getMessage(), e);
            }
        }, "dshm-shell-probe").start();
    }

    /** cameraChip({enabled}) —— 拍照按钮开关（默认关，可选）。开关后需重进 App 生效。 */
    @PluginMethod
    public void cameraChip(PluginCall call) {
        Boolean enabled = call.getBoolean("enabled");
        android.content.SharedPreferences sp = getContext().getSharedPreferences("dshm", android.content.Context.MODE_PRIVATE);
        if (enabled == null) {
            call.resolve(new JSObject().put("enabled", sp.getBoolean("camera_chip", false)));
            return;
        }
        sp.edit().putBoolean("camera_chip", enabled).apply();
        call.resolve(new JSObject().put("enabled", enabled).put("restartRequired", true));
    }

    /**
     * diagnose() —— T-45 诊断页的数据源。
     *
     * 只返回「用户自己就能看懂、且不敏感」的字段：版本号、树版本、Host 状态、机型、电池白名单。
     * **绝不含 token**：`lastUrl` 只给 `scheme://host:port`，查询串整段丢掉。
     */
    @PluginMethod
    public void diagnose(PluginCall call) {
        JSObject out = new JSObject();
        try {
            android.content.Context ctx = getContext();
            android.content.pm.PackageInfo pi = ctx.getPackageManager()
                    .getPackageInfo(ctx.getPackageName(), 0);
            out.put("packageName", ctx.getPackageName());
            out.put("versionName", pi.versionName == null ? "" : pi.versionName);
            long code = android.os.Build.VERSION.SDK_INT >= 28 ? pi.getLongVersionCode() : pi.versionCode;
            out.put("versionCode", code);
        } catch (Exception e) {
            out.put("versionName", "unknown");
            out.put("versionCode", 0L);
        }
        out.put("treeVersion", LocalHost.TREE_VERSION);
        out.put("hostRunning", LocalHost.running());
        out.put("hostPort", LocalHost.port());
        out.put("hostPhase", LocalHost.phase().name());
        out.put("restarts", LocalHost.restarts());
        out.put("androidSdk", android.os.Build.VERSION.SDK_INT);
        out.put("androidRelease", android.os.Build.VERSION.RELEASE == null ? "" : android.os.Build.VERSION.RELEASE);
        out.put("device", (android.os.Build.MANUFACTURER + " " + android.os.Build.MODEL).trim());
        try {
            android.os.PowerManager pm = (android.os.PowerManager)
                    getContext().getSystemService(android.content.Context.POWER_SERVICE);
            boolean ignoring = pm != null && android.os.Build.VERSION.SDK_INT >= 23
                    && pm.isIgnoringBatteryOptimizations(getContext().getPackageName());
            out.put("ignoringBatteryOptimizations", ignoring);
        } catch (Exception e) {
            out.put("ignoringBatteryOptimizations", false);
        }
        String last = getContext().getSharedPreferences("dshm", android.content.Context.MODE_PRIVATE)
                .getString("lastTokenUrl", null);
        out.put("lastUrl", originOnly(last));
        try {
            if (getBridge() != null && getBridge().getWebView() != null) {
                String ua = getBridge().getWebView().getSettings().getUserAgentString();
                out.put("userAgent", ua == null ? "" : ua);
            }
        } catch (Exception ignored) {
        }
        out.put("dataDir", getContext().getFilesDir().getAbsolutePath());
        call.resolve(out);
    }

    /** 只保留 scheme://host:port，绝不把 token 带进诊断页。 */
    private static String originOnly(String url) {
        if (url == null || url.isEmpty()) return "";
        try {
            android.net.Uri u = android.net.Uri.parse(url);
            String scheme = u.getScheme();
            String host = u.getHost();
            if (scheme == null || host == null) return "";
            int port = u.getPort();
            return scheme + "://" + host + (port > 0 ? ":" + port : "");
        } catch (Exception e) {
            return "";
        }
    }
}
