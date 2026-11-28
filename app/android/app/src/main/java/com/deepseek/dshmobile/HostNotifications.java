package com.deepseek.dshmobile;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

/**
 * T-70：本机 Host 的事件通知（审批 / 完成 / 错误）。
 *
 * Host 侧 `@dsh-mobile/mode-control` 把事件放进环形队列，这里每 2 秒拉一次
 * `/dshm/events?after=<id>`（同一把 X-Dshm-Control token）。只在 App 不在前台时发通知，
 * 前台时不打扰用户。点击通知打开 App（当前会话），后续可带 sessionId 精确跳转。
 *
 * 为什么用轮询而不是 Host 主动 push：Host 是独立 node 进程，没有到 Java 的反向通道；
 * 2 秒轮询足够满足「息屏 5 秒内收到」，也不引入长连接。
 */
final class HostNotifications {

    private static final String TAG = "DshmNotify";
    static final String CHANNEL_ID = "dshm_events";
    private static final int BASE_ID = 7000;
    private static volatile boolean foreground = false;
    private static volatile boolean polling = false;
    private static Thread poller;

    private HostNotifications() {}

    static void setForeground(boolean value) {
        Log.i(TAG, "foreground=" + value);
        foreground = value;
    }

    static void ensureChannel(Context c) {
        NotificationManager nm = (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return;
        if (nm.getNotificationChannel(CHANNEL_ID) != null) return;
        NotificationChannel channel = new NotificationChannel(
                CHANNEL_ID, "任务通知", NotificationManager.IMPORTANCE_DEFAULT);
        channel.setDescription("任务完成、失败、等待审批");
        channel.setShowBadge(true);
        nm.createNotificationChannel(channel);
    }

    static synchronized void startPoller(Context context) {
        if (polling) return;
        polling = true;
        final Context c = context.getApplicationContext();
        ensureChannel(c);
        poller = new Thread(() -> {
            int last = 0;
            while (polling && LocalHost.running()) {
                try {
                    LocalHost.ControlResponse resp = LocalHost.control("GET", "/dshm/events?after=" + last);
                    if (resp.code == 200) {
                        JSONObject body = new JSONObject(resp.body);
                        JSONArray events = body.optJSONArray("events");
                        if (events != null) {
                            if (events.length() > 0) {
                                Log.i(TAG, "poll events=" + events.length() + " fg=" + foreground + " last=" + last);
                            }
                            for (int i = 0; i < events.length(); i++) {
                                JSONObject ev = events.optJSONObject(i);
                                if (ev == null) continue;
                                int id = ev.optInt("id", 0);
                                if (id <= last) continue;
                                if (!foreground) post(c, ev);
                                else Log.i(TAG, "skip while foreground: " + ev.optString("type", ""));
                                last = id;
                            }
                        }
                        int serverLast = body.optInt("last", last);
                        if (serverLast > last) last = serverLast;
                    }
                } catch (Exception e) {
                    Log.w(TAG, "poll events failed: " + e.getMessage());
                }
                try {
                    Thread.sleep(2000);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    break;
                }
            }
            polling = false;
        }, "dshm-notify-poller");
        poller.start();
        Log.i(TAG, "event poller started");
    }

    static synchronized void stopPoller() {
        polling = false;
        if (poller != null) poller.interrupt();
        poller = null;
    }

    /** T-80 S8：粗判这条审批是否触及「提权 / 写系统盘 / 删文件 / 执行命令」。 */
    private static boolean looksRisky(String text) {
        if (text == null || text.isEmpty()) return false;
        String t = text.toLowerCase(java.util.Locale.ROOT);
        String[] keys = {
                "danger-full-access", "escalate", "sudo", "rm -rf", "/system", "/data/",
                "bash", "shell", "exec", "chmod", "chown", "delete", "unlink", "format"
        };
        for (String k : keys) {
            if (t.contains(k)) return true;
        }
        return false;
    }

    private static String riskNote(String text) {
        return looksRisky(text)
                ? "⚠️ 高风险：可能提权/改动或删除文件/执行命令，确认前先看清范围。\n"
                : "⚠️ 需要你确认后才会执行。\n";
    }

    private static void post(Context c, JSONObject ev) {        String type = ev.optString("type", "");
        String title;
        String text;
        switch (type) {
            case "turn-complete":
                title = "任务完成";
                text = "会话已跑完，点击查看结果";
                break;
            case "turn-error":
                title = "任务失败";
                text = ev.optString("message", "运行出错，点击查看");
                break;
            case "approval":
                title = "等待审批";
                text = ev.optString("message", "有操作需要你确认");
                // T-80 S8：审批是「危险操作」的唯一拦截点，通知里必须让用户看出风险，
                // 不能只写「有操作需要确认」。判定关键词宁可多报（多提示不伤），不可漏报。
                if (looksRisky(text)) title = "等待审批 · 高风险操作";
                text = riskNote(text) + text;
                break;
            default:
                return;
        }
        String session = ev.optString("sessionId", "");
        String sessionTitle = ev.optString("title", "");
        if (!sessionTitle.isEmpty()) {
            text = sessionTitle + " · " + text;
        }
        if (text.length() > 120) text = text.substring(0, 120) + "…";

        Intent intent = new Intent(c, MainActivity.class);
        intent.setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        if (!session.isEmpty()) intent.putExtra("dshm_session", session);
        int flags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) flags |= PendingIntent.FLAG_IMMUTABLE;
        PendingIntent pending = PendingIntent.getActivity(c, ev.optInt("id", 1), intent, flags);

        Notification.Builder b = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                ? new Notification.Builder(c, CHANNEL_ID)
                : new Notification.Builder(c);
        Notification n = b.setContentTitle(title)
                .setContentText(text)
                .setStyle(new Notification.BigTextStyle().bigText(text))
                .setSmallIcon(android.R.drawable.stat_notify_chat)
                .setAutoCancel(true)
                .setContentIntent(pending)
                .build();
        NotificationManager nm = (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm != null) {
            nm.notify(BASE_ID + (ev.optInt("id", 1) % 1000), n);
            Log.i(TAG, "posted " + type + " for " + session);
        }
    }
}
