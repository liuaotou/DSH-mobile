package com.deepseek.dshmobile;

import android.app.DownloadManager;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.ClipData;
import android.content.Context;
import android.content.Intent;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.util.Log;

import androidx.core.content.FileProvider;

import java.io.File;

/**
 * T-75：下载完成后的「系统分享」。
 *
 * 链路：WebView DownloadListener → DownloadManager（见 MainActivity）→
 * DownloadManager.ACTION_DOWNLOAD_COMPLETE → 这里发一条「下载完成」通知，
 * 动作按钮「分享」直接拉起系统分享面板（微信/QQ/邮件都收 ACTION_SEND）。
 *
 * 为什么用 DownloadManager 的 content:// URI 而不是自己拼 FileProvider 路径：
 * 文件落在公共 `Download/DSH/`，DownloadManager 已经把读权限挂在它自己的 provider 上，
 * 外部应用拿到 `FLAG_GRANT_READ_URI_PERMISSION` 就能读，不依赖我们猜真实路径。
 * FileProvider 只在「已经拿到 File」的场合（如 T-74 系统分享进入回的临时文件）兜底。
 */
final class DownloadShares {

    private static final String TAG = "DshmShare";
    private static final String CHANNEL_ID = "dshm_downloads";
    private static final int BASE_ID = 8300;

    private DownloadShares() {}

    static void ensureChannel(Context c) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return;
        NotificationManager nm = (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm == null || nm.getNotificationChannel(CHANNEL_ID) != null) return;
        NotificationChannel channel = new NotificationChannel(
                CHANNEL_ID, "下载完成", NotificationManager.IMPORTANCE_DEFAULT);
        channel.setDescription("产物下载完成后可一键分享");
        channel.setShowBadge(false);
        nm.createNotificationChannel(channel);
    }

    /** DownloadManager 广播回调：查状态，只处理成功的那次。 */
    static void onComplete(Context context, long downloadId) {
        if (downloadId < 0) return;
        final Context c = context.getApplicationContext();
        DownloadManager dm = (DownloadManager) c.getSystemService(Context.DOWNLOAD_SERVICE);
        if (dm == null) return;
        String title = "文件";
        String mime = "*/*";
        try (Cursor cur = dm.query(new DownloadManager.Query().setFilterById(downloadId))) {
            if (cur == null || !cur.moveToFirst()) return;
            int status = cur.getInt(cur.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS));
            if (status != DownloadManager.STATUS_SUCCESSFUL) {
                Log.i(TAG, "download " + downloadId + " not successful (status=" + status + ")");
                return;
            }
            int titleIdx = cur.getColumnIndex(DownloadManager.COLUMN_TITLE);
            if (titleIdx >= 0) {
                String t = cur.getString(titleIdx);
                if (t != null && !t.isEmpty()) title = t;
            }
            int mimeIdx = cur.getColumnIndex(DownloadManager.COLUMN_MEDIA_TYPE);
            if (mimeIdx >= 0) {
                String m = cur.getString(mimeIdx);
                if (m != null && !m.isEmpty()) mime = m;
            }
        } catch (Exception e) {
            Log.w(TAG, "query download failed: " + e.getMessage());
            return;
        }
        Uri uri = dm.getUriForDownloadedFile(downloadId);
        if (uri == null) {
            Log.w(TAG, "no uri for download " + downloadId);
            return;
        }
        notifyDone(c, downloadId, title, uri, mime);
    }

    private static void notifyDone(Context c, long id, String title, Uri uri, String mime) {
        ensureChannel(c);
        Intent share = shareChooser(c, uri, mime, title);
        int flags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) flags |= PendingIntent.FLAG_IMMUTABLE;
        PendingIntent sharePending = PendingIntent.getActivity(c, (int) (id % 1000), share, flags);

        Intent open = new Intent(Intent.ACTION_VIEW);
        open.setDataAndType(uri, mime);
        open.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
        PendingIntent openPending = PendingIntent.getActivity(c, (int) (id % 1000) + 500, open, flags);

        Notification.Builder b = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                ? new Notification.Builder(c, CHANNEL_ID)
                : new Notification.Builder(c);
        Notification n = b.setContentTitle("下载完成")
                .setContentText(title + " · 点「分享」发到微信/QQ")
                .setStyle(new Notification.BigTextStyle().bigText(title + "\n点「分享」发到微信/QQ，点通知用其他应用打开"))
                .setSmallIcon(android.R.drawable.stat_sys_download_done)
                .setAutoCancel(true)
                .setContentIntent(openPending)
                .addAction(android.R.drawable.ic_menu_share, "分享", sharePending)
                .build();
        NotificationManager nm = (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm != null) nm.notify(BASE_ID + (int) (id % 1000), n);
        Log.i(TAG, "shared notification posted for " + title);
    }

    /** 系统分享面板；带 ClipData 是为了让部分 ROM（MIUI/EMUI）也把读权限传下去。 */
    static Intent shareChooser(Context c, Uri uri, String mime, String title) {
        Intent send = new Intent(Intent.ACTION_SEND);
        send.setType(mime == null || mime.isEmpty() ? "*/*" : mime);
        send.putExtra(Intent.EXTRA_STREAM, uri);
        send.putExtra(Intent.EXTRA_TITLE, title);
        send.putExtra(Intent.EXTRA_SUBJECT, title);
        send.setClipData(ClipData.newRawUri(title, uri));
        send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        Intent chooser = Intent.createChooser(send, "分享 " + title);
        chooser.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        return chooser;
    }

    /** 兜底：App 私有目录里的文件要分享时，走 FileProvider 换一个可授权的 content:// URI。 */
    static Uri fileUri(Context c, File file) {
        return FileProvider.getUriForFile(c, c.getPackageName() + ".fileprovider", file);
    }

    /**
     * T-75：blob 下载保存后「通知点按 = 打开文件管理器到 Download/DSH」。
     * 分享不再放通知栏（用户要求：下载完直接弹分享面板，见 shareNow）。
     */
    static void notifyLocalFile(Context context, File file, String mime, String title) {
        try {
            Context c = context.getApplicationContext();
            ensureChannel(c);
            Intent open = openDownloadsIntent(c);
            int flags = PendingIntent.FLAG_UPDATE_CURRENT;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) flags |= PendingIntent.FLAG_IMMUTABLE;
            PendingIntent pi = PendingIntent.getActivity(c, 8911, open, flags);
            String big = title + "\n已保存到 Download/DSH/ · 点按打开文件管理器";
            Notification.Builder b = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                    ? new Notification.Builder(c, CHANNEL_ID)
                    : new Notification.Builder(c);
            Notification n = b.setContentTitle("已保存到 Download/DSH")
                    .setContentText(title + " · 点按打开文件管理器")
                    .setStyle(new Notification.BigTextStyle().bigText(big))
                    .setSmallIcon(android.R.drawable.stat_sys_download_done)
                    .setAutoCancel(true)
                    .setContentIntent(pi)
                    .build();
            NotificationManager nm = (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm != null) nm.notify(BASE_ID + (int) (System.currentTimeMillis() % 1000), n);
            Log.i(TAG, "saved notification (tap->file manager): " + title + " (" + file.length() + " B)");
        } catch (Exception e) {
            Log.w(TAG, "notifyLocalFile failed: " + e.getMessage());
        }
    }

    /** 下载完成后直接在当前界面弹系统分享面板（用户要求：不要在通知栏里点分享）。 */
    static void shareNow(Context c, File file, String mime, String title) {
        try {
            Uri uri = fileUri(c, file);
            String m = (mime == null || mime.isEmpty()) ? "*/*" : mime;
            Intent chooser = shareChooser(c, uri, m, title);
            if (c instanceof android.app.Activity) {
                ((android.app.Activity) c).startActivity(chooser);
            } else {
                c.startActivity(chooser);
            }
            Log.i(TAG, "share sheet shown for " + title);
        } catch (Exception e) {
            Log.w(TAG, "shareNow failed: " + e.getMessage());
        }
    }

    /**
     * 打开外部文件管理器到公共存储下的指定目录（relativeToStorage 相对 /storage/emulated/0/）。
     * 先用 DocumentsUI 浏览该目录（ACTION_VIEW + directory MIME），不行退回 ACTION_OPEN_DOCUMENT 定位。
     */
    static Intent openFolderIntent(Context c, String relativeToStorage) {
        String rel = (relativeToStorage == null || relativeToStorage.isEmpty()) ? "" : relativeToStorage;
        String abs = "/storage/emulated/0/" + rel;
        // ① 首选：显式拉起「文件管理」App 并定位到目录（不查询包可见性，直接构造 Intent）。
        try {
            Intent mi = new Intent(Intent.ACTION_VIEW);
            mi.setComponent(new android.content.ComponentName(
                    "com.android.fileexplorer", "com.android.fileexplorer.FileExplorerTabActivity"));
            mi.setDataAndType(Uri.parse("file://" + abs), "resource/folder");
            mi.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_GRANT_READ_URI_PERMISSION);
            return mi;
        } catch (Exception ignored) {
        }
        // ② 通用：让系统挑能开目录的 App（不少机型支持 resource/folder）。
        try {
            Intent view = new Intent(Intent.ACTION_VIEW);
            view.setDataAndType(Uri.parse("file://" + abs), "resource/folder");
            view.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_GRANT_READ_URI_PERMISSION);
            if (view.resolveActivity(c.getPackageManager()) != null) return view;
        } catch (Exception ignored) {
        }
        // ③ 兜底：DocumentsUI 定位到该目录（这是选择器外观，仅最后手段）。
        Uri folder = null;
        try {
            folder = android.provider.DocumentsContract.buildDocumentUri(
                    "com.android.externalstorage.documents", "primary:" + rel);
        } catch (Exception ignored) {
        }
        if (folder != null) {
            Intent view = new Intent(Intent.ACTION_VIEW);
            view.setDataAndType(folder, "vnd.android.document/directory");
            view.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_GRANT_READ_URI_PERMISSION);
            if (view.resolveActivity(c.getPackageManager()) != null) return view;
            Intent pick = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            pick.addCategory(Intent.CATEGORY_OPENABLE);
            pick.setType("*/*");
            pick.putExtra(android.provider.DocumentsContract.EXTRA_INITIAL_URI, folder);
            pick.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            return pick;
        }
        return openDownloadsIntent(c);
    }

    /** 兼容旧调用：打开 Download/DSH。 */
    static Intent openDownloadsIntent(Context c) {
        return openFolderIntent(c, android.os.Environment.DIRECTORY_DOWNLOADS + "/DSH");
    }

    /** 直接发起分享（供原生按钮用；www 侧暂时没有入口）。 */
    static void shareFile(Context c, File file, String mime) {
        try {
            Uri uri = fileUri(c, file);
            c.startActivity(shareChooser(c, uri, mime, file.getName()));
        } catch (Exception e) {
            Log.w(TAG, "share file failed: " + e.getMessage());
        }
    }
}
