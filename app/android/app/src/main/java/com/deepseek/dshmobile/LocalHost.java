package com.deepseek.dshmobile;

import android.content.Context;
import android.util.Log;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * T-62：APK 内嵌 Host（本机模式）。
 *
 * 组成（全部随 APK 发布）：
 *   - Node 运行时：jniLibs/arm64-v8a/libnodeexec.so（nativeLibraryDir 可执行）+ assets/runtime/lib/*.so；
 *   - dsh 树：assets/dsh-tree.zip → 首启解压到 filesDir/dsh（裁剪后 296 MB / 3.1 万文件）；
 *   - 手机 profile：zip 里 home/profiles/mobile（base + web-app + @dsh-mobile/client-ui-mobile）；
 *   - koffi：树内 koffi/build/koffi/android_arm64/koffi.node（Termux 里编的，Node-API 8，跨小版本可用）；
 *   - node-addon-require-builtin：用 shim 覆盖，配合 --expose-internals。
 *
 * 为什么不能把可执行文件放 filesDir：Android 10+ W^X，App 私有目录里的文件不能 exec（T-60 实测）。
 */
final class LocalHost {

    static final String TAG = "DshmLocal";

    /** 树版本：改了 zip 内容就要改这个，App 会在下次启动重新解压。 */
    static final String TREE_VERSION = "t76-3";

    static final int BASE_PORT = 3080;
    static final int LAST_PORT = 3199;

    private static final Pattern URL_PATTERN =
            Pattern.compile("(http://127\\.0\\.0\\.1:(\\d+)/\\?token=[A-Za-z0-9_\\-]+)");

    enum Phase { IDLE, EXTRACTING, STARTING, RUNNING, STOPPING, ERROR }

    private static volatile Phase phase = Phase.IDLE;
    private static volatile String url;
    private static volatile int port;
    private static volatile String error;
    private static volatile Process process;
    private static volatile Context appCtx;
    /** 首启解压进度（文件数），只用于 UI 显示 */
    private static volatile int extractCount = 0;
    private static volatile boolean stopRequested;
    private static volatile int restarts = 0;
    private static final int MAX_RESTARTS = 3;

    /** T-69：宿主控制回调（mode-control 插件）的令牌。每次启动 Host 重新生成。 */
    private static volatile String controlToken;
    /** T-69：用户已切到电脑模式，等本轮跑完就停；UI / 通知据此显示「等待本轮结束」。 */
    private static volatile boolean stoppingWhenIdle;

    /** 把 URL 里的 token 打码后再进日志（R5：日志里不留凭证）。 */
    private static String redact(String line) {
        if (line == null) return "";
        return line.replaceAll("token=[A-Za-z0-9_\\-]+", "token=<redacted>");
    }

    private LocalHost() {}

    static File treeDir(Context c) { return new File(c.getFilesDir(), "dsh"); }
    static File homeDir(Context c) { return new File(c.getFilesDir(), "home"); }
    static File workDir(Context c) { return new File(c.getFilesDir(), "work"); }
    /** 公共存储里的工作区（外部文件管理器能直接访问）。需要「所有文件访问」权限。 */
    static File publicWorkspace() { return new File("/storage/emulated/0/DSH"); }
    /** 是否拿到「所有文件访问（MANAGE_EXTERNAL_STORAGE）」。API<30 走旧存储权限，这里视为可用。 */
    static boolean hasAllFilesAccess(Context c) {
        if (android.os.Build.VERSION.SDK_INT < 30) return true;
        try {
            return android.os.Environment.isExternalStorageManager();
        } catch (Throwable t) {
            return false;
        }
    }
    /** 工作区：有全部文件访问 → 公共 /storage/emulated/0/DSH；否则退回私有 work。 */
    static File resolveWorkspace(Context c) {
        if (hasAllFilesAccess(c)) {
            File pub = publicWorkspace();
            try {
                if (pub.isDirectory() || pub.mkdirs()) return pub;
            } catch (Throwable ignored) {
            }
        }
        return workDir(c);
    }
    static File tmpDir(Context c) { return new File(c.getFilesDir(), "tmp"); }
    static File logFile(Context c) { return new File(c.getFilesDir(), "logs/local-host.log"); }

    static Phase phase() { return phase; }
    static String url() { return url; }
    static int port() { return port; }
    static String error() { return error; }
    static int extractCount() { return extractCount; }
    static boolean running() { return phase == Phase.RUNNING; }

    /** 启动失败时由服务调用：把 phase 置成 ERROR，UI 才不会一直显示「未启动」。 */
    static void fail(String message) {
        phase = Phase.ERROR;
        error = message;
    }

    // ---------------------------------------------------------------- 解压

    private static File marker(Context c) { return new File(c.getFilesDir(), ".tree-version"); }

    private static String readMarker(Context c) {
        File f = marker(c);
        if (!f.isFile()) return null;
        try (InputStream in = new java.io.FileInputStream(f)) {
            byte[] buf = new byte[64];
            int n = in.read(buf);
            return n > 0 ? new String(buf, 0, n, StandardCharsets.UTF_8).trim() : "";
        } catch (IOException e) {
            return null;
        }
    }

    /** 首启/换版本时解压 assets/dsh-tree.zip 到 filesDir。返回是否真的解压了。 */
    static synchronized boolean ensureExtracted(Context c) throws IOException {
        if (TREE_VERSION.equals(readMarker(c)) && new File(treeDir(c), "node_modules/@deepseek-ai/dsh/lib/bin.js").isFile()) {
            return false;
        }
        phase = Phase.EXTRACTING;
        extractCount = 0;
        File target = c.getFilesDir();
        long startedAt = System.currentTimeMillis();
        int entries = 0;
        long bytes = 0;
        try (ZipInputStream zin = new ZipInputStream(c.getAssets().open("dsh-tree.zip"))) {
            ZipEntry entry;
            byte[] buf = new byte[128 * 1024];
            while ((entry = zin.getNextEntry()) != null) {
                File out = new File(target, entry.getName());
                // 防目录穿越
                if (!out.getCanonicalPath().startsWith(target.getCanonicalPath())) {
                    throw new IOException("zip entry escapes target: " + entry.getName());
                }
                if (entry.isDirectory()) {
                    if (!out.isDirectory() && !out.mkdirs()) throw new IOException("mkdir failed: " + out);
                } else {
                    File parent = out.getParentFile();
                    if (parent != null && !parent.isDirectory() && !parent.mkdirs()) {
                        throw new IOException("mkdir failed: " + parent);
                    }
                    try (OutputStream os = new FileOutputStream(out)) {
                        int n;
                        while ((n = zin.read(buf)) > 0) {
                            os.write(buf, 0, n);
                            bytes += n;
                        }
                    }
                    if ((++entries % 500) == 0) {
                        extractCount = entries;
                        Log.i(TAG, "extract " + entries + " files, " + (bytes / 1048576) + " MB");
                    }
                }
                zin.closeEntry();
            }
        }
        // 可执行位：node 从 nativeLibraryDir 跑，树里没有需要 exec 的文件，这里只保证目录可读。
        try (OutputStream os = new FileOutputStream(marker(c))) {
            os.write(TREE_VERSION.getBytes(StandardCharsets.UTF_8));
        }
        Log.i(TAG, "extracted tree in " + (System.currentTimeMillis() - startedAt) + " ms, files=" + entries
                + ", bytes=" + bytes);
        return true;
    }

    // ---------------------------------------------------------------- 端口

    private static boolean portFree(int p) {
        try (ServerSocket socket = new ServerSocket()) {
            socket.setReuseAddress(true);
            socket.bind(new InetSocketAddress("127.0.0.1", p));
            return true;
        } catch (IOException e) {
            return false;
        }
    }

    /** 是否已经有 Host 在 p 上应答（本 App 上次没关干净、或者 Termux 里的 Host）。 */
    private static boolean hostAliveOn(int p) {
        try (Socket socket = new Socket()) {
            socket.connect(new InetSocketAddress("127.0.0.1", p), 500);
            return true;
        } catch (IOException e) {
            return false;
        }
    }

    private static int pickPort() throws IOException {
        for (int p = BASE_PORT; p <= LAST_PORT; p++) {
            if (portFree(p)) return p;
        }
        throw new IOException("端口 " + BASE_PORT + "-" + LAST_PORT + " 都被占了");
    }

    // ---------------------------------------------------------------- bash

    /**
     * dsh 的 bash 执行器写死 spawn("bash")，而 Android 系统里没有 bash（只有 /system/bin/sh）。
     * 办法：把 Termux 的 bash 以 jniLibs/…/libbashexec.so 随包发布（nativeLibraryDir 才有执行权），
     * 再在 filesDir/bin/bash 放一个指向它的软链接，把 filesDir/bin 放进 PATH。
     *
     * 软链接本身在 app 私有目录，但 execve 会跟随到 nativeLibraryDir 里的真实 inode（可执行），
     * 这是绕开 Android 10+ W^X 的唯一通路（和 node 用 libnodeexec.so 是同一招）。
     */
    static void ensureBash(Context c) {
        File bin = new File(c.getFilesDir(), "bin");
        if (!bin.isDirectory() && !bin.mkdirs()) {
            Log.w(TAG, "cannot create " + bin);
            return;
        }
        File link = new File(bin, "bash");
        File real = new File(c.getApplicationInfo().nativeLibraryDir, "libbashexec.so");
        if (!real.isFile()) {
            Log.w(TAG, "bash 运行时缺失: " + real);
            return;
        }
        try {
            // 必须先无条件 delete：重装 APK 后 nativeLibraryDir 路径会变，旧链接变成「悬空链接」，
            // 此时 link.exists() 返回 false，只按 exists 删会留下悬空链接，symlink 再建就 EEXIST。
            link.delete();
            android.system.Os.symlink(real.getAbsolutePath(), link.getAbsolutePath());
            Log.i(TAG, "bash linked: " + link + " -> " + real);
        } catch (Exception e) {
            Log.w(TAG, "bash symlink failed: " + e, e);
        }
    }

    // ---------------------------------------------------------------- CA

    /**
     * Termux 编译出来的 node，OpenSSL 的默认配置与 CA 路径指向 Termux 前缀
     * （/data/data/com.termux/files/usr/etc/tls/openssl.cnf 与 cert.pem）——
     * 这两个文件在 App 里不可读，结果是 **所有 HTTPS 都失败**
     * （OpenSSL 配置错误，或 UNABLE_TO_GET_ISSUER_CERT_LOCALLY → 登录报 network/no-response）。
     *
     * 修法：用 Android 系统 CA 目录拼一个可读的 PEM bundle，配合 OPENSSL_CONF=/dev/null。
     * 实测（2026-11-27，node 26.13.1 / Android 17）：设置后 fetch(platform.deepseek.com) 200、
     * POST /auth-api/v0/dsh/auth_init 422（业务 422，说明 TLS 通了）；不设置就 UNABLE_TO_GET_ISSUER_CERT_LOCALLY。
     */
    private static File buildCaBundle(Context c) {
        File dir = new File(c.getFilesDir(), "certs");
        File out = new File(dir, "ca-bundle.pem");
        File src = new File("/system/etc/security/cacerts");
        File[] certs = src.listFiles((d, n) -> n.endsWith(".0"));
        if (certs == null || certs.length == 0) {
            Log.w(TAG, "no system CA dir: " + src);
            return out.isFile() ? out : null;
        }
        if (!dir.isDirectory() && !dir.mkdirs()) {
            Log.w(TAG, "cannot create " + dir);
            return null;
        }
        try (OutputStream os = new FileOutputStream(out)) {
            byte[] buf = new byte[64 * 1024];
            int files = 0;
            for (File cert : certs) {
                try (InputStream in = new java.io.FileInputStream(cert)) {
                    int n;
                    while ((n = in.read(buf)) > 0) os.write(buf, 0, n);
                } catch (IOException e) {
                    Log.w(TAG, "skip unreadable CA " + cert.getName(), e);
                    continue;
                }
                os.write('\n');
                files++;
            }
            Log.i(TAG, "CA bundle: " + files + " certs, " + out.length() + " bytes");
            return out;
        } catch (IOException e) {
            Log.w(TAG, "CA bundle build failed", e);
            return out.isFile() ? out : null;
        }
    }

    // ---------------------------------------------------------------- T-69 控制面

    static File controlTokenFile(Context c) { return new File(c.getFilesDir(), "control.token"); }

    private static String newControlToken() {
        byte[] bytes = new byte[32];
        new SecureRandom().nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    /** 0600：只有 App 自己能读；写失败不致命（Host 侧仍拿环境变量）。 */
    private static void writeControlToken(Context c, String token) {
        File f = controlTokenFile(c);
        try (OutputStream os = new FileOutputStream(f)) {
            os.write(token.getBytes(StandardCharsets.UTF_8));
        } catch (IOException e) {
            Log.w(TAG, "write control token failed", e);
        }
        try {
            android.system.Os.chmod(f.getAbsolutePath(), 0600);
        } catch (Throwable e) {
            Log.w(TAG, "chmod control token failed", e);
        }
    }

    static String controlToken() { return controlToken; }
    static boolean stoppingWhenIdle() { return stoppingWhenIdle; }

    /** 标记「等本轮结束再退」：守护循环因此不会把优雅退出当成崩溃去重启。 */
    static synchronized void beginGracefulStop() {
        stopRequested = true;
        stoppingWhenIdle = true;
    }

    /** 刚点「切到电脑」、本轮还在跑：先让 UI / 连接页知道自己在等，但先别拦重启。 */
    static synchronized void markStoppingWhenIdle() {
        stoppingWhenIdle = true;
    }

    static synchronized void cancelGracefulStop() {
        if (!stoppingWhenIdle) return;
        stoppingWhenIdle = false;
        stopRequested = false;
    }

    static final class ControlResponse {
        final int code;
        final String body;
        ControlResponse(int code, String body) { this.code = code; this.body = body; }
    }

    /** 访问 127.0.0.1 上的 /dshm/*；超时短，避免把前台服务拖住。 */
    static ControlResponse control(String method, String path) throws IOException {
        int p = port;
        String token = controlToken;
        if (p <= 0 || token == null) throw new IOException("本机 Host 未运行或没有控制令牌");
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL("http://127.0.0.1:" + p + path).openConnection();
            conn.setRequestMethod(method);
            conn.setConnectTimeout(2000);
            conn.setReadTimeout(3000);
            conn.setRequestProperty("X-Dshm-Control", token);
            conn.setRequestProperty("Accept", "application/json");
            if ("POST".equals(method)) {
                conn.setDoOutput(true);
                conn.setFixedLengthStreamingMode(0);
                conn.getOutputStream().close();
            }
            int code = conn.getResponseCode();
            InputStream in = code >= 400 ? conn.getErrorStream() : conn.getInputStream();
            StringBuilder sb = new StringBuilder();
            if (in != null) {
                try (BufferedReader r = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
                    String line;
                    while ((line = r.readLine()) != null) sb.append(line).append('\n');
                }
            }
            return new ControlResponse(code, sb.toString());
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    /** 有没有一轮在跑；插件不可用（404/503）时抛 IOException，由调用方决定怎么退。 */
    static boolean turnRunning() throws IOException {
        ControlResponse r = control("GET", "/dshm/turn-state");
        if (r.code != 200) throw new IOException("turn-state HTTP " + r.code + ": " + r.body);
        return r.body.replace(" ", "").contains("\"running\":true");
    }

    /** 请求 Host 优雅退出（SIGTERM + 5 秒 dispose）；false 代表还有一轮在跑（409）。 */
    static boolean requestShutdown() throws IOException {
        ControlResponse r = control("POST", "/dshm/shutdown");
        return r.code == 200 || r.code == 204;
    }

    // ---------------------------------------------------------------- 启动/停止

    /** 启动 Host 并等它打印带 token 的 URL。阻塞调用（在服务线程里跑）。 */
    static synchronized String start(Context c) throws Exception {
        if (phase == Phase.RUNNING && url != null) return url;
        appCtx = c.getApplicationContext();
        stopRequested = false;
        error = null;
        url = null;
        port = 0;

        LocalRuntime.extractLibs(c);
        ensureExtracted(c);
        ensureBash(c);

        // T-69：每次启动换一把控制令牌；文件给 Java 侧用，环境变量给 Host 插件用。
        String token = newControlToken();
        controlToken = token;
        writeControlToken(c, token);
        stoppingWhenIdle = false;

        File privateHome = homeDir(c);
        File tmp = tmpDir(c);
        // 用户要求：工作区要能被外部文件管理器访问（/data 私有目录进不去）。
        // 拿到「所有文件访问」后，工作区与 ~ 都指到公共 /storage/emulated/0/DSH；
        // profile/会话等仍用私有 DSH_HOME，不动（避免把 .dsh 搬到公共盘）。
        File workspace = resolveWorkspace(c);
        File home = workspace;
        for (File dir : new File[]{privateHome, workspace, tmp, logFile(c).getParentFile()}) {
            if (dir != null && !dir.isDirectory() && !dir.mkdirs()) throw new IOException("mkdir failed: " + dir);
        }
        // 先跑一次数据库/目录初始化由 dsh 自己完成；这里只保证 profile 在（zip 里带）。
        File profile = new File(privateHome, ".dsh/profiles/mobile/cordis.patch.yml");
        if (!profile.isFile()) throw new IOException("包内 profile 缺失: " + profile);

        int chosen = pickPort();
        phase = Phase.STARTING;

        File node = new File(c.getApplicationInfo().nativeLibraryDir, "libnodeexec.so");
        if (!node.isFile()) throw new IOException("node 运行时缺失: " + node);

        killStaleHost(c);

        List<String> cmd = new ArrayList<>();
        cmd.add(node.getAbsolutePath());
        cmd.add("--expose-internals");
        cmd.add(new File(treeDir(c), "node_modules/@deepseek-ai/dsh/lib/bin.js").getAbsolutePath());
        cmd.add("mobile");
        cmd.add("--no-open");
        cmd.add("--host");
        cmd.add("127.0.0.1");
        cmd.add("--port");
        cmd.add(String.valueOf(chosen));

        ProcessBuilder pb = new ProcessBuilder(cmd);
        pb.directory(workspace);
        pb.redirectErrorStream(true);
        pb.environment().put("HOME", home.getAbsolutePath());
        pb.environment().put("DSH_HOME", new File(privateHome, ".dsh").getAbsolutePath());
        pb.environment().put("DSH_AGENTS_HOME", new File(privateHome, ".agents").getAbsolutePath());
        pb.environment().put("TMPDIR", tmp.getAbsolutePath());
        pb.environment().put("LD_LIBRARY_PATH", new File(c.getFilesDir(), "runtime/lib").getAbsolutePath());
        pb.environment().put("PATH", new File(c.getFilesDir(), "bin").getAbsolutePath()
                + ":/system/bin:/system/xbin:/vendor/bin");
        pb.environment().put("SHELL", "/system/bin/sh");
        pb.environment().put("LANG", "C.UTF-8");
        // T-76：Office 预览用 libreoffice-kit 的 WASM 引擎（android 上 platformTarget 返回
        // undefined → 正确退到 wasm）。但 kit 在非 win32/darwin 平台只按 XDG_DATA_DIRS/<v>/fonts、
        // ~/.fonts、XDG_DATA_HOME/fonts 找字体；Android 系统字体在 /system/fonts（不是 /usr/share/fonts），
        // 不设 XDG 就「No usable fonts → unavailable」。把 XDG_DATA_DIRS 指到 /system，
        // kit 就会去 /system/fonts 找（187 个 ttf，含 NotoSansCJK）。2026-11-28 本地实测 wasm 出 PDF 成功。
        pb.environment().put("XDG_DATA_DIRS", "/system");
        pb.environment().put("XDG_DATA_HOME", new File(home, ".local/share").getAbsolutePath());
        // Termux node 的 OpenSSL 默认路径指向 Termux 前缀（App 不可读）→ 所有 HTTPS 都会失败。
        // 见 buildCaBundle() 的注释（2026-11-27 实测：不修时登录报 no-response）。
        pb.environment().put("OPENSSL_CONF", "/dev/null");
        pb.environment().put("DSHM_CONTROL_TOKEN", token);
        File caBundle = buildCaBundle(c);
        if (caBundle != null && caBundle.isFile()) {
            pb.environment().put("SSL_CERT_FILE", caBundle.getAbsolutePath());
        }
        // 不再用 danger-full-access 兜底：profile 里把 sandbox provider 换成了
        // @dsh-mobile/android-sandbox（检查式软围栏），mode 保持默认 workspace-write，
        // 文件围栏（fs-sandbox）与审批（ask）都按标准档位走。

        Process p = pb.start();
        process = p;
        writePid(c, pidOf(p));
        Log.i(TAG, "started node pid=" + pidOf(p) + " port=" + chosen + " cwd=" + workspace);

        long deadline = System.currentTimeMillis() + 120_000;
        BufferedReader reader = new BufferedReader(new InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8));
        StringBuilder tail = new StringBuilder();
        String line;
        String found = null;
        while (System.currentTimeMillis() < deadline) {
            line = reader.readLine();
            if (line == null) {
                break; // 进程退出了
            }
            Log.i(TAG, "host> " + redact(line));
            tail.append(line).append('\n');
            if (tail.length() > 8000) tail.delete(0, tail.length() - 8000);
            Matcher m = URL_PATTERN.matcher(line);
            if (m.find()) {
                found = m.group(1);
                port = Integer.parseInt(m.group(2));
                break;
            }
            if (stopRequested) break;
        }
        // 后台继续抽日志（不抽的话 pipe 满了会阻塞 node）
        startLogPump(reader, tail);
        if (found == null && stopRequested) {
            // 用户在启动过程中点了停止：不是失败，不要报 ERROR（否则 UI 会显示启动失败）
            phase = Phase.IDLE;
            throw new IOException("本机 Host 启动已取消");
        }
        if (found == null) {
            phase = Phase.ERROR;
            error = "Host 没有在 120 秒内打印出 token URL。日志尾部：\n" + tail;
            stop();
            throw new IOException(error);
        }
        url = found;
        phase = Phase.RUNNING;
        Log.i(TAG, "local host ready: " + redact(found));
        return found;
    }

    // ---------------------------------------------------------------- 进程残留

    private static File pidFile(Context c) { return new File(c.getFilesDir(), "host.pid"); }

    private static void writePid(Context c, String pid) {
        try (OutputStream os = new FileOutputStream(pidFile(c))) {
            os.write(pid.getBytes(StandardCharsets.UTF_8));
        } catch (IOException e) {
            Log.w(TAG, "write pid failed", e);
        }
    }

    /** 上一次 App 进程被杀时，node 子进程可能变成孤儿还占着 3080；起新的之前先清掉它。 */
    private static void killStaleHost(Context c) {
        File f = pidFile(c);
        if (!f.isFile()) return;
        String pid = "";
        try (InputStream in = new java.io.FileInputStream(f)) {
            byte[] buf = new byte[32];
            int n = in.read(buf);
            if (n > 0) pid = new String(buf, 0, n, StandardCharsets.UTF_8).trim();
        } catch (IOException ignored) {
        }
        if (pid.isEmpty() || !pid.matches("\\d+")) return;
        File proc = new File("/proc/" + pid);
        if (!proc.isDirectory()) {
            f.delete();
            return;
        }
        // 只杀「确实是我们自己的 node」：/proc/<pid>/cmdline 里应有 libnodeexec 或 dsh/lib/bin.js
        String cmdline = "";
        try (InputStream in = new java.io.FileInputStream(new File(proc, "cmdline"))) {
            byte[] buf = new byte[4096];
            int n = in.read(buf);
            if (n > 0) cmdline = new String(buf, 0, n, StandardCharsets.UTF_8);
        } catch (IOException ignored) {
        }
        if (cmdline.contains("libnodeexec") || cmdline.contains("dsh/lib/bin.js")) {
            try {
                new ProcessBuilder("/system/bin/kill", "-9", pid).start().waitFor();
                Log.i(TAG, "killed stale host pid=" + pid);
            } catch (Exception e) {
                Log.w(TAG, "kill stale host failed: " + pid, e);
            }
        }
        f.delete();
    }

    private static void startLogPump(BufferedReader reader, StringBuilder tail) {
        Thread t = new Thread(() -> {
            try {
                String line;
                while ((line = reader.readLine()) != null) {
                    Log.i(TAG, "host> " + redact(line));
                    synchronized (tail) {
                        tail.append(line).append('\n');
                        if (tail.length() > 8000) tail.delete(0, tail.length() - 8000);
                    }
                }
            } catch (IOException ignored) {
            }
        }, "dshm-host-logs");
        t.setDaemon(true);
        t.start();
    }

    static synchronized void stop() {
        stopRequested = true;
        stoppingWhenIdle = false;
        Process p = process;
        process = null;
        url = null;
        port = 0;
        if (p != null) {
            phase = Phase.STOPPING;
            try {
                p.destroy();
                // 给 3 秒优雅退出，不行再强杀
                long deadline = System.currentTimeMillis() + 3000;
                while (System.currentTimeMillis() < deadline && p.isAlive()) {
                    Thread.sleep(100);
                }
                if (p.isAlive()) {
                    try {
                        p.destroyForcibly();
                    } catch (Throwable ignored) {
                        // API < 26 没有 destroyForcibly，destroy() 已经发过信号
                    }
                }
            } catch (Exception e) {
                Log.w(TAG, "stop failed", e);
            }
        }
        phase = Phase.IDLE;
        Context ctx = appCtx;
        if (ctx != null) {
            File pf = pidFile(ctx);
            if (pf.isFile()) pf.delete();
        }
        Log.i(TAG, "local host stopped");
    }

    /** 进程意外退出时的判断（前台服务里轮询）。 */
    static boolean died() {
        Process p = process;
        return p != null && !p.isAlive() && !stopRequested;
    }

    static int restarts() { return restarts; }

    /** 只有「用户主动点启动」才清零重启计数；Host 自己崩溃重启不能清零，否则会无限重启。 */
    static synchronized void resetRestarts() { restarts = 0; }

    static void noteRestart() { restarts++; }

    static boolean canRestart() { return restarts < MAX_RESTARTS; }

    static String pidOf(Process p) {
        try {
            java.lang.reflect.Field f = p.getClass().getDeclaredField("pid");
            f.setAccessible(true);
            return String.valueOf(f.getInt(p));
        } catch (Exception e) {
            return "?";
        }
    }
}
