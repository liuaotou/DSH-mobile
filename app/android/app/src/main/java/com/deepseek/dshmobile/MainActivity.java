package com.deepseek.dshmobile;

import android.app.DownloadManager;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.CookieManager;
import android.webkit.URLUtil;
import android.webkit.ValueCallback;
import android.webkit.WebView;
import android.widget.FrameLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.net.HttpURLConnection;
import java.net.URL;

import com.getcapacitor.BridgeActivity;

/**
 * 咕叽DSH 手机壳的入口。
 *
 * 三件事：
 * 1. 默认加载 www/index.html（连接页）；
 * 2. 支持 `adb … --es dsh_url "<url>"` 直接进（开发 / T-33 扫码配对通道）；
 * 3. 返回键：侧栏开着 → 关侧栏；WebView 能后退 → 后退；否则退到后台（不直接杀进程）。
 */
public class MainActivity extends BridgeActivity {

    private static final String EXTRA_URL = "dsh_url";

    /**
     * T-75：钩 dsh 文件卡片的右键菜单，让灰掉的「使用默认应用打开 / 在文件夹显示」可用。
     * - 记录最后一次按下的文件路径（卡片里带 `aria-label="在侧边栏预览 /data/..."`
     *   或菜单里「复制文件路径」，都能拿到绝对路径）；
     * - MutationObserver 盯住菜单出现，把这两个按钮 disabled 去掉并绑到原生：
     *   「使用默认应用打开」→ window.DshmOpen.openPath(path)
     *   「在文件夹显示」   → window.DshmOpen.showFolder(path)
     */
    private static final String JS_FILE_TAP =
            "(function(){if(window.__dshmFileTap)return;window.__dshmFileTap=1;"
                    + "window.__dshmLastPath=null;"
                    + "function grabPath(el){try{var n=el;while(n&&n!==document.body){"
                    + "var al=n.getAttribute&&n.getAttribute('aria-label');"
                    + "if(al){var m=al.match(/(?:\\/data\\/data|\\/storage\\/emulated\\/0)\\/\\S+/);if(m)return m[0];}n=n.parentElement;}}catch(e){}return null;}"
                    + "document.addEventListener('pointerdown',function(e){try{var p=grabPath(e.target);if(p)window.__dshmLastPath=p;}catch(e){}},true);"
                    + "function patch(){try{var els=document.querySelectorAll('button,[role=button],[role=menuitem]');"
                    + "Array.prototype.forEach.call(els,function(b){"
                    + "if(b.__dshmPatched)return;var t=(b.textContent||'').trim();"
                    + "if(t!=='使用默认应用打开'&&t!=='在文件夹显示')return;b.__dshmPatched=1;"
                    + "b.disabled=false;b.removeAttribute('aria-disabled');b.style.opacity='1';b.style.pointerEvents='auto';"
                    + "var label=t;"
                    + "var h=function(ev){try{ev.stopPropagation();ev.preventDefault();}catch(e){}"
                    + "var now=Date.now();if(b.__dshmLast&&now-b.__dshmLast<1200)return;b.__dshmLast=now;"
                    + "var p=window.__dshmLastPath||'';"
                    + "try{if(label==='在文件夹显示'){window.DshmOpen.showFolder(p);}else{window.DshmOpen.openPath(p);}}catch(e){}};"
                    + "b.addEventListener('click',h,true);b.addEventListener('pointerup',h,true);b.addEventListener('touchend',h,true);"
                    + "});}catch(e){}}"
                    + "try{new MutationObserver(function(){patch();}).observe(document.body,{childList:true,subtree:true});}catch(e){}"
                    + "setInterval(patch,800);})()";

    /** 关掉侧栏/弹层的 JS：命中返回 true。判据是侧栏导航栏的 x 位移（实测：开=8px，关=-272px）。 */
    private static final String JS_CLOSE_OVERLAY =
            "(function(){"
                    + "var n=document.querySelector('nav[aria-label=\"全局面板\"]');"
                    + "if(n){var r=n.getBoundingClientRect();"
                    + "if(r.width>0&&r.x>-100){var b=document.querySelector('[aria-label=\"打开侧边栏\"]');"
                    + "if(b){b.click();return true;}}}"
                    + "var d=document.querySelector('[role=\"dialog\"]');"
                    + "if(d){var c=d.querySelector('[aria-label*=\"关闭\"],[aria-label*=\"Close\"],[aria-label*=\"close\"]');"
                    + "if(c){c.click();return true;}}"
                    + "return false;})()";

    /**
     * 登录弹窗垫片（2026-11-27，真机踩坑）。
     *
     * dsh 的账号登录是：`popup = window.open('about:blank','_blank')` → 等 Host 的
     * `account/startSignIn` 拿到 authorizeUrl → `popup.location.replace(authorizeUrl)`。
     * Android WebView 默认不支持多窗口，`window.open` 返回 null（或一个 about:blank），
     * 于是 authorizeUrl 永远没人打开，用户看到的就是「跳 about:blank / 登录失败」。
     *
     * 现在的做法：
     * - `window.open` 换成假弹窗，`location.replace/assign` 调用原生 `DshmAuth.open(url)`，
     *   由原生弹出一个 **对话框 WebView** 打开登录页（主页面不动 → Host 页面继续轮询登录结果）；
     * - 原生不可用时才退化成主 WebView 顶层导航。
     */
    private static final String JS_POPUP_SHIM =
            "(function(){"
                    + "if(window.__dshmPopupShim)return;"
                    + "window.__dshmPopupShim=true;"
                    + "window.open=function(){"
                    + "var go=function(u){"
                    + "try{if(window.DshmAuth&&window.DshmAuth.open){window.DshmAuth.open(String(u));return;}}catch(e){}"
                    + "location.href=u;};"
                    + "return {closed:false,opener:null,focus:function(){},blur:function(){},"
                    + "close:function(){window.__dshmPopupClosed=true},"
                    + "location:{href:'',replace:go,assign:go}};};"
                    + "})()";

    /** JS → Java 的登录窗口通道（只在 https://localhost 与自己的 Host 页面里使用）。 */
    private class AuthJsBridge {
        @android.webkit.JavascriptInterface
        public void open(String url) {
            if (url == null) return;
            if (!url.startsWith("https://platform.deepseek.com/")) return;
            runOnUiThread(() -> showAuthDialog(url));
        }
    }

    /**
     * JS → Java 的模式通道（T-69）。连接页在 https://localhost，Host 页在别的 origin，
     * localStorage 不共享；模式以原生 SharedPreferences 为准，页面冷启动时同步读一次。
     */
    private class ModeJsBridge {
        @android.webkit.JavascriptInterface
        public String getMode() {
            String mode = getSharedPreferences("dshm", MODE_PRIVATE).getString("lastMode", "");
            return "local".equals(mode) || "computer".equals(mode) ? mode : "";
        }
    }

    /** 用对话框 WebView 打开登录页：主页面（Host）保持加载，登录轮询不会被中断。 */
    private void showAuthDialog(String url) {
        android.webkit.WebView view = new android.webkit.WebView(this);
        view.getSettings().setJavaScriptEnabled(true);
        view.getSettings().setDomStorageEnabled(true);
        view.getSettings().setLoadWithOverviewMode(true);
        view.getSettings().setUseWideViewPort(true);
        android.app.Dialog dialog = new android.app.Dialog(this, android.R.style.Theme_DeviceDefault_Light_NoActionBar);
        view.setWebViewClient(new android.webkit.WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(android.webkit.WebView v, android.webkit.WebResourceRequest request) {
                String u = request.getUrl().toString();
                if (u.contains("/oauth/callback") || u.contains("/dsh/authorized")) {
                    // 平台完成授权：给页面 1.2s 渲染提示，然后关掉对话框回到 Host
                    new android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(dialog::dismiss, 1200);
                }
                return false;
            }
        });
        dialog.setContentView(view, new android.view.ViewGroup.LayoutParams(
                android.view.ViewGroup.LayoutParams.MATCH_PARENT, android.view.ViewGroup.LayoutParams.MATCH_PARENT));
        dialog.setOnDismissListener(d -> view.destroy());
        view.loadUrl(url);
        dialog.show();
    }

    private final android.os.Handler authHandler = new android.os.Handler(android.os.Looper.getMainLooper());
    private boolean authWatchRunning = false;
    private boolean modeSwitchInFlight = false;
    private long pausedAtMs = 0;
    /** T-70：通知点击带来的目标会话；页面就绪后自动在侧边栏点开。 */
    private String pendingSession = null;
    private int sessionJumpAttempts = 0;
    /** T-71：网络恢复回调（息屏/切网后靠它自愈）。 */
    private android.net.ConnectivityManager.NetworkCallback netCallback;
    private long lastNetReloadMs = 0;
    /** T-75：DownloadManager 完成广播 → 弹「分享」通知。 */
    private android.content.BroadcastReceiver downloadDone;
    private final Runnable authProbe = new Runnable() {
        @Override
        public void run() {
            WebView webView = getBridge() == null ? null : getBridge().getWebView();
            if (webView == null || !authWatchRunning) return;
            updateModeChip();
            String current = webView.getUrl();
            if (current != null && (current.startsWith("chrome-error") || current.startsWith("about:"))) {
                // 电脑连不上时 WebView 停在内部错误页（URL 是 chrome-error://），
                // 不处理就会一直卡着，返回键也只会退后台。直接送回连接页。
                loadConnectPage("?neterr=1");
                authHandler.postDelayed(this, 2000);
                return;
            }
            if (current != null && (current.startsWith("http://") || current.startsWith("https://"))) {
                // 每次探测都顺手装一遍登录弹窗垫片（幂等）
                webView.evaluateJavascript(JS_POPUP_SHIM, null);
                // T-75：记录「最后点过的文件卡片」，供 📂 按钮「用外部应用打开该文件」使用（幂等）。
                webView.evaluateJavascript(JS_FILE_TAP, null);
                webView.evaluateJavascript(
                        "(function(){var h=location.href||'';"
                                + "if(h.indexOf('chrome-error')===0)return 'neterr';"
                                + "if(h.indexOf('platform.deepseek.com')>0&&h.indexOf('/oauth/callback')>0)return 'oauth-done';"
                                + "var t=(document.body&&document.body.innerText||'').trim();"
                                + "if(t.indexOf('dsh web authentication required')===0&&t.length<300)return 'auth';"
                                + "return '';})()",
                        value -> {
                            if (value == null) return;
                            // 连不上（电脑 IP 变了 / 没开机 / 不在同一 WiFi）：别把用户扔在 WebView 的错误页上
                            if (value.contains("neterr")) {
                                loadConnectPage("?neterr=1");
                            } else if (value.contains("auth")) {
                                loadConnectPage("?expired=1");
                            } else if (value.contains("oauth-done")) {
                                // 登录回调页：Host 已在后台完成换取，回到 Host 页面看登录态
                                final String last = getSharedPreferences("dshm", MODE_PRIVATE).getString("lastTokenUrl", null);
                                webView.postDelayed(() -> {
                                    if (last != null && !last.isEmpty()) webView.loadUrl(last);
                                }, 2500);
                            }
                        });
            }
            authHandler.postDelayed(this, 2000);
        }
    };

    @Override
    public void onCreate(Bundle savedInstanceState) {
        // T-75：debug 包的 StrictMode 默认会拦「file:// 放进 Intent」（FileUriExposedException），
        // 而小米文件管理器 `FileExplorerTabActivity` 只有 file:// 才能定位到指定目录。
        // release 包本来不检测，这里显式关掉该检测即可（不改变任何安全边界，文件仍受存储权限约束）。
        try {
            android.os.StrictMode.setVmPolicy(new android.os.StrictMode.VmPolicy.Builder().build());
        } catch (Throwable ignored) {
        }
        registerPlugin(DshmPlugin.class);
        super.onCreate(savedInstanceState);
        styleStatusBar();
        applyDeepLink(getIntent(), 400);
        handleShare(getIntent());
        installDownloadHandler(600);
        // 登录弹窗用的 JS→Java 通道（页面里 window.DshmAuth.open(url)）
        if (getBridge() != null && getBridge().getWebView() != null) {
            getBridge().getWebView().addJavascriptInterface(new AuthJsBridge(), "DshmAuth");
            getBridge().getWebView().addJavascriptInterface(new ModeJsBridge(), "DshmMode");
            getBridge().getWebView().addJavascriptInterface(new BlobJsBridge(), "DshmBlob");
            getBridge().getWebView().addJavascriptInterface(new OpenJsBridge(), "DshmOpen");
        }
        installModeChip();
        installCameraChip();
        maybeAskNotifications();
        requestAllFilesAccessOnce();
        installNetworkWatch();
        installDownloadWatch();
        pendingSession = getIntent() == null ? null : getIntent().getStringExtra("dshm_session");
    }

    /**
     * T-69：本机 Host 的状态全靠前台服务通知显示（「等待本轮结束」也在里面）。
     * Android 13+ 没给 POST_NOTIFICATIONS 时，通知连抽屉都进不去 —— 只申请一次。
     */
    /**
     * 工作区要能被外部文件管理器访问 → 需要「所有文件访问」(MANAGE_EXTERNAL_STORAGE)。
     * 只主动跳一次设置页（用户授权后重启 App 才会切到 /storage/emulated/0/DSH）。
     */
    private void requestAllFilesAccessOnce() {
        if (Build.VERSION.SDK_INT < 30) return;
        try {
            if (android.os.Environment.isExternalStorageManager()) return;
        } catch (Throwable t) {
            return;
        }
        if (getSharedPreferences("dshm", MODE_PRIVATE).getBoolean("askedAllFiles", false)) return;
        getSharedPreferences("dshm", MODE_PRIVATE).edit().putBoolean("askedAllFiles", true).apply();
        try {
            Intent i = new Intent(android.provider.Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION);
            i.setData(Uri.parse("package:" + getPackageName()));
            startActivity(i);
            Toast.makeText(this, "请允许「所有文件访问」，重启后工作区放到 /storage/emulated/0/DSH",
                    Toast.LENGTH_LONG).show();
        } catch (Exception e) {
            try {
                startActivity(new Intent(android.provider.Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION));
            } catch (Exception ignored) {
            }
        }
    }

    private void maybeAskNotifications() {
        if (Build.VERSION.SDK_INT < 33) return;
        if (checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) return;
        requestPermissions(new String[]{android.Manifest.permission.POST_NOTIFICATIONS}, 6901);
    }

    /**
     * T-43/T-75：WebView 默认不处理下载（点了没反应）。这里把下载交给系统 DownloadManager，
     * 带上 WebView 的 cookie（文件路由要登录态），存到 公共 Download/DSH/，
     * 完成后通知栏可点开（等同「用其他应用打开」）。
     */
    private void installDownloadHandler(long delayMs) {
        if (getBridge() == null || getBridge().getWebView() == null) return;
        final WebView webView = getBridge().getWebView();
        webView.postDelayed(() -> {
            webView.setDownloadListener((url, userAgent, contentDisposition, mimeType, contentLength) -> {
                android.util.Log.i("Dshm", "download listener fired: " + url);
                try {
                    String dlName = URLUtil.guessFileName(url, contentDisposition, mimeType);
                    String dlMime = (mimeType == null || mimeType.isEmpty()) ? "application/octet-stream" : mimeType;
                    // T-75 修：dsh 产物是 blob: URL（URL.createObjectURL），DownloadManager 拿不到，
                    // 必须在页面里 fetch 出字节再交给原生保存。见 BlobJsBridge.save()。
                    if (url.startsWith("blob:")) {
                        String js = "(function(){try{fetch(" + jsStr(url) + ").then(function(r){return r.blob();})"
                                + ".then(function(b){var fr=new FileReader();fr.onload=function(){var s=fr.result;"
                                + "var i=s.indexOf(',');var b64=s.slice(i+1);"
                                + "if(window.DshmBlob){window.DshmBlob.save(" + jsStr(dlName) + "," + jsStr(dlMime) + ",b64);}"
                                + "};fr.readAsDataURL(b);}).catch(function(e){console.log('blob fetch err '+e);});}catch(e){}})()";
                        webView.evaluateJavascript(js, null);
                        Toast.makeText(this, "正在保存文件…", Toast.LENGTH_SHORT).show();
                        return;
                    }
                    if (!url.startsWith("http://") && !url.startsWith("https://")) {
                        Toast.makeText(this, "这种下载地址暂不支持：" + url.substring(0, Math.min(30, url.length())), Toast.LENGTH_LONG).show();
                        return;
                    }
                    DownloadManager.Request request = new DownloadManager.Request(Uri.parse(url));
                    String cookie = CookieManager.getInstance().getCookie(url);
                    if (cookie != null && !cookie.isEmpty()) request.addRequestHeader("Cookie", cookie);
                    String name = dlName;
                    request.setTitle(name);
                    request.setDescription("咕叽DSH 下载");
                    request.setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED);
                    request.setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, "DSH/" + name);
                    if (mimeType != null && !mimeType.isEmpty()) request.setMimeType(mimeType);
                    DownloadManager manager = (DownloadManager) getSystemService(DOWNLOAD_SERVICE);
                    manager.enqueue(request);
                    Toast.makeText(this, "开始下载：" + name, Toast.LENGTH_SHORT).show();
                } catch (Exception error) {
                    Toast.makeText(this, "下载失败：" + error.getMessage(), Toast.LENGTH_LONG).show();
                }
            });
        }, delayMs);
    }

    // ---------------------------------------------------------------- T-71 保活 / 自愈

    /**
     * T-71：网络可用性回调。
     *
     * Doze / 息屏 / 切 WiFi↔流量之后，WebView 里那条长连接（SSE）经常已经死了但页面不知道，
     * 用户再打开就是「消息不更新、必须杀进程」。这里在网络重新可用时用上次那条 token URL
     * 重新导航一次（不 reload 裸地址：没 cookie 会 401）。
     *
     * 只在「App 不前台」时做：前台时页面自己的重连逻辑更快，贸然整页导航会打断正在输入的草稿。
     */
    private void installNetworkWatch() {
        if (netCallback != null) return;
        android.net.ConnectivityManager cm =
                (android.net.ConnectivityManager) getSystemService(CONNECTIVITY_SERVICE);
        if (cm == null) return;
        netCallback = new android.net.ConnectivityManager.NetworkCallback() {
            @Override
            public void onAvailable(android.net.Network network) {
                runOnUiThread(MainActivity.this::onNetworkBack);
            }
        };
        try {
            cm.registerDefaultNetworkCallback(netCallback);
            android.util.Log.i("DshmKeepAlive", "network callback registered");
        } catch (Exception e) {
            android.util.Log.w("DshmKeepAlive", "register failed: " + e.getMessage());
            netCallback = null;
        }
    }

    private void onNetworkBack() {
        if (pausedAtMs == 0) return;
        WebView webView = getBridge() == null ? null : getBridge().getWebView();
        if (webView == null) return;
        String current = webView.getUrl();
        if (current == null || !(current.startsWith("http://") || current.startsWith("https://"))) return;
        long now = android.os.SystemClock.elapsedRealtime();
        if (now - lastNetReloadMs < 15000) return;
        String last = getSharedPreferences("dshm", MODE_PRIVATE).getString("lastTokenUrl", null);
        if (last == null || last.isEmpty() || !last.startsWith("http")) return;
        lastNetReloadMs = now;
        android.util.Log.i("DshmKeepAlive", "network available while background, reconnecting");
        webView.postDelayed(() -> {
            if (getBridge() != null && getBridge().getWebView() != null) {
                getBridge().getWebView().loadUrl(last);
            }
        }, 800);
    }

    /** T-75：监听 DownloadManager 完成广播，弹一条带「分享」动作的通知。 */
    private void installDownloadWatch() {
        if (downloadDone != null) return;
        downloadDone = new android.content.BroadcastReceiver() {
            @Override
            public void onReceive(android.content.Context context, Intent intent) {
                if (intent == null) return;
                if (!DownloadManager.ACTION_DOWNLOAD_COMPLETE.equals(intent.getAction())) return;
                long id = intent.getLongExtra(DownloadManager.EXTRA_DOWNLOAD_ID, -1);
                try {
                    DownloadShares.onComplete(context, id);
                } catch (Exception e) {
                    android.util.Log.w("DshmShare", "complete handler failed: " + e.getMessage());
                }
            }
        };
        Intent target = registerReceiverCompat(downloadDone,
                new android.content.IntentFilter(DownloadManager.ACTION_DOWNLOAD_COMPLETE));
        if (target == null) {
            android.util.Log.w("DshmShare", "register download receiver failed");
            downloadDone = null;
        }
    }

    private Intent registerReceiverCompat(android.content.BroadcastReceiver receiver,
                                          android.content.IntentFilter filter) {
        try {
            if (Build.VERSION.SDK_INT >= 33) {
                return registerReceiver(receiver, filter, android.content.Context.RECEIVER_NOT_EXPORTED);
            }
            return registerReceiver(receiver, filter);
        } catch (Exception e) {
            android.util.Log.w("DshmShare", "registerReceiver: " + e.getMessage());
            return null;
        }
    }

    @Override
    public void onDestroy() {
        if (netCallback != null) {
            try {
                android.net.ConnectivityManager cm =
                        (android.net.ConnectivityManager) getSystemService(CONNECTIVITY_SERVICE);
                if (cm != null) cm.unregisterNetworkCallback(netCallback);
            } catch (Exception ignored) {
            }
            netCallback = null;
        }
        if (downloadDone != null) {
            try {
                unregisterReceiver(downloadDone);
            } catch (Exception ignored) {
            }
            downloadDone = null;
        }
        super.onDestroy();
    }

    // ---------------------------------------------------------------- T-69 模式切换

    private TextView modeChip;

    /** 在 Host 页面右下角放一个小切换按钮（本地 ↔ 电脑）。连接页上不显示。 */
    private void installModeChip() {
        if (modeChip != null || getBridge() == null || getBridge().getWebView() == null) return;
        final float density = getResources().getDisplayMetrics().density;
        modeChip = new TextView(this);
        modeChip.setText("⇄ 电脑");
        modeChip.setTextColor(Color.WHITE);
        modeChip.setTextSize(13);
        modeChip.setGravity(Gravity.CENTER);
        modeChip.setPadding((int) (14 * density), (int) (8 * density), (int) (14 * density), (int) (8 * density));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(Color.parseColor("#4D6BFE"));
        bg.setCornerRadius(20 * density);
        modeChip.setBackground(bg);
        modeChip.setElevation(6 * density);
        modeChip.setVisibility(View.GONE);
        modeChip.setContentDescription("切换本机/电脑模式");
        modeChip.setOnClickListener(v -> onModeChipClick());
        ViewGroup root = findViewById(android.R.id.content);
        if (root == null) return;
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.gravity = Gravity.BOTTOM | Gravity.END;
        lp.rightMargin = (int) (16 * density);
        lp.bottomMargin = (int) (230 * density);
        root.addView(modeChip, lp);
    }

    // ---------------------------------------------------------------- T-72 语音输入

    private TextView voiceChip;
    private android.speech.SpeechRecognizer speech;

    // T-73：拍照按钮（用户反馈「加号只有选择文件、没有拍照」）——用浮动按钮自建，拍完存工作区 shared/。
    private TextView cameraChip;
    private java.io.File pendingCameraFile;
    private static final int REQ_CAMERA_CAPTURE = 6903;
    private static final int REQ_CAMERA_PERM = 6904;
    /** T-75：打开外部文件管理器到 Download/DSH（替代 dsh 那两个灰掉的按钮）。 */
    private TextView folderChip;
    /** T-75：页面里最近一次点过的文件名（JS 注入记录），用于「用外部应用打开该文件」。 */
    private volatile String lastTouchedFile;

    /**
     * T-72：Host 页右下角加一个麦克风小按钮，点一下说一句，识别结果**插到当前光标处**。
     *
     * 为什么用「向焦点元素注入」而不是自己做输入框：dsh 的输入框是 React 受控组件，
     * 直接改 value 会被下一次渲染覆盖；但 `document.execCommand('insertText')` 会走浏览器
     * 原生输入路径并触发 input 事件，React 能收到。这是唯一不改上游 UI 的可行做法。
     * 没有焦点元素时不猜位置，直接提示用户先点一下输入框。
     */
    private void installVoiceChip() {
        if (voiceChip != null || getBridge() == null || getBridge().getWebView() == null) return;
        final float density = getResources().getDisplayMetrics().density;
        voiceChip = new TextView(this);
        voiceChip.setText("🎤");
        voiceChip.setTextSize(16);
        voiceChip.setGravity(Gravity.CENTER);
        voiceChip.setPadding((int) (12 * density), (int) (8 * density), (int) (12 * density), (int) (8 * density));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(Color.parseColor("#111827"));
        bg.setCornerRadius(20 * density);
        voiceChip.setBackground(bg);
        voiceChip.setElevation(6 * density);
        voiceChip.setVisibility(View.GONE);
        voiceChip.setContentDescription("语音输入");
        voiceChip.setOnClickListener(v -> onVoiceChipClick());
        ViewGroup root = findViewById(android.R.id.content);
        if (root == null) return;
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.gravity = Gravity.BOTTOM | Gravity.END;
        lp.rightMargin = (int) (16 * density);
        lp.bottomMargin = (int) (300 * density);
        root.addView(voiceChip, lp);
    }

    private void onVoiceChipClick() {
        if (Build.VERSION.SDK_INT < 21) {
            Toast.makeText(this, "系统版本太低，不支持语音输入", Toast.LENGTH_SHORT).show();
            return;
        }
        if (checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{android.Manifest.permission.RECORD_AUDIO}, 6902);
            return;
        }
        startVoice();
    }

    private void startVoice() {
        try {
            if (speech == null) {
                if (!android.speech.SpeechRecognizer.isRecognitionAvailable(this)) {
                    Toast.makeText(this, "这台手机没有语音识别服务（可能没装 Google/讯飞语音）", Toast.LENGTH_LONG).show();
                    return;
                }
                speech = android.speech.SpeechRecognizer.createSpeechRecognizer(this);
                speech.setRecognitionListener(new android.speech.RecognitionListener() {
                    @Override public void onReadyForSpeech(Bundle params) {
                        setVoiceChipText("🎙 听…");
                    }
                    @Override public void onBeginningOfSpeech() {}
                    @Override public void onRmsChanged(float rmsdB) {}
                    @Override public void onBufferReceived(byte[] buffer) {}
                    @Override public void onEndOfSpeech() {
                        setVoiceChipText("🎤");
                    }
                    @Override public void onError(int error) {
                        setVoiceChipText("🎤");
                        Toast.makeText(MainActivity.this, voiceError(error), Toast.LENGTH_SHORT).show();
                    }
                    @Override public void onResults(Bundle results) {
                        setVoiceChipText("🎤");
                        java.util.ArrayList<String> list =
                                results.getStringArrayList(android.speech.SpeechRecognizer.RESULTS_RECOGNITION);
                        if (list == null || list.isEmpty()) return;
                        insertIntoEditor(list.get(0));
                    }
                    @Override public void onPartialResults(Bundle partialResults) {}
                    @Override public void onEvent(int eventType, Bundle params) {}
                });
            }
            android.content.Intent intent = new android.content.Intent(
                    android.speech.RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
            intent.putExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                    android.speech.RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
            intent.putExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE, "zh-CN");
            intent.putExtra(android.speech.RecognizerIntent.EXTRA_PARTIAL_RESULTS, false);
            speech.startListening(intent);
        } catch (Exception e) {
            setVoiceChipText("🎤");
            Toast.makeText(this, "语音识别起不来：" + e.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    private void setVoiceChipText(String text) {
        if (voiceChip != null) runOnUiThread(() -> voiceChip.setText(text));
    }

    private String voiceError(int error) {
        switch (error) {
            case android.speech.SpeechRecognizer.ERROR_NO_MATCH:
                return "没听清，再说一次";
            case android.speech.SpeechRecognizer.ERROR_SPEECH_TIMEOUT:
                return "没听到声音";
            case android.speech.SpeechRecognizer.ERROR_NETWORK:
            case android.speech.SpeechRecognizer.ERROR_NETWORK_TIMEOUT:
                return "识别需要联网（系统语音服务要连网）";
            case android.speech.SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS:
                return "没有录音权限";
            default:
                return "识别失败（错误码 " + error + "）";
        }
    }

    /** 把识别出的文字插到 WebView 里当前焦点元素的光标处（见上面为什么用 execCommand）。 */
    private void insertIntoEditor(final String text) {
        WebView webView = getBridge() == null ? null : getBridge().getWebView();
        if (webView == null) return;
        final String escaped = text.replace("\\", "\\\\").replace("'", "\\'")
                .replace("\n", "\\n").replace("\r", "");
        String js = "(function(t){"
                + "var el=document.activeElement;"
                + "if(!el||el===document.body)return 'noel';"
                + "if(el.isContentEditable){el.focus();"
                + "var ok=document.execCommand('insertText',false,t);"
                + "if(!ok){var s=window.getSelection();if(s&&s.rangeCount){var r=s.getRangeAt(0);"
                + "r.deleteContents();r.insertNode(document.createTextNode(t));s.collapseToEnd();}}"
                + "return 'ce';}"
                + "if(el.tagName==='TEXTAREA'||el.tagName==='INPUT'){"
                + "var a=el.selectionStart==null?el.value.length:el.selectionStart;"
                + "var b=el.selectionEnd==null?a:el.selectionEnd;"
                + "el.value=el.value.slice(0,a)+t+el.value.slice(b);"
                + "el.selectionStart=el.selectionEnd=a+t.length;"
                + "el.dispatchEvent(new Event('input',{bubbles:true}));return 'input';}"
                + "return 'none';})('" + escaped + "')";
        webView.evaluateJavascript(js, value -> {
            String v = value == null ? "" : value;
            if (v.contains("noel") || v.contains("none")) {
                Toast.makeText(this, "先点一下输入框，再点麦克风", Toast.LENGTH_SHORT).show();
            }
        });
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == 6902) {
            boolean granted = grantResults.length > 0 && grantResults[0] == PackageManager.PERMISSION_GRANTED;
            if (granted) {
                startVoice();
            } else {
                Toast.makeText(this, "没有录音权限，语音输入用不了", Toast.LENGTH_LONG).show();
            }
        }
        if (requestCode == REQ_CAMERA_PERM) {
            boolean granted = grantResults.length > 0 && grantResults[0] == PackageManager.PERMISSION_GRANTED;
            if (granted) {
                launchCamera();
            } else {
                Toast.makeText(this, "没有相机权限，拍照用不了", Toast.LENGTH_LONG).show();
            }
        }
    }

    /** 只在 Host 页面显示；按当前是 127.0.0.1 还是电脑地址决定文案。 */
    private void updateModeChip() {        if (modeChip == null || getBridge() == null || getBridge().getWebView() == null) return;
        WebView webView = getBridge().getWebView();
        String current = webView.getUrl();
        String lastUrl = getSharedPreferences("dshm", MODE_PRIVATE).getString("lastTokenUrl", null);
        String hostOrigin = originOf(lastUrl);
        String localUrl = getBridge().getLocalUrl();
        boolean localPage = current != null && localUrl != null && current.startsWith(localUrl);
        boolean hostPage = current != null && !localPage && hostOrigin != null && current.startsWith(hostOrigin);
        if (!hostPage) {
            modeChip.setVisibility(View.GONE);
            if (cameraChip != null) cameraChip.setVisibility(View.GONE);
            if (folderChip != null) folderChip.setVisibility(View.GONE);
            return;
        }
        boolean local = current.contains("//127.0.0.1") || current.contains("//localhost");
        modeChip.setText(local ? "⇄ 电脑" : "⇄ 本机");
        modeChip.setVisibility(View.VISIBLE);
        if (cameraChip != null) cameraChip.setVisibility(View.VISIBLE);
        if (folderChip != null) folderChip.setVisibility(View.VISIBLE);
    }

    /**
     * 本机 → 电脑：先探一下电脑在不在（2.5 秒），连不上就留在本机并提示；
     * 连得上才**立即**跳电脑，本机 Host 交给前台服务「等本轮结束再停」。
     * 电脑 → 本地：回连接页（?switch=local），由它拉起本机 Host，避免在这里同步等解压。
     */
    private void onModeChipClick() {
        WebView webView = getBridge() == null ? null : getBridge().getWebView();
        if (webView == null || webView.getUrl() == null) return;
        String current = webView.getUrl();
        boolean local = current.contains("//127.0.0.1") || current.contains("//localhost");
        if (local) {
            final String target = getSharedPreferences("dshm", MODE_PRIVATE).getString("lastComputerUrl", null);
            if (target == null || target.isEmpty()) {
                loadConnectPage("?switch=computer");
                return;
            }
            if (!ConnectionPolicy.allowed(this, target)) {
                Toast.makeText(this, ConnectionPolicy.rejection(target), Toast.LENGTH_LONG).show();
                return;
            }
            if (modeSwitchInFlight) return;
            modeSwitchInFlight = true;
            Toast.makeText(this, "正在检查电脑…", Toast.LENGTH_SHORT).show();
            new Thread(() -> {
                final boolean reachable = probeHost(target);
                runOnUiThread(() -> {
                    modeSwitchInFlight = false;
                    if (!reachable) {
                        // 用户 2026-11-27 反馈：电脑没开时切过去是一张「网页无法访问」的死页，还退不出来。
                        // 现在连不上就不切，Host 继续留在本机跑。
                        Toast.makeText(this, "电脑连不上（没开机 / 换了 WiFi / 防火墙），仍留在本机模式",
                                Toast.LENGTH_LONG).show();
                        return;
                    }
                    android.content.Intent stop = new android.content.Intent(this, LocalHostService.class);
                    stop.setAction(LocalHostService.ACTION_STOP_WHEN_IDLE);
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) startForegroundService(stop);
                    else startService(stop);
                    // 直接 loadUrl 绕过了 DshmPlugin.connect，这里补上它做的三件事：
                    // 记 lastTokenUrl（reload / 切换按钮的判据）、清旧 cookie（避免 401）、落盘模式。
                    if (target.contains("token=")) {
                        CookieManager cm = CookieManager.getInstance();
                        cm.removeAllCookies(null);
                        cm.flush();
                    }
                    getSharedPreferences("dshm", MODE_PRIVATE).edit()
                            .putString("lastTokenUrl", target)
                            .putString("lastMode", "computer")
                            .apply();
                    webView.loadUrl(target);
                });
            }, "dshm-probe-computer").start();
        } else {
            getSharedPreferences("dshm", MODE_PRIVATE).edit().putString("lastMode", "local").apply();
            loadConnectPage("?switch=local");
        }
    }

    /** 电脑是否可达：任何 HTTP 响应（含 401/303）都算通；连不上/超时返回 false。 */
    private boolean probeHost(String url) {
        HttpURLConnection conn = null;
        try {
            URL u = new URL(url);
            String origin = u.getProtocol() + "://" + u.getAuthority() + "/";
            conn = (HttpURLConnection) new URL(origin).openConnection();
            conn.setConnectTimeout(2500);
            conn.setReadTimeout(2500);
            conn.setInstanceFollowRedirects(false);
            conn.setRequestMethod("GET");
            return conn.getResponseCode() > 0;
        } catch (Exception e) {
            return false;
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    /**
     * 每次冷启动先清掉 WebView 的 cookie。
     * 原因：Host 重启后旧 cookie 会变成「无效凭证」，带 ?token= 的 URL 也会被它顶成 401，
     * 用户就卡在「进不去」。清掉之后 token 会重新换一张有效 cookie（token 在同一个 Host 进程里可重复用）。
     */
    private void clearWebViewCookies() {
        android.webkit.CookieManager cm = android.webkit.CookieManager.getInstance();
        cm.removeAllCookies(null);
        cm.flush();
    }

    @Override
    public void onResume() {
        super.onResume();
        HostNotifications.setForeground(true);
        startAuthWatch();
        maybeReloadAfterAway();
        scheduleSessionJump();
    }

    /**
     * T-70：通知点击后跳到指定会话。
     * dsh 的会话行带 `data-row-key="session:<id>"`；如果侧边栏没开，先点开再点会话。
     * 页面可能还没加载完，失败会重试 4 次。
     */
    private void scheduleSessionJump() {
        if (pendingSession == null || pendingSession.isEmpty()) return;
        if (sessionJumpAttempts >= 4) {
            pendingSession = null;
            return;
        }
        sessionJumpAttempts++;
        authHandler.postDelayed(() -> {
            WebView webView = getBridge() == null ? null : getBridge().getWebView();
            if (webView == null) return;
            final String id = pendingSession.replaceAll("[^A-Za-z0-9_-]", "");
            if (id.isEmpty()) {
                pendingSession = null;
                return;
            }
            String js = "(function(){var id='" + id + "';"
                    + "var sel='[role=\"treeitem\"][data-row-key=\"session:'+id+'\"]';"
                    + "var el=document.querySelector(sel);"
                    + "if(el){el.click();var c=document.querySelector('[aria-label=\"收起侧边栏\"]');if(c)c.click();return 'ok';}"
                    + "var o=document.querySelector('[aria-label=\"打开侧边栏\"]');"
                    + "if(o){o.click();return 'opening';}"
                    + "return 'no';})()";
            webView.evaluateJavascript(js, value -> {
                if (value != null && value.contains("ok")) {
                    pendingSession = null;
                    sessionJumpAttempts = 0;
                } else if (sessionJumpAttempts < 4) {
                    scheduleSessionJump();
                }
            });
        }, 1200);
    }

    @Override
    public void onPause() {
        HostNotifications.setForeground(false);
        pausedAtMs = android.os.SystemClock.elapsedRealtime();
        stopAuthWatch();
        // 关键：WebView 的 cookie 默认只驻留在内存，进程被系统杀掉前没 flush 就会丢。
        // dsh 的登录 cookie 有 30 天 Max-Age，flush 之后 App 冷启动才能免配对。
        try {
            android.webkit.CookieManager.getInstance().flush();
        } catch (Exception ignored) {
        }
        super.onPause();
    }

    /**
     * 回到前台时刷新：WebView 在后台会被系统挂起，dsh 的事件流（SSE）断掉后不会自己补课，
     * 表现就是「必须杀掉 App 重进才看到新消息」（用户 2026-11-14 反馈）。
     * 离开超过 4 秒就**用上次那条带 token 的 URL 重新导航**（不能 reload 裸地址：没有 cookie 会 401）。
     * TODO(T-34)：换成设备令牌后，改成重连事件流，不要整页重载。
     */
    private void maybeReloadAfterAway() {
        if (pausedAtMs == 0) return;
        long away = android.os.SystemClock.elapsedRealtime() - pausedAtMs;
        pausedAtMs = 0;
        if (away < 4000) return;
        final WebView webView = getBridge() == null ? null : getBridge().getWebView();
        if (webView == null) return;
        final String current = webView.getUrl();
        if (current == null || !(current.startsWith("http://") || current.startsWith("https://"))) return;
        final String lastTokenUrl = getSharedPreferences("dshm", MODE_PRIVATE).getString("lastTokenUrl", null);
        // T-35：已配对电脑 → 先用设备令牌换一条新登录 URL，Host 重启也不用重扫。
        final String deviceBase = DevicePairing.baseUrl(this);
        if (deviceBase != null && current.startsWith(deviceBase) && DevicePairing.hasToken(this)) {
            new Thread(() -> {
                final DevicePairing.SessionResult fresh = DevicePairing.session(this);
                webView.post(() -> {
                    if (fresh.url != null) {
                        webView.loadUrl(fresh.url);
                    } else if (fresh.unauthorized) {
                        CookieManager cm = CookieManager.getInstance();
                        cm.removeAllCookies(null);
                        cm.flush();
                        loadConnectPage("?expired=1");
                    } else if (lastTokenUrl != null && !lastTokenUrl.isEmpty()) {
                        webView.loadUrl(lastTokenUrl);
                    } else {
                        webView.reload();
                    }
                });
            }, "dshm-device-resume").start();
            return;
        }
        webView.post(() -> {
            if (lastTokenUrl != null && !lastTokenUrl.isEmpty()) {
                webView.loadUrl(lastTokenUrl);
            } else {
                webView.reload();
            }
        });
    }

    /**
     * dsh 的登录态是进程级 session cookie，App 重启后常已失效；401 时页面只有一行英文。
     * 前台每 2 秒探一次（只读 body 文本前 80 字），命中就回到连接页并提示重新粘贴。
     * TODO(T-34)：换成设备令牌后，这里改成「自动续期」。
     */
    private void startAuthWatch() {
        if (authWatchRunning) return;
        authWatchRunning = true;
        authHandler.postDelayed(authProbe, 2000);
    }

    private void stopAuthWatch() {
        authWatchRunning = false;
        authHandler.removeCallbacks(authProbe);
    }

    /** 从一条 URL 取 scheme://host[:port]，用于判断"当前是不是 Host 页面"。 */
    private static String originOf(String url) {
        if (url == null) return null;
        try {
            android.net.Uri uri = android.net.Uri.parse(url);
            String scheme = uri.getScheme();
            String authority = uri.getAuthority();
            if (scheme == null || authority == null) return null;
            return scheme + "://" + authority;
        } catch (Exception e) {
            return null;
        }
    }

    /** 回到本地连接页；query 形如 "?expired=1"。 */
    private void loadConnectPage(String query) {
        if (getBridge() == null || getBridge().getWebView() == null) return;
        getBridge().getWebView().loadUrl(getBridge().getLocalUrl() + "/" + query);
    }

    /** 状态栏跟页面一样是浅色底 + 深色字。 */
    private void styleStatusBar() {
        getWindow().setStatusBarColor(Color.WHITE);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            View decor = getWindow().getDecorView();
            decor.setSystemUiVisibility(View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR);
        }
    }

    @Override
    public void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        if (intent != null) {
            String session = intent.getStringExtra("dshm_session");
            if (session != null && !session.isEmpty()) {
                pendingSession = session;
                sessionJumpAttempts = 0;
            }
        }
        applyDeepLink(intent, 0);
        handleShare(intent);
    }

    /**
     * T-74：从别的应用分享进来（相册选图 / 浏览器分享网页 / 微信里发文件）。
     * 落盘到 `files/work/shared/`，然后提示用户在对话里 @ 引用 —— 见 {@link ShareIntake}。
     */
    private void handleShare(Intent intent) {
        if (intent == null) return;
        final String action = intent.getAction();
        if (!Intent.ACTION_SEND.equals(action) && !Intent.ACTION_SEND_MULTIPLE.equals(action)) return;
        new Thread(() -> {
            final String msg;
            try {
                msg = ShareIntake.accept(this, intent);
            } catch (Throwable t) {
                android.util.Log.w("DshmShareIn", "share intake crashed: " + t);
                runOnUiThread(() -> Toast.makeText(this, "接收分享失败：" + t.getClass().getSimpleName(),
                        Toast.LENGTH_LONG).show());
                return;
            }
            if (msg != null) {
                runOnUiThread(() -> Toast.makeText(this, msg, Toast.LENGTH_LONG).show());
            }
        }, "dshm-share-in").start();
    }

    /** 把 intent 里的 dsh_url 交给连接页（带 ?dshm_url=），由页面保存后再跳。 */
    private void applyDeepLink(Intent intent, long delayMs) {
        if (intent == null) return;
        final String url = intent.getStringExtra(EXTRA_URL);
        if (url == null || url.isEmpty()) return;
        if (getBridge() == null || getBridge().getWebView() == null) return;
        // 新 token 进来先清旧 cookie：避免旧 cookie 把这次带 token 的导航顶成 401。
        // （普通冷启动**不要**清：dsh 的登录 cookie 有 30 天 Max-Age，清了就得重新配对。）
        clearWebViewCookies();
        final String localUrl = getBridge().getLocalUrl();
        final String target = localUrl + "/?dshm_url=" + Uri.encode(url);
        getSharedPreferences("dshm", MODE_PRIVATE).edit().putString("lastTokenUrl", url).apply();
        getBridge().getWebView().postDelayed(() -> {
            if (getBridge() != null && getBridge().getWebView() != null) {
                getBridge().getWebView().loadUrl(target);
            }
        }, delayMs);
        // 登录成功后 cookie 立刻落盘，避免用户刚连上就杀进程导致丢登录态
        getBridge().getWebView().postDelayed(() -> {
            try {
                android.webkit.CookieManager.getInstance().flush();
            } catch (Exception ignored) {
            }
        }, delayMs + 6000);
    }

    @Override
    public void onBackPressed() {
        WebView webView = getBridge() == null ? null : getBridge().getWebView();
        if (webView == null) {
            super.onBackPressed();
            return;
        }
        webView.evaluateJavascript(JS_CLOSE_OVERLAY, new ValueCallback<String>() {
            @Override
            public void onReceiveValue(String value) {
                if ("true".equals(value)) return;
                String current = webView.getUrl();
                // 电脑连不上时的内部错误页：返回键送回连接页，而不是退后台（用户 2026-11-27 反馈）。
                if (current != null && (current.startsWith("chrome-error") || current.startsWith("about:"))) {
                    loadConnectPage("?neterr=1");
                    return;
                }
                boolean remote = current != null
                        && (current.startsWith("http://") || current.startsWith("https://"));
                // 本地页面（连接页 / 容量说明 / 扫码页）在 https://localhost 上，不能算"远端"，
                // 否则返回键会直接把 App 退到后台（用户 2026-11-27 反馈：说明页没有返回按钮）。
                String localOrigin = getBridge() == null ? null : getBridge().getLocalUrl();
                boolean localPage = current != null && localOrigin != null && current.startsWith(localOrigin);
                String lastUrl = getSharedPreferences("dshm", MODE_PRIVATE).getString("lastTokenUrl", null);
                String hostOrigin = originOf(lastUrl);
                boolean hostPage = current != null && hostOrigin != null && current.startsWith(hostOrigin);
                if (localPage) {
                    // 连接页/说明页：能回就回，回不了就退到后台
                    if (webView.canGoBack()) webView.goBack();
                    else moveTaskToBack(true);
                } else if (hostPage) {
                    // Host 页面：退到后台（不要在 Host 和连接页之间来回跳）
                    moveTaskToBack(true);
                } else if (remote) {
                    // 第三方页面（例如 platform.deepseek.com 的登录/授权页）：
                    // 能回就回，没有历史就直接回 Host 页面，**不要退出 App**（用户反馈）。
                    if (webView.canGoBack()) webView.goBack();
                    else if (lastUrl != null && !lastUrl.isEmpty()) webView.loadUrl(lastUrl);
                    else moveTaskToBack(true);
                } else if (webView.canGoBack()) {
                    webView.goBack();
                } else {
                    moveTaskToBack(true);
                }
            }
        });
    }

    // ---------------------------------------------------------------- T-75 blob 下载桥

    // ---------------------------------------------------------------- T-73 拍照（浮动按钮）

    private void installCameraChip() {
        // 拍照按钮默认下线（用户 2026-11-28：先去掉，作为可选）。用 `camera_chip` 开关打开。
        if (!getSharedPreferences("dshm", MODE_PRIVATE).getBoolean("camera_chip", false)) return;
        if (cameraChip != null || getBridge() == null || getBridge().getWebView() == null) return;
        final float density = getResources().getDisplayMetrics().density;
        cameraChip = new TextView(this);
        cameraChip.setText("📷");
        cameraChip.setTextSize(16);
        cameraChip.setGravity(Gravity.CENTER);
        cameraChip.setPadding((int) (12 * density), (int) (8 * density), (int) (12 * density), (int) (8 * density));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(Color.parseColor("#111827"));
        bg.setCornerRadius(20 * density);
        cameraChip.setBackground(bg);
        cameraChip.setElevation(6 * density);
        cameraChip.setVisibility(View.GONE);
        cameraChip.setContentDescription("拍照上传");
        cameraChip.setOnClickListener(v -> onCameraChipClick());
        ViewGroup root = findViewById(android.R.id.content);
        if (root == null) return;
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.gravity = Gravity.BOTTOM | Gravity.END;
        lp.rightMargin = (int) (16 * density);
        lp.bottomMargin = (int) (370 * density);
        root.addView(cameraChip, lp);
    }

    /** T-75：📂 打开外部文件管理器到公共 Download/DSH（替代 dsh 灰掉的「打开/在文件夹中显示」）。 */
    private void installFolderChip() {
        if (folderChip != null || getBridge() == null || getBridge().getWebView() == null) return;
        final float density = getResources().getDisplayMetrics().density;
        folderChip = new TextView(this);
        folderChip.setText("📂");
        folderChip.setTextSize(16);
        folderChip.setGravity(Gravity.CENTER);
        folderChip.setPadding((int) (12 * density), (int) (8 * density), (int) (12 * density), (int) (8 * density));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(Color.parseColor("#111827"));
        bg.setCornerRadius(20 * density);
        folderChip.setBackground(bg);
        folderChip.setElevation(6 * density);
        folderChip.setVisibility(View.GONE);
        folderChip.setContentDescription("打开文件或下载目录");
        folderChip.setOnClickListener(v -> openLastFileOrFolder());
        ViewGroup root = findViewById(android.R.id.content);
        if (root == null) return;
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.gravity = Gravity.BOTTOM | Gravity.END;
        lp.rightMargin = (int) (16 * density);
        lp.bottomMargin = (int) (440 * density);
        root.addView(folderChip, lp);
    }

    private void onCameraChipClick() {        if (checkSelfPermission(android.Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{android.Manifest.permission.CAMERA}, REQ_CAMERA_PERM);
            return;
        }
        launchCamera();
    }

    private void launchCamera() {
        try {
            java.io.File dir = new java.io.File(getCacheDir(), "shots");
            if (!dir.isDirectory() && !dir.mkdirs()) throw new java.io.IOException("mkdir failed");
            pendingCameraFile = new java.io.File(dir, "cam-" + System.currentTimeMillis() + ".jpg");
            Uri out = androidx.core.content.FileProvider.getUriForFile(
                    this, getPackageName() + ".fileprovider", pendingCameraFile);
            Intent intent = new Intent(android.provider.MediaStore.ACTION_IMAGE_CAPTURE);
            intent.putExtra(android.provider.MediaStore.EXTRA_OUTPUT, out);
            intent.addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION | Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivityForResult(intent, REQ_CAMERA_CAPTURE);
        } catch (Exception e) {
            Toast.makeText(this, "相机起不来：" + e.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != REQ_CAMERA_CAPTURE) return;
        final java.io.File src = pendingCameraFile;
        pendingCameraFile = null;
        if (resultCode != RESULT_OK || src == null || !src.isFile()) return;
        new Thread(() -> {
            try {
                java.io.File dst = saveCapturedPhoto(src);
                src.delete();
                // 用户要求：拍完直接当附件。先尝试把图片 paste 进输入区；不行再退回插入 @shared 引用。
                attachImageToComposer(dst);
            } catch (Exception e) {
                final String msg = e.getMessage();
                runOnUiThread(() -> Toast.makeText(this, "保存照片失败：" + msg, Toast.LENGTH_LONG).show());
            }
        }, "dshm-camera-save").start();
    }

    /** 解码并降采样到最长边 1600、JPEG 85，存到工作区（有全部文件访问时存公共 /storage/emulated/0/DSH）。 */
    private java.io.File saveCapturedPhoto(java.io.File src) throws Exception {
        java.io.File dir = LocalHost.hasAllFilesAccess(this)
                ? LocalHost.publicWorkspace()
                : new java.io.File(getFilesDir(), "work/shared");
        if (!dir.isDirectory() && !dir.mkdirs()) throw new java.io.IOException("mkdir failed");
        android.graphics.Bitmap bmp = android.graphics.BitmapFactory.decodeFile(src.getAbsolutePath());
        if (bmp == null) throw new java.io.IOException("decode failed");
        int w = bmp.getWidth(), h = bmp.getHeight();
        int max = 1600;
        if (Math.max(w, h) > max) {
            float s = max / (float) Math.max(w, h);
            android.graphics.Bitmap scaled = android.graphics.Bitmap.createScaledBitmap(
                    bmp, Math.max(1, (int) (w * s)), Math.max(1, (int) (h * s)), true);
            if (scaled != bmp) { bmp.recycle(); bmp = scaled; }
        }
        java.io.File dst = new java.io.File(dir, "camera-" + System.currentTimeMillis() + ".jpg");
        try (java.io.FileOutputStream os = new java.io.FileOutputStream(dst)) {
            bmp.compress(android.graphics.Bitmap.CompressFormat.JPEG, 85, os);
        }
        bmp.recycle();
        return dst;
    }

    /**
     * T-73：拍照后的附件处理（最终版）。
     *
     * **结论（2026-11-28 实测）**：前端注入的文件（合成 paste / 塞 input[type=file] / 合成 drop）
     * 都无法稳定走通 dsh 的附件上传（会生成红色失败附件并卡重试），原因是上传需要 dsh 客户端内部状态。
     * 所以这里不再注入附件，改成：照片存进工作区 + 输入框插入 `@文件名` 引用；
     * 需要真附件时点 + → 选择文件（照片就在工作区/公共目录里，dsh 用自己的上传流程，必成）。
     */
    private void attachImageToComposer(final java.io.File f) {
        final String name = f.getName();
        final boolean inPublic = f.getAbsolutePath().startsWith(LocalHost.publicWorkspace().getAbsolutePath());
        runOnUiThread(() -> {
            insertPlainText((inPublic ? "@" : "@shared/") + name + " ");
            Toast.makeText(this, "已拍照并存入工作区：" + name + "\n点 + → 选择文件可当附件发送", Toast.LENGTH_LONG).show();
        });
    }

    /**
     * dsh 的产物链接是 `blob:`（URL.createObjectURL），DownloadManager 取不到。
     * 页面里 fetch(blob) → FileReader 转 base64 → 调这里存到缓存目录，再弹「分享」通知（可发微信）。
     * 注意：走 base64 字符串过 JS 桥，超大文件（几十 MB）会有内存/事务开销；小中文件没问题。
     */
    class BlobJsBridge {
        @android.webkit.JavascriptInterface
        public void save(String name, String mime, String base64) {
            new Thread(() -> {
                try {
                    byte[] data = android.util.Base64.decode(base64, android.util.Base64.DEFAULT);
                    java.io.File dir = new java.io.File(getCacheDir(), "downloads");
                    if (!dir.isDirectory() && !dir.mkdirs()) throw new java.io.IOException("mkdir failed");
                    final String safe = (name == null || name.isEmpty())
                            ? "download.bin" : name.replaceAll("[\\\\/:*?\"<>|]", "_");
                    java.io.File f = new java.io.File(dir, safe);
                    try (java.io.FileOutputStream os = new java.io.FileOutputStream(f)) { os.write(data); }
                    publishToDownloads(data, safe, (mime == null || mime.isEmpty()) ? "*/*" : mime);
                    final String m = (mime == null || mime.isEmpty()) ? "*/*" : mime;
                    runOnUiThread(() -> {
                        // 用户要求：下载完直接弹分享面板；通知只作为「点按打开文件管理器」的入口。
                        DownloadShares.shareNow(MainActivity.this, f, m, safe);
                        DownloadShares.notifyLocalFile(MainActivity.this, f, m, safe);
                    });
                } catch (Exception e) {
                    final String msg = e.getMessage();
                    runOnUiThread(() -> Toast.makeText(MainActivity.this, "保存失败：" + msg, Toast.LENGTH_LONG).show());
                }
            }, "dshm-blob-save").start();
        }
    }

    /**
     * T-75：把下载到的字节也写到**公共 Download/DSH/**，这样系统文件管理器和「用其他应用打开」都能访问
     * （App 私有工作区外部文件管理器进不去）。Android 10+ 走 MediaStore，29 以下走公共目录路径。
     * 失败不影响分享（分享用的是缓存文件），只记日志。
     */
    private void publishToDownloads(byte[] data, String name, String mime) {
        try {
            if (Build.VERSION.SDK_INT >= 29) {
                android.content.ContentValues v = new android.content.ContentValues();
                v.put(android.provider.MediaStore.Downloads.DISPLAY_NAME, name);
                v.put(android.provider.MediaStore.Downloads.MIME_TYPE, mime);
                v.put(android.provider.MediaStore.Downloads.RELATIVE_PATH,
                        Environment.DIRECTORY_DOWNLOADS + "/DSH");
                Uri item = getContentResolver().insert(
                        android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI, v);
                if (item != null) {
                    try (java.io.OutputStream os = getContentResolver().openOutputStream(item)) {
                        if (os != null) os.write(data);
                    }
                    android.util.Log.i("Dshm", "published to Downloads/DSH: " + name);
                }
            } else {
                java.io.File pub = new java.io.File(
                        Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "DSH");
                if (pub.isDirectory() || pub.mkdirs()) {
                    try (java.io.FileOutputStream os = new java.io.FileOutputStream(new java.io.File(pub, name))) {
                        os.write(data);
                    }
                    android.util.Log.i("Dshm", "published to Downloads/DSH (legacy): " + name);
                }
            }
        } catch (Exception e) {
            android.util.Log.w("Dshm", "publishToDownloads failed: " + e.getMessage());
        }
    }

    /** T-75：页面记录最后点过的文件名（供 📂「用外部应用打开」）。 */
    class OpenJsBridge {
        @android.webkit.JavascriptInterface
        public void noteFile(String name) {
            if (name == null) return;
            String s = name.trim();
            if (!s.isEmpty()) lastTouchedFile = s;
        }

        /** 「使用默认应用打开」：把工作区文件用外部应用打开（FileProvider 授权）。 */
        @android.webkit.JavascriptInterface
        public void openPath(String path) {
            runOnUiThread(() -> {
                java.io.File f = new java.io.File(path == null ? "" : path);
                if (!f.isFile()) {
                    Toast.makeText(MainActivity.this, (path == null || path.isEmpty())
                            ? "没拿到文件路径：请先长按文件卡片再点" : "文件不存在：" + path, Toast.LENGTH_LONG).show();
                    return;
                }
                openWithExternalApp(f);
            });
        }

        /** 「在文件夹显示」：文件在公共存储 → 直接打开所在目录；私有工作区 → 先复制到 Download/DSH 再开目录。 */
        @android.webkit.JavascriptInterface
        public void showFolder(String path) {
            runOnUiThread(() -> {
                try {
                    java.io.File f = new java.io.File(path == null ? "" : path);
                    String abs = f.getAbsolutePath();
                    String root = "/storage/emulated/0/";
                    if (f.isFile() && abs.startsWith(root)) {
                        String rel = abs.substring(root.length());
                        int slash = rel.lastIndexOf('/');
                        String dirRel = slash > 0 ? rel.substring(0, slash) : "";
                        android.util.Log.i("DshmOpen", "showFolder public dirRel=" + dirRel);
                        try {
                            startActivity(DownloadShares.openFolderIntent(MainActivity.this, dirRel));
                        } catch (Exception e1) {
                            android.util.Log.w("DshmOpen", "folder intent failed: " + e1.getMessage());
                            startActivity(DownloadShares.openDownloadsIntent(MainActivity.this));
                        }
                        return;
                    }
                    if (f.isFile() && !abs.contains("/Download/DSH")) {
                        byte[] data = java.nio.file.Files.readAllBytes(f.toPath());
                        publishToDownloads(data, f.getName(), guessMime(f.getName()));
                    }
                    startActivity(DownloadShares.openDownloadsIntent(MainActivity.this));
                } catch (Exception e) {
                    Toast.makeText(MainActivity.this, "打开文件夹失败：" + e.getMessage(), Toast.LENGTH_LONG).show();
                }
            });
        }
    }

    /** 📂：有「最后点过的文件」就用外部应用打开它；否则打开 Download/DSH 目录。 */
    private void openLastFileOrFolder() {
        String name = lastTouchedFile;
        if (name != null && !name.isEmpty()) {
            java.io.File f = findWorkspaceFile(name);
            if (f != null) { openWithExternalApp(f); return; }
        }
        try {
            startActivity(DownloadShares.openDownloadsIntent(this));
        } catch (Exception e) {
            Toast.makeText(this, "打不开文件管理器：" + e.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    private java.io.File findWorkspaceFile(String name) {
        java.io.File[] roots = { new java.io.File(getFilesDir(), "home"), new java.io.File(getFilesDir(), "work") };
        for (java.io.File r : roots) {
            java.io.File f = searchByName(r, name, 0);
            if (f != null) return f;
        }
        return null;
    }

    private java.io.File searchByName(java.io.File dir, String name, int depth) {
        if (dir == null || depth > 4) return null;
        java.io.File[] list = dir.listFiles();
        if (list == null) return null;
        for (java.io.File f : list) {
            if (f.isFile() && f.getName().equals(name)) return f;
        }
        for (java.io.File f : list) {
            if (!f.isDirectory()) continue;
            String n = f.getName();
            if (n.equals("node_modules") || n.startsWith(".") || n.equals("dsh")) continue;
            java.io.File r = searchByName(f, name, depth + 1);
            if (r != null) return r;
        }
        return null;
    }

    private void openWithExternalApp(java.io.File f) {
        try {
            Uri uri = androidx.core.content.FileProvider.getUriForFile(this, getPackageName() + ".fileprovider", f);
            Intent view = new Intent(Intent.ACTION_VIEW);
            view.setDataAndType(uri, guessMime(f.getName()));
            view.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(Intent.createChooser(view, "用其他应用打开 " + f.getName()));
        } catch (Exception e) {
            Toast.makeText(this, "打不开文件：" + e.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    private static String guessMime(String name) {
        String n = name == null ? "" : name.toLowerCase();
        if (n.endsWith(".txt") || n.endsWith(".md")) return "text/plain";
        if (n.endsWith(".jpg") || n.endsWith(".jpeg")) return "image/jpeg";
        if (n.endsWith(".png")) return "image/png";
        if (n.endsWith(".pdf")) return "application/pdf";
        if (n.endsWith(".docx")) return "application/vnd.openxmlformats-officedocument.wordprocessingml.document";
        if (n.endsWith(".xlsx")) return "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";
        if (n.endsWith(".pptx")) return "application/vnd.openxmlformats-officedocument.presentationml.presentation";
        if (n.endsWith(".json")) return "application/json";
        if (n.endsWith(".html")) return "text/html";
        if (n.endsWith(".zip")) return "application/zip";
        return "*/*";
    }

    /** 只往输入框插纯文本（不弹语音提示）；没有焦点时静默失败。 */
    private void insertPlainText(final String text) {
        WebView webView = getBridge() == null ? null : getBridge().getWebView();
        if (webView == null) return;
        final String escaped = text.replace("\\", "\\\\").replace("'", "\\'")
                .replace("\n", "\\n").replace("\r", "");
        String js = "(function(t){var el=document.querySelector('[contenteditable=true]')||document.activeElement;"
                + "if(!el)return 'noel';try{el.focus();}catch(e){}"
                + "if(el.isContentEditable){return document.execCommand('insertText',false,t)?'ok':'no';}"
                + "return 'skip';})('" + escaped + "')";
        webView.evaluateJavascript(js, null);
    }

    /** 生成安全的 JS 字符串字面量（单引号包裹、转义反斜杠/引号/换行/行分隔符）。 */
    private static String jsStr(String s) {
        if (s == null) return "''";
        StringBuilder b = new StringBuilder("'");
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '\\': b.append("\\\\"); break;
                case '\'': b.append("\\'"); break;
                case '\n': b.append("\\n"); break;
                case '\r': b.append("\\r"); break;
                case '\u2028': b.append("\\u2028"); break;
                case '\u2029': b.append("\\u2029"); break;
                default: b.append(c);
            }
        }
        return b.append("'").toString();
    }
}
