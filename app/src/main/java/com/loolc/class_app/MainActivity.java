package com.loolc.class_app;

import android.annotation.SuppressLint;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.job.JobScheduler;
import android.content.Intent;
import android.graphics.Color;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;

import androidx.activity.OnBackPressedCallback;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.core.view.WindowInsetsControllerCompat;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.Map;

/** 加载内置课表界面，提供 Android 网络、返回键与系统栏适配。 */
public final class MainActivity extends AppCompatActivity {
    private static final String HOST = "appassets.androidplatform.net";
    private static final String HOME = "https://" + HOST + "/";
    private WebView webView;
    private FrameLayout root;
    private NativeApi nativeApi;
    private volatile boolean trustedPage;
    private int background = Color.rgb(10, 10, 10);

    @SuppressLint("SetJavaScriptEnabled")
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        clearRetiredNotificationData();
        WindowCompat.setDecorFitsSystemWindows(getWindow(), false);
        getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        root = new FrameLayout(this);
        webView = new WebView(this);
        root.addView(webView, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        setContentView(root);
        ViewCompat.setOnApplyWindowInsetsListener(root, (view, insets) -> {
            Insets edges = insets.getInsets(WindowInsetsCompat.Type.systemBars()
                    | WindowInsetsCompat.Type.displayCutout() | WindowInsetsCompat.Type.ime());
            view.setPadding(edges.left, edges.top, edges.right, edges.bottom);
            return WindowInsetsCompat.CONSUMED;
        });
        ViewCompat.requestApplyInsets(root);

        WebSettings settings = webView.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setAllowFileAccess(false);
        settings.setAllowContentAccess(false);
        settings.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);
        settings.setJavaScriptCanOpenWindowsAutomatically(false);
        settings.setSupportMultipleWindows(false);
        settings.setMediaPlaybackRequiresUserGesture(true);
        settings.setSupportZoom(false);
        settings.setTextZoom(100);
        webView.setWebChromeClient(new WebChromeClient());
        webView.setWebViewClient(new LocalPageClient());
        nativeApi = new NativeApi(this, webView, () -> trustedPage, this::applyTheme);
        webView.addJavascriptInterface(nativeApi, "NativeApi");
        applyTheme(getSharedPreferences("appearance", MODE_PRIVATE).getString("theme", "dark"));
        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override public void handleOnBackPressed() {
                webView.evaluateJavascript("(function(){const dialogs=[...document.querySelectorAll('dialog[open]')];"
                        + "if(dialogs.length){dialogs[dialogs.length-1].close();return true;}return false;})()", result -> {
                    if (isFinishing() || isDestroyed() || "true".equals(result)) return;
                    if (webView.canGoBack()) webView.goBack();
                    else finish();
                });
            }
        });
        int week = widgetWeek(getIntent());
        webView.loadUrl(week > 0 ? HOME + "?week=" + week : HOME);
    }

    private int widgetWeek(Intent intent) {
        try {
            String date = intent.getStringExtra("widget_date");
            int week = new WidgetScheduleStore(this).weekFor(LocalDate.parse(date));
            return week >= 1 && week <= 64 ? week : 0;
        } catch (Exception exception) { return 0; }
    }

    private void clearRetiredNotificationData() {
        File directory = getNoBackupFilesDir();
        if (directory != null) {
            new File(directory, "reminder-diagnostics.txt").delete();
            new File(directory, "reminder-diagnostics.txt.1").delete();
        }
        String channel = "course_reminders";
        if (getSharedPreferences(channel, MODE_PRIVATE).getAll().isEmpty()) return;

        Intent receiver = new Intent().setClassName(this, "com.loolc.class_app.CourseReminders");
        int flags = PendingIntent.FLAG_NO_CREATE | PendingIntent.FLAG_IMMUTABLE;
        PendingIntent ordinary = PendingIntent.getBroadcast(this, 0, receiver, flags);
        if (ordinary != null) ordinary.cancel();
        receiver.setAction("com.loolc.class_app.LIVE_UPDATE_ALARM");
        PendingIntent live = PendingIntent.getBroadcast(this, 0, receiver, flags);
        if (live != null) live.cancel();
        getSystemService(JobScheduler.class).cancel(0x4c4f4f4e);
        getSystemService(NotificationManager.class).deleteNotificationChannel(channel);
        deleteSharedPreferences(channel);
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        int week = widgetWeek(intent);
        if (week > 0 && webView != null) {
            webView.evaluateJavascript("window.openWidgetWeek&&window.openWidgetWeek(" + week + ");", null);
        }
    }

    @SuppressWarnings("deprecation")
    private void applyTheme(String theme) {
        boolean light = "light".equals(theme);
        background = light ? Color.rgb(253, 253, 253) : Color.rgb(10, 10, 10);
        root.setBackgroundColor(background);
        webView.setBackgroundColor(background);
        getWindow().setStatusBarColor(background);
        getWindow().setNavigationBarColor(background);
        if (Build.VERSION.SDK_INT >= 29) {
            getWindow().setStatusBarContrastEnforced(false);
            getWindow().setNavigationBarContrastEnforced(false);
        }
        WindowInsetsControllerCompat controller = WindowCompat.getInsetsController(getWindow(), root);
        controller.setAppearanceLightStatusBars(light);
        controller.setAppearanceLightNavigationBars(light);
        getSharedPreferences("appearance", MODE_PRIVATE).edit().putString("theme", light ? "light" : "dark").apply();
        ScheduleWidgetProvider.updateAll(this);
    }

    private static boolean localOrigin(Uri uri) {
        return "https".equals(uri.getScheme()) && HOST.equals(uri.getHost())
                && (uri.getPort() == -1 || uri.getPort() == 443) && uri.getUserInfo() == null;
    }

    private static boolean localPage(Uri uri) {
        return localOrigin(uri) && ("/".equals(uri.getPath()) || "/index.html".equals(uri.getPath()));
    }

    private final class LocalPageClient extends WebViewClient {
        @Override public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
            Uri url = request.getUrl();
            if (request.isForMainFrame() && localPage(url)) return false;
            if (request.isForMainFrame() && !localOrigin(url)
                    && ("https".equals(url.getScheme()) || "http".equals(url.getScheme()))) {
                try { startActivity(new Intent(Intent.ACTION_VIEW, url)); }
                catch (Exception ignored) { /* 没有浏览器时保留当前课表。 */ }
            }
            return true;
        }

        @Override public void onPageStarted(WebView view, String url, android.graphics.Bitmap favicon) {
            trustedPage = localPage(Uri.parse(url));
        }

        @Override public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest request) {
            Uri url = request.getUrl();
            if (!localOrigin(url) || !"GET".equals(request.getMethod())) return rejected(403);
            String path = url.getPath();
            String asset;
            String mime;
            if ("/".equals(path) || "/index.html".equals(path)) {
                asset = "site/index.html";
                mime = "text/html";
            } else {
                switch (path == null ? "" : path) {
                    case "/static/app.js":
                    case "/static/theme.js":
                    case "/static/schedule_logic.js":
                    case "/static/android_bridge.js": mime = "application/javascript"; break;
                    case "/static/style.css":
                    case "/static/android.css": mime = "text/css"; break;
                    case "/static/loolc-logo.png":
                    case "/static/loolc-logo-dark.png": mime = "image/png"; break;
                    default: return rejected(404);
                }
                asset = "site" + path;
            }
            try {
                InputStream stream = getAssets().open(asset);
                Map<String, String> headers = new HashMap<>();
                headers.put("Cache-Control", "no-store");
                headers.put("X-Content-Type-Options", "nosniff");
                headers.put("Referrer-Policy", "no-referrer");
                headers.put("Content-Security-Policy", "default-src 'none'; script-src 'self'; style-src 'self' 'unsafe-inline'; "
                        + "img-src 'self' data:; connect-src 'none'; frame-src 'none'; object-src 'none'; base-uri 'none'; form-action 'none'");
                return new WebResourceResponse(mime, "UTF-8", 200, "OK", headers, stream);
            } catch (IOException exception) {
                return rejected(404);
            }
        }

        @Override public boolean onRenderProcessGone(WebView view, android.webkit.RenderProcessGoneDetail detail) {
            trustedPage = false;
            recreate();
            return true;
        }
    }

    private static WebResourceResponse rejected(int status) {
        return new WebResourceResponse("text/plain", "UTF-8", status, status == 403 ? "Forbidden" : "Not Found",
                new HashMap<>(), new ByteArrayInputStream("Unavailable".getBytes(StandardCharsets.UTF_8)));
    }

    @Override protected void onResume() {
        super.onResume();
        if (webView != null) {
            webView.onResume();
            webView.evaluateJavascript("window.onAppResume&&window.onAppResume();", null);
        }
    }
    @Override protected void onPause() {
        if (webView != null) webView.onPause();
        super.onPause();
    }
    @Override protected void onDestroy() {
        trustedPage = false;
        if (nativeApi != null) nativeApi.close();
        if (webView != null) {
            webView.stopLoading();
            webView.removeJavascriptInterface("NativeApi");
            root.removeView(webView);
            webView.destroy();
        }
        super.onDestroy();
    }
}
