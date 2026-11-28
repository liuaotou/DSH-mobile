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
import java.net.URL;
import java.nio.charset.StandardCharsets;

/**
 * T-60 spike：在自己 APK 里跑起 Node（不依赖 Termux）。
 *
 * 关键点（Android 10+ 的 W^X）：
 * - 可执行文件不能放在 App 私有目录里 exec（会被内核拒绝），
 *   所以 node 以 `jniLibs/arm64-v8a/libnodeexec.so` 的形式随 APK 安装到 nativeLibraryDir，
 *   那里是只读且可执行的；
 * - 共享库（libc++_shared / openssl / icu / sqlite / zlib / cares / ffi）放 assets，
 *   首次运行时解压到 filesDir/runtime/lib，用 LD_LIBRARY_PATH 指过去。
 *
 * 自检两步（结果写 logcat，tag=DshmM5）：
 *   1. `node -v` → 版本号；
 *   2. `node -e "http server on 127.0.0.1"` → Java 侧 HTTP GET，验证回环可达。
 */
final class LocalRuntime {
    private static final String TAG = "DshmM5";
    private static final int TEST_PORT = 3999;

    /** 从 assets 解压的共享库清单（与 assets/runtime/lib 下的文件名一致）。 */
    private static final String[] LIBS = {
            "libc++_shared.so",
            "libcares.so",
            "libcrypto.so.3",
            "libffi.so",
            "libicudata.so.79",
            "libicui18n.so.79",
            "libicuuc.so.79",
            "libsqlite3.so",
            "libssl.so.3",
            "libz.so.1",
            // T-62：dsh 的 bash 执行器硬编码 spawn("bash")；Android 上没有 bash，
            // 这里带 Termux 的 bash（进 jniLibs/…/libbashexec.so）与它依赖的三个 Termux 库。
            "libreadline.so.8",
            "libiconv.so",
            "libncursesw.so.6",
    };

    private LocalRuntime() {}

    static File extractLibs(Context context) throws IOException {
        File libDir = new File(context.getFilesDir(), "runtime/lib");
        if (!libDir.isDirectory() && !libDir.mkdirs()) {
            throw new IOException("cannot create " + libDir);
        }
        for (String name : LIBS) {
            File target = new File(libDir, name);
            try (InputStream in = context.getAssets().open("runtime/lib/" + name)) {
                if (target.length() == in.available()) continue;
                try (OutputStream out = new FileOutputStream(target)) {
                    byte[] buf = new byte[64 * 1024];
                    int n;
                    while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
                }
            }
            Log.i(TAG, "extracted " + name + " (" + target.length() + " bytes)");
        }
        return libDir;
    }

    private static ProcessBuilder nodeProcess(Context context, File libDir, String... args) {
        File node = new File(context.getApplicationInfo().nativeLibraryDir, "libnodeexec.so");
        String[] cmd = new String[args.length + 1];
        cmd[0] = node.getAbsolutePath();
        System.arraycopy(args, 0, cmd, 1, args.length);
        ProcessBuilder pb = new ProcessBuilder(cmd);
        pb.environment().put("LD_LIBRARY_PATH", libDir.getAbsolutePath());
        pb.redirectErrorStream(true);
        return pb;
    }

    /** 跑一次 node -v。 */
    private static String nodeVersion(Context context, File libDir) throws Exception {
        Process p = nodeProcess(context, libDir, "-v").start();
        String out;
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8))) {
            out = reader.readLine();
        }
        int code = p.waitFor();
        Log.i(TAG, "node -v exit=" + code + " output=" + (out == null ? "" : out.trim()));
        return out == null ? "" : out.trim();
    }

    /** 让 node 起一个回环 HTTP 服务，再从 Java 侧 GET 一次。 */
    private static void loopbackTest(Context context, File libDir) throws Exception {
        String script = "const http=require('http');"
                + "const s=http.createServer((q,r)=>r.end('ok '+process.version));"
                + "s.listen(" + TEST_PORT + ",'127.0.0.1',()=>console.log('LISTENING'));";
        Process p = nodeProcess(context, libDir, "-e", script).start();
        try {
            String ready = null;
            long deadline = System.currentTimeMillis() + 8000;
            BufferedReader reader = new BufferedReader(new InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8));
            while (System.currentTimeMillis() < deadline) {
                String line = reader.readLine();
                if (line != null && line.contains("LISTENING")) { ready = line; break; }
                if (line == null) break;
            }
            Log.i(TAG, "node http ready=" + ready);
            HttpURLConnection connection = (HttpURLConnection) new URL("http://127.0.0.1:" + TEST_PORT + "/").openConnection();
            connection.setConnectTimeout(3000);
            connection.setReadTimeout(3000);
            int code = connection.getResponseCode();
            String body;
            try (InputStream in = connection.getInputStream()) {
                byte[] buf = new byte[256];
                int n = in.read(buf);
                body = n > 0 ? new String(buf, 0, n, StandardCharsets.UTF_8) : "";
            }
            Log.i(TAG, "loopback GET " + code + " body=" + body.trim());
        } finally {
            p.destroy();
        }
    }

    /** 后台执行自检（版本 + 回环），结果写 logcat。 */
    static void selfTest(Context context) {
        try {
            File libDir = extractLibs(context);
            nodeVersion(context, libDir);
            loopbackTest(context, libDir);
        } catch (Exception error) {
            Log.e(TAG, "selfTest failed", error);
        }
    }
}
