package com.deepseek.dshmobile;

import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.net.Uri;

/**
 * T-38：明文降级开关。
 *
 * 规则：
 *   - https:// 一律允许；
 *   - http://127.0.0.1 / localhost（本机 Host）允许 —— 不出设备，没有明文风险；
 *   - 其它 http:// 只在 debug 包允许；release 包直接拒绝。
 *
 * 页面里也会对 http 地址显示红色警告（连接页），但真正的闸门在这里，
 * 避免有人绕过页面直接调 bridge 或走旧保存的地址。
 */
final class ConnectionPolicy {

    private ConnectionPolicy() {}

    static boolean isLoopback(String url) {
        if (url == null || url.isEmpty()) return false;
        try {
            String host = Uri.parse(url).getHost();
            if (host == null) return false;
            host = host.toLowerCase();
            return host.equals("127.0.0.1") || host.equals("localhost") || host.equals("::1");
        } catch (Exception e) {
            return false;
        }
    }

    static boolean debuggable(Context c) {
        return c != null && (c.getApplicationInfo().flags & ApplicationInfo.FLAG_DEBUGGABLE) != 0;
    }

    static boolean allowed(Context c, String url) {
        if (url == null || url.isEmpty()) return false;
        if (url.startsWith("https://")) return true;
        if (!url.startsWith("http://")) return false;
        if (isLoopback(url)) return true;
        return debuggable(c);
    }

    /** 给用户看的拒绝原因。 */
    static String rejection(String url) {
        if (url == null || url.isEmpty()) return "连接地址为空";
        if (url.startsWith("https://")) return "";
        if (isLoopback(url)) return "";
        if (url.startsWith("http://")) {
            return "正式版只允许 HTTPS 连接（当前是明文 http）。请给电脑 Host 配 TLS，或改用 debug 包。";
        }
        return "连接地址要以 https:// 开头";
    }
}
