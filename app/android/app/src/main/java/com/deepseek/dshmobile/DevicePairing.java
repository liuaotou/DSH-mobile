package com.deepseek.dshmobile;

import android.content.Context;
import android.os.Build;
import android.util.Log;

import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;

/**
 * T-35：手机侧的配对与重连客户端。
 *
 * 流程：
 *   1. 扫到电脑二维码 `{v:1,url,code}` → `pair()` 调 `POST /pair`，拿 deviceId/token/loginUrl；
 *   2. 把 baseUrl/deviceId/token 交给 {@link DeviceTokenStore} 加密落盘；
 *   3. 用 loginUrl 打开 Host（换 cookie）；
 *   4. 以后冷启动/回前台：`session()` 调 `POST /pair/session`（Bearer），拿新的 loginUrl，
 *      Host 重启也不用再扫码；401 时清掉本地令牌并回连接页。
 *
 * 令牌只在 Java 层使用，不交给 WebView。
 */
final class DevicePairing {

    private static final String TAG = "DshmDevice";

    static final class Result {
        String url;
        String deviceId;
        String error;
        boolean unauthorized;

        static Result ok(String url, String deviceId) {
            Result r = new Result();
            r.url = url;
            r.deviceId = deviceId;
            return r;
        }

        static Result fail(String error, boolean unauthorized) {
            Result r = new Result();
            r.error = error;
            r.unauthorized = unauthorized;
            return r;
        }
    }

    static final class SessionResult {
        String url;
        boolean unauthorized;
    }

    private static final class Resp {
        int code;
        String body;
    }

    private DevicePairing() {}

    static String normalizeBase(String raw) {
        String s = raw == null ? "" : raw.trim();
        while (s.endsWith("/")) s = s.substring(0, s.length() - 1);
        return s;
    }

    /**
     * 用一次性配对码换设备令牌。成功返回 loginUrl（可直接 loadUrl）。
     */
    static Result pair(Context c, String baseRaw, String code) {
        String base = normalizeBase(baseRaw);
        if (!base.startsWith("http://") && !base.startsWith("https://")) {
            return Result.fail("配对地址不对（要以 http:// 或 https:// 开头）", false);
        }
        if (code == null || code.trim().isEmpty()) return Result.fail("配对码为空", false);
        try {
            JSONObject body = new JSONObject();
            body.put("code", code.trim().toUpperCase());
            body.put("deviceName", deviceName());
            body.put("platform", "android");
            body.put("appVersion", appVersion(c));
            Resp resp = post(base + "/pair", body, null);
            JSONObject json = parse(resp.body);
            if (resp.code != 200) {
                return Result.fail(mapError(json.optString("error"), resp.code), false);
            }
            String token = json.optString("token", "");
            String deviceId = json.optString("deviceId", "");
            String loginUrl = json.optString("loginUrl", "");
            if (token.isEmpty() || deviceId.isEmpty() || loginUrl.isEmpty()) {
                return Result.fail("电脑返回的数据不完整（token/deviceId/loginUrl）", false);
            }
            JSONObject record = new JSONObject();
            record.put("baseUrl", base);
            record.put("deviceId", deviceId);
            record.put("token", token);
            record.put("name", deviceName());
            record.put("savedAt", System.currentTimeMillis());
            DeviceTokenStore.save(c, record);
            Log.i(TAG, "paired device=" + deviceId + " base=" + base);
            return Result.ok(loginUrl, deviceId);
        } catch (Exception e) {
            Log.w(TAG, "pair failed", e);
            return Result.fail("连不上电脑或返回格式不对：" + shortMessage(e), false);
        }
    }

    /**
     * Host 重启后换新登录 URL。没有令牌返回 url=null；401 清令牌并标记 unauthorized。
     */
    static SessionResult session(Context c) {
        SessionResult out = new SessionResult();
        JSONObject record = DeviceTokenStore.load(c);
        if (record == null) return out;
        String base = normalizeBase(record.optString("baseUrl", ""));
        String token = record.optString("token", "");
        if (base.isEmpty() || token.isEmpty()) return out;
        if (!ConnectionPolicy.allowed(c, base)) {
            Log.w(TAG, "stored device base is not allowed by policy: " + base);
            return out;
        }
        try {
            Resp resp = post(base + "/pair/session", new JSONObject(), token);
            if (resp.code == 200) {
                JSONObject json = parse(resp.body);
                out.url = json.optString("url", "");
                return out;
            }
            if (resp.code == 401) {
                Log.w(TAG, "device token rejected (401), clearing local token");
                DeviceTokenStore.clear(c);
                out.unauthorized = true;
            }
            return out;
        } catch (Exception e) {
            Log.w(TAG, "session exchange failed", e);
            return out;
        }
    }

    static String baseUrl(Context c) {
        JSONObject record = DeviceTokenStore.load(c);
        return record == null ? null : normalizeBase(record.optString("baseUrl", ""));
    }

    static String deviceId(Context c) {
        JSONObject record = DeviceTokenStore.load(c);
        return record == null ? "" : record.optString("deviceId", "");
    }

    static boolean hasToken(Context c) {
        return DeviceTokenStore.load(c) != null;
    }

    static void forget(Context c) {
        DeviceTokenStore.clear(c);
    }

    private static String deviceName() {
        String model = Build.MODEL == null ? "Android" : Build.MODEL.trim();
        String maker = Build.MANUFACTURER == null ? "" : Build.MANUFACTURER.trim();
        if (!maker.isEmpty() && !model.toLowerCase().startsWith(maker.toLowerCase())) {
            return maker + " " + model;
        }
        return model.isEmpty() ? "Android device" : model;
    }

    private static String appVersion(Context c) {
        try {
            return c.getPackageManager().getPackageInfo(c.getPackageName(), 0).versionName;
        } catch (Exception e) {
            return "unknown";
        }
    }

    private static String mapError(String error, int http) {
        switch (error) {
            case "code_invalid":
                return "配对码无效：请在电脑上刷新配对页再扫";
            case "code_expired":
                return "配对码已过期（5 分钟）：请在电脑上刷新二维码";
            case "code_locked":
                return "配对错误次数太多，已锁定 10 分钟";
            case "already_paired_max":
                return "电脑上已连 5 台设备，请先在电脑上移除一台";
            case "tls_required":
                return "电脑要求 HTTPS 配对（当前是明文 HTTP）";
            default:
                return "配对失败（HTTP " + http + "）" + (error.isEmpty() ? "" : "：" + error);
        }
    }

    private static JSONObject parse(String body) {
        try {
            return new JSONObject(body == null ? "" : body);
        } catch (Exception e) {
            return new JSONObject();
        }
    }

    private static String shortMessage(Exception e) {
        String m = e.getMessage();
        if (m == null) return e.getClass().getSimpleName();
        return m.length() > 160 ? m.substring(0, 160) : m;
    }

    private static Resp post(String url, JSONObject body, String bearer) throws IOException {
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(url).openConnection();
            conn.setConnectTimeout(8000);
            conn.setReadTimeout(10000);
            conn.setRequestMethod("POST");
            conn.setRequestProperty("content-type", "application/json; charset=utf-8");
            conn.setRequestProperty("accept", "application/json");
            if (bearer != null && !bearer.isEmpty()) {
                conn.setRequestProperty("authorization", "Bearer " + bearer);
            }
            byte[] bytes = body == null ? new byte[0] : body.toString().getBytes(StandardCharsets.UTF_8);
            conn.setDoOutput(true);
            conn.setFixedLengthStreamingMode(bytes.length);
            try (OutputStream os = conn.getOutputStream()) {
                os.write(bytes);
            }
            Resp resp = new Resp();
            resp.code = conn.getResponseCode();
            InputStream in = resp.code >= 400 ? conn.getErrorStream() : conn.getInputStream();
            StringBuilder sb = new StringBuilder();
            if (in != null) {
                try (BufferedReader r = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
                    String line;
                    while ((line = r.readLine()) != null) sb.append(line).append('\n');
                }
            }
            resp.body = sb.toString();
            return resp;
        } finally {
            if (conn != null) conn.disconnect();
        }
    }
}
