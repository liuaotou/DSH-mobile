package com.deepseek.dshmobile;

import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.provider.OpenableColumns;
import android.util.Log;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * T-74：系统分享「进入」App（从相册/浏览器/微信把图或文字分享给咕叽DSH）。
 *
 * 为什么先落盘而不是直接塞进输入框：dsh 的输入框是 React 受控组件，外部注入 DOM 文本
 * 在下一次渲染就会被覆盖（T-16 的结论），而且分享进来的文件必须有个 agent 能读的路径。
 * 所以这里的契约很简单、也可验证：
 *   1. 文本 → `work/shared/share-<时间>.txt`
 *   2. 文件/图片 → `work/shared/<时间>-<原文件名>`
 *   3. Toast 告诉用户路径，用户在对话里用 `@shared/...` 引用（dsh 支持 @ 引用工作区文件）。
 *
 * 目录放在 `work` 下面，是因为本地模式的工作区就是 `files/work`，agent 天然能读；
 * 放在 App 私有目录（cache）里 agent 读不到，等于白收。
 */
final class ShareIntake {

    private static final String TAG = "DshmShareIn";
    /** 单次分享最多收这么多文件（防止一次选 500 张图把手机写爆）。 */
    private static final int MAX_FILES = 20;

    private ShareIntake() {}

    /** 分享入口：返回给用户看的一句话；不是分享 Intent 时返回 null。 */
    static String accept(Context context, Intent intent) {
        if (intent == null) return null;
        String action = intent.getAction();
        if (!Intent.ACTION_SEND.equals(action) && !Intent.ACTION_SEND_MULTIPLE.equals(action)) {
            return null;
        }
        Context c = context.getApplicationContext();
        File dir = inbox(context);
        if (!dir.isDirectory() && !dir.mkdirs()) {
            Log.w(TAG, "cannot create " + dir);
            return "接收分享失败：无法创建工作区目录";
        }
        String stamp = new SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(new Date());
        List<String> saved = new ArrayList<>();
        try {
            CharSequence text = intent.getCharSequenceExtra(Intent.EXTRA_TEXT);
            String subject = intent.getStringExtra(Intent.EXTRA_SUBJECT);
            if (text != null && text.length() > 0) {
                File f = new File(dir, "share-" + stamp + ".txt");
                String body = (subject == null || subject.isEmpty() ? "" : subject + "\n\n") + text;
                try (OutputStream os = new FileOutputStream(f)) {
                    os.write(body.getBytes(StandardCharsets.UTF_8));
                }
                saved.add(f.getName());
            }
            if (Intent.ACTION_SEND_MULTIPLE.equals(action)) {
                ArrayList<Uri> uris = intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM);
                if (uris != null) {
                    int i = 0;
                    for (Uri uri : uris) {
                        if (i >= MAX_FILES) break;
                        String name = copyOne(c, uri, dir, stamp, i);
                        if (name != null) saved.add(name);
                        i++;
                    }
                }
            } else {
                Uri uri = intent.getParcelableExtra(Intent.EXTRA_STREAM);
                if (uri != null) {
                    String name = copyOne(c, uri, dir, stamp, 0);
                    if (name != null) saved.add(name);
                }
            }
        } catch (Exception e) {
            Log.w(TAG, "accept failed: " + e.getMessage());
            return "接收分享失败：" + e.getMessage();
        }
        if (saved.isEmpty()) {
            return "这次分享里没有可接收的内容";
        }
        Log.i(TAG, "accepted " + saved.size() + " item(s) into " + dir);
        if (saved.size() == 1) {
            return "已接收：" + saved.get(0) + "\n在对话里用 @shared/" + saved.get(0) + " 引用";
        }
        return "已接收 " + saved.size() + " 个文件到 shared/\n在对话里用 @shared/ 引用";
    }

    /** 本地模式的工作区目录（`files/work`）；连接电脑模式下也写这里，等切回本机时仍可用。 */
    static File inbox(Context context) {
        return new File(context.getFilesDir(), "work/shared");
    }

    private static String copyOne(Context c, Uri uri, File dir, String stamp, int index) {
        String name = displayName(c, uri);
        if (name == null || name.isEmpty()) name = "item" + index;
        name = sanitize(name);
        File target = new File(dir, stamp + "-" + index + "-" + name);
        try (InputStream in = c.getContentResolver().openInputStream(uri);
             OutputStream out = new FileOutputStream(target)) {
            if (in == null) return null;
            byte[] buf = new byte[64 * 1024];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            return target.getName();
        } catch (Exception e) {
            Log.w(TAG, "copy failed for " + uri + ": " + e.getMessage());
            try {
                target.delete();
            } catch (Exception ignored) {
            }
            return null;
        }
    }

    private static String displayName(Context c, Uri uri) {
        try (android.database.Cursor cur = c.getContentResolver()
                .query(uri, new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (cur != null && cur.moveToFirst()) {
                return cur.getString(0);
            }
        } catch (Exception ignored) {
        }
        String last = uri.getLastPathSegment();
        return last == null ? null : last.replace('/', '_');
    }

    /** 文件名里去掉路径分隔符和控制字符，避免写出 shared/ 之外。 */
    private static String sanitize(String name) {
        String s = name.replaceAll("[\\\\/:*?\"<>|\\x00-\\x1F]", "_").trim();
        if (s.length() > 80) s = s.substring(0, 80);
        return s.isEmpty() ? "shared" : s;
    }
}
