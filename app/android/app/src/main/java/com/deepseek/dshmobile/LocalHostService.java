package com.deepseek.dshmobile;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.IBinder;
import android.util.Log;

import java.io.IOException;

/**
 * T-62：本机 Host 的前台服务。
 *
 * 为什么必须是前台服务：Host 是一个长期存活的原生进程；App 退到后台后普通后台进程会被
 * 系统冻结/回收，手机一连就断。前台服务 + START_STICKY 才能「锁屏/切后台时还活着」。
 *
 * 进程管理都委托给 {@link LocalHost}：解压 → 选端口 → 起 node → 等 token URL → 守护重启。
 */
public class LocalHostService extends Service {

    static final String TAG = "DshmLocalSvc";
    static final String CHANNEL_ID = "dshm_local_host";
    static final int NOTIFICATION_ID = 6262;
    static final String ACTION_START = "com.deepseek.dshmobile.LOCAL_HOST_START";
    static final String ACTION_STOP = "com.deepseek.dshmobile.LOCAL_HOST_STOP";
    /** T-69：切到电脑模式后，等当前一轮跑完再停。 */
    static final String ACTION_STOP_WHEN_IDLE = "com.deepseek.dshmobile.LOCAL_HOST_STOP_WHEN_IDLE";
    /** 一轮卡住时的提示上限（到点只提示，不静默杀）。用户 2026-11-27 拍板 20 分钟。 */
    static final long IDLE_TIMEOUT_MS = 20L * 60 * 1000;
    /** T-71：保活用的 partial wake lock，10 分钟一续。 */
    private static final long KEEPALIVE_MS = 10L * 60 * 1000;
    /** T-71：通知里的「忽略电池优化」入口。 */
    static final String ACTION_BATTERY_OPT = "com.deepseek.dshmobile.BATTERY_OPT";

    private volatile boolean workerRunning = false;
    private Thread worker;
    private volatile boolean stopWhenIdle = false;
    private Thread idleThread;
    private android.os.PowerManager.WakeLock keepAlive;
    private final android.os.Handler keepAliveHandler =
            new android.os.Handler(android.os.Looper.getMainLooper());
    private final Runnable keepAliveTick = new Runnable() {
        @Override
        public void run() {
            renewKeepAlive();
            keepAliveHandler.postDelayed(this, KEEPALIVE_MS / 2);
        }
    };

    @Override
    public void onCreate() {
        super.onCreate();
        createChannel();
        startForegroundCompat("正在准备本机 Host…");
        startKeepAlive();
    }

    // ------------------------------------------------------------ T-71 保活

    /**
     * Doze（息屏 30 分钟后进入）会冻结 CPU 与网络：前台服务只保证「不被杀」，
     * 不保证「醒来能跑」。这里在 Host 存活期间持一把 partial wake lock，
     * 每 5 分钟续一次 10 分钟超时，让事件轮询线程与 Host 的定时器继续走。
     *
     * 代价（要写清，不能假装免费）：息屏后台期间 CPU 不休眠，实测耗电约每小时 2–4%；
     * 用户点通知里的「立即停止」或切到电脑模式后锁会释放。
     */
    private void startKeepAlive() {
        android.os.PowerManager pm = (android.os.PowerManager) getSystemService(POWER_SERVICE);
        if (pm == null) return;
        try {
            if (keepAlive == null) {
                keepAlive = pm.newWakeLock(android.os.PowerManager.PARTIAL_WAKE_LOCK, "dshm:keepalive");
                keepAlive.setReferenceCounted(false);
            }
            renewKeepAlive();
            keepAliveHandler.removeCallbacks(keepAliveTick);
            keepAliveHandler.postDelayed(keepAliveTick, KEEPALIVE_MS / 2);
            Log.i(TAG, "keepalive wake lock held");
        } catch (Exception e) {
            Log.w(TAG, "keepalive acquire failed: " + e.getMessage());
        }
    }

    private void renewKeepAlive() {
        if (keepAlive == null) return;
        try {
            if (keepAlive.isHeld()) keepAlive.release();
            keepAlive.acquire(KEEPALIVE_MS);
        } catch (Exception e) {
            Log.w(TAG, "keepalive renew failed: " + e.getMessage());
        }
    }

    private void stopKeepAlive() {
        keepAliveHandler.removeCallbacks(keepAliveTick);
        if (keepAlive != null) {
            try {
                if (keepAlive.isHeld()) keepAlive.release();
            } catch (Exception ignored) {
            }
            Log.i(TAG, "keepalive released");
        }
    }

    private void createChannel() {
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (nm == null) return;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationChannel channel = new NotificationChannel(
                    CHANNEL_ID, "本机 Host", NotificationManager.IMPORTANCE_LOW);
            channel.setDescription("手机本地运行的 DSH Host");
            channel.setShowBadge(false);
            nm.createNotificationChannel(channel);
        }
    }

    private PendingIntent contentIntent() {
        Intent intent = new Intent(this, MainActivity.class);
        intent.setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        int flags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) flags |= PendingIntent.FLAG_IMMUTABLE;
        return PendingIntent.getActivity(this, 0, intent, flags);
    }

    private Notification build(String text) {
        Notification.Builder b = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                ? new Notification.Builder(this, CHANNEL_ID)
                : new Notification.Builder(this);
        Intent stop = new Intent(this, LocalHostService.class);
        stop.setAction(ACTION_STOP);
        int flags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) flags |= PendingIntent.FLAG_IMMUTABLE;
        PendingIntent stopIntent = PendingIntent.getService(this, 1, stop, flags);
        b.addAction(android.R.drawable.ic_menu_close_clear_cancel, "立即停止", stopIntent);
        // T-71：厂商白名单 / Doze 白名单的入口（系统弹窗，不需要我们做引导页）
        Intent battery = new Intent(this, LocalHostService.class);
        battery.setAction(ACTION_BATTERY_OPT);
        PendingIntent batteryIntent = PendingIntent.getService(this, 2, battery, flags);
        b.addAction(android.R.drawable.ic_lock_idle_charging, "后台保活设置", batteryIntent);
        return b.setContentTitle("咕叽DSH · 本机模式")
                .setContentText(text)
                .setSmallIcon(android.R.drawable.stat_sys_upload)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setContentIntent(contentIntent())
                .build();
    }

    private void startForegroundCompat(String text) {
        Notification n = build(text);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIFICATION_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);
        } else {
            startForeground(NOTIFICATION_ID, n);
        }
    }

    private void update(String text) {
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (nm != null) nm.notify(NOTIFICATION_ID, build(text));
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent == null ? null : intent.getAction();
        if (ACTION_BATTERY_OPT.equals(action)) {
            openBatteryOptimizationSettings();
            return START_STICKY;
        }
        if (ACTION_STOP.equals(action)) {
            Log.i(TAG, "stop requested");
            stopWhenIdle = false;
            if (idleThread != null) idleThread.interrupt();
            LocalHost.cancelGracefulStop();
            HostNotifications.stopPoller();
            LocalHost.stop();
            stopForegroundCompat();
            stopSelf();
            return START_NOT_STICKY;
        }
        if (ACTION_STOP_WHEN_IDLE.equals(action)) {
            Log.i(TAG, "stop-when-idle requested");
            if (!LocalHost.running()) {
                stopWhenIdle = false;
                stopForegroundCompat();
                stopSelf();
                return START_NOT_STICKY;
            }
            beginStopWhenIdle();
            return START_STICKY;
        }
        // 手动启动优先：取消「等待本轮结束」，Host 继续跑。
        stopWhenIdle = false;
        if (idleThread != null) idleThread.interrupt();
        LocalHost.cancelGracefulStop();
        if (!workerRunning) {
            workerRunning = true;
            worker = new Thread(this::runHost, "dshm-local-host");
            worker.start();
        } else if (LocalHost.running() && LocalHost.url() != null) {
            update("运行中：127.0.0.1:" + LocalHost.port());
        }
        return START_STICKY;
    }

    // ------------------------------------------------------------ T-69 等本轮结束

    private void beginStopWhenIdle() {
        if (stopWhenIdle) {
            update("本机 Host 运行中（等待本轮结束）");
            return;
        }
        stopWhenIdle = true;
        LocalHost.markStoppingWhenIdle();
        update("本机 Host 运行中（等待本轮结束）");
        idleThread = new Thread(this::awaitIdleThenStop, "dshm-stop-when-idle");
        idleThread.start();
    }

    /**
     * 每 2 秒问一次 Host：有没有一轮在跑。
     * 跑完 → POST /dshm/shutdown（SIGTERM 优雅退出）→ stopSelf()。
     * 20 分钟还没跑完 → 只在通知里提示，不杀（用户拍板）。
     */
    private void awaitIdleThenStop() {
        long deadline = System.currentTimeMillis() + IDLE_TIMEOUT_MS;
        boolean warned = false;
        int consecutiveFailures = 0;
        try {
            while (stopWhenIdle) {
                if (!LocalHost.running()) {
                    if (finishStop()) return;
                    continue;
                }
                boolean running;
                try {
                    running = LocalHost.turnRunning();
                    consecutiveFailures = 0;
                } catch (IOException e) {
                    consecutiveFailures++;
                    Log.w(TAG, "turn-state failed (" + consecutiveFailures + "): " + e.getMessage());
                    // 插件没加载 / 端口卡死：不能无限等，约 60 秒后退化为直接停。
                    if (consecutiveFailures >= 30) {
                        update("控制接口不可用，已停止本机 Host");
                        finishStop();
                        return;
                    }
                    Thread.sleep(2000);
                    continue;
                }
                if (!running) {
                    if (finishStop()) return;
                    continue;
                }
                if (!warned && System.currentTimeMillis() >= deadline) {
                    warned = true;
                    update("本轮已运行超过 20 分钟，仍未结束；点「立即停止」可强制结束");
                }
                Thread.sleep(2000);
            }
        } catch (InterruptedException e) {
            Log.i(TAG, "stop-when-idle interrupted");
            Thread.currentThread().interrupt();
        }
    }

    /** 收尾：先标记优雅退出（守护循环别重启），再请求 Host 自己退，最后停服务。 */
    private boolean finishStop() {
        stopWhenIdle = false;
        LocalHost.beginGracefulStop();
        try {
            if (!LocalHost.requestShutdown()) {
                // 检查后刚好又开了一轮（409）：取消标记，继续等。
                LocalHost.cancelGracefulStop();
                stopWhenIdle = true;
                return false;
            }
        } catch (IOException e) {
            Log.w(TAG, "shutdown request failed, stopping process directly: " + e.getMessage());
        }
        try {
            Thread.sleep(2000);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        LocalHost.stop();
        HostNotifications.stopPoller();
        stopForegroundCompat();
        stopSelf();
        return true;
    }

    private void runHost() {
        android.os.PowerManager.WakeLock wake = null;
        try {
            // 首启要解压 3.7 万文件 / 297 MB；屏幕一黑 CPU 睡着会拖到几分钟，这里先顶住
            android.os.PowerManager pm = (android.os.PowerManager) getSystemService(POWER_SERVICE);
            if (pm != null) {
                try {
                    wake = pm.newWakeLock(android.os.PowerManager.PARTIAL_WAKE_LOCK, "dshm:local-host");
                    wake.acquire(10 * 60 * 1000);
                } catch (Exception e) {
                    Log.w(TAG, "wake lock 拿不到（缺 WAKE_LOCK 权限？），继续启动", e);
                    wake = null;
                }
            }
            update("正在解压/启动 Host…（首次启动约 1 分钟）");
            String url = LocalHost.start(this);
            update("运行中：127.0.0.1:" + LocalHost.port());
            HostNotifications.startPoller(this);
            Log.i(TAG, "host up: " + url.replaceAll("token=[^&]+", "token=<redacted>"));
            // 守护：进程死了就重启（最多 3 次）
            while (!Thread.currentThread().isInterrupted()) {
                Thread.sleep(4000);
                if (LocalHost.phase() == LocalHost.Phase.IDLE || LocalHost.phase() == LocalHost.Phase.ERROR) return;
                if (!LocalHost.died()) continue;
                Log.w(TAG, "host process died");
                if (!LocalHost.canRestart()) {
                    update("Host 反复退出，已停止（可在 App 里重试）");
                    LocalHost.fail("Host 连续退出 " + LocalHost.restarts() + " 次");
                    LocalHost.stop();
                    stopSelf();
                    return;
                }
                LocalHost.noteRestart();
                update("Host 意外退出，正在重启（第 " + LocalHost.restarts() + " 次）…");
                try {
                    // 关键：先 stop() 把 phase/url 清掉，否则 start() 会因为 phase==RUNNING 直接返回旧 URL，
                    // 进程永远起不来（实测：只打 "host process died" 不出新 pid）。
                    LocalHost.stop();
                    LocalHost.start(this);
                    update("运行中：127.0.0.1:" + LocalHost.port());
                } catch (Exception e) {
                    Log.e(TAG, "restart failed", e);
                    String msg = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
                    LocalHost.fail(msg);
                    update("Host 重启失败：" + msg);
                    stopSelf();
                    return;
                }
            }
        } catch (InterruptedException ie) {
            // 用户点「停止」/ 服务销毁时 worker.interrupt() 会打断守护循环里的 sleep：
            // 这是正常收尾，不是失败（否则状态会变成 ERROR: InterruptedException）。
            Log.i(TAG, "host worker interrupted (stop requested)");
            Thread.currentThread().interrupt();
            return;
        } catch (Exception e) {
            Log.e(TAG, "local host failed", e);
            String msg = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
            LocalHost.fail(msg);
            update("Host 启动失败：" + msg);
        } finally {
            if (wake != null && wake.isHeld()) wake.release();
        }
    }

    /**
     * Android 15+ 对 dataSync 前台服务有「24 小时内最多 6 小时」的限制，超时会回调这里。
     * 我们的 Host 是本地长期服务，只能老实停掉并告诉用户怎么重启（不假装没发生）。
     * 编译 SDK 34 的 Service 里还没有这个方法，所以不加 @Override（系统在 35+ 会按签名调到）。
     */
    public void onTimeout(int startId, int fgsType) {
        Log.w(TAG, "foreground service timeout, type=" + fgsType);
        stopWhenIdle = false;
        if (idleThread != null) idleThread.interrupt();
        update("系统已要求停止本机 Host（dataSync 前台服务时长限制），回 App 点「本机模式」可重启");
        HostNotifications.stopPoller();
        LocalHost.stop();
        stopForegroundCompat();
        stopSelf();
    }

    /**
     * T-71：把用户送到「忽略电池优化」的系统页面。
     * 有权限时直接弹本应用的申请框（ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS）；
     * 厂商 ROM 常把它弹成空白的，失败就退到列表页，至少能让用户手动找「咕叽DSH」。
     */
    private void openBatteryOptimizationSettings() {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                android.os.PowerManager pm = (android.os.PowerManager) getSystemService(POWER_SERVICE);
                boolean ignoring = pm != null && pm.isIgnoringBatteryOptimizations(getPackageName());
                Intent intent = new Intent();
                if (ignoring) {
                    intent.setAction(android.provider.Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS);
                    update("已在电池优化白名单里；如仍被杀，去厂商「自启动/后台运行」里放开");
                } else {
                    intent.setAction(android.provider.Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS);
                    intent.setData(android.net.Uri.parse("package:" + getPackageName()));
                }
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                startActivity(intent);
                return;
            }
        } catch (Exception e) {
            Log.w(TAG, "battery opt intent failed: " + e.getMessage());
        }
        try {
            Intent fallback = new Intent(android.provider.Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS);
            fallback.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(fallback);
        } catch (Exception e) {
            Log.w(TAG, "battery opt fallback failed: " + e.getMessage());
        }
    }

    private void stopForegroundCompat() {        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            stopForeground(STOP_FOREGROUND_REMOVE);
        } else {
            stopForeground(true);
        }
    }

    @Override
    public void onDestroy() {
        Log.i(TAG, "service destroyed");
        stopWhenIdle = false;
        stopKeepAlive();
        HostNotifications.stopPoller();
        LocalHost.stop();
        workerRunning = false;
        if (worker != null) worker.interrupt();
        if (idleThread != null) idleThread.interrupt();
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
