package com.loolc.class_app;

import android.content.Context;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.util.Base64;
import android.webkit.JavascriptInterface;
import android.webkit.WebView;

import org.json.JSONException;
import org.json.JSONObject;

import java.nio.charset.StandardCharsets;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/** 为应用内置页面提供异步教务 API。 */
final class NativeApi {
    private final Context context;
    private final WebView webView;
    private final BooleanSupplier trustedPage;
    private final Consumer<String> setTheme;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ThreadPoolExecutor executor = new ThreadPoolExecutor(1, 1, 0, TimeUnit.MILLISECONDS,
            new ArrayBlockingQueue<>(24), runnable -> new Thread(runnable, "loolc-school-api"));
    private volatile boolean closed;
    private SchoolClient client;

    NativeApi(Context context, WebView webView, BooleanSupplier trustedPage, Consumer<String> setTheme) {
        this.context = context.getApplicationContext();
        this.webView = webView;
        this.trustedPage = trustedPage;
        this.setTheme = setTheme;
    }

    @JavascriptInterface
    public void postMessage(String message) {
        if (closed || !trustedPage.getAsBoolean() || message == null || message.length() > 262144) return;
        String id = "";
        try {
            JSONObject request = new JSONObject(message);
            id = request.getString("id");
            if (!id.matches("[A-Za-z0-9:_-]{1,100}")) return;
            String method = request.optString("method", "GET");
            Uri uri = Uri.parse(request.getString("path"));
            if (uri.isAbsolute() || uri.getAuthority() != null || uri.getFragment() != null) {
                throw new ApiError("不支持的请求地址。", 400);
            }
            if ("/native/theme".equals(uri.getPath()) && "POST".equals(method)) {
                JSONObject body = request.optJSONObject("body");
                String theme = body == null ? "dark" : body.optString("theme", "dark");
                if (!theme.equals("light") && !theme.equals("dark")) throw new ApiError("主题参数无效。", 400);
                main.post(() -> { if (!closed) setTheme.accept(theme); });
                respond(id, 200, new JSONObject().put("ok", true));
                return;
            }
            if ("/native/manual-courses".equals(uri.getPath()) && "POST".equals(method)) {
                JSONObject body = request.optJSONObject("body");
                if (body == null) throw new ApiError("课程数据格式不正确。", 400);
                new WidgetScheduleStore(context).saveManual(body);
                ScheduleWidgetProvider.updateAll(context);
                respond(id, 200, new JSONObject().put("ok", true));
                return;
            }
            String requestId = id;
            executor.execute(() -> dispatch(requestId, method, uri, request.optJSONObject("body")));
        } catch (RejectedExecutionException exception) {
            error(id, "请求较多，请稍后重试。", 429);
        } catch (ApiError exception) {
            error(id, exception.getMessage(), exception.status);
        } catch (Exception exception) {
            error(id, "请求参数格式不正确。", 400);
        }
    }

    private void dispatch(String id, String method, Uri uri, JSONObject body) {
        if (closed) return;
        try {
            String path = uri.getPath();
            boolean allowed = (method.equals("GET") && ("/api/session".equals(path)
                    || "/api/schedule".equals(path) || "/api/health".equals(path)))
                    || (method.equals("POST") && ("/api/login".equals(path) || "/api/logout".equals(path)));
            if (!allowed) throw new ApiError("没有这个接口。", 404);
            if (client == null) client = SchoolClient.getInstance(context);
            JSONObject result;
            switch (path) {
                case "/api/health": result = new JSONObject().put("ok", true); break;
                case "/api/login":
                    result = client.login(body == null ? new JSONObject() : body);
                    WidgetRefreshJob.ensureDaily(context);
                    WidgetRefreshJob.enqueue(context);
                    break;
                case "/api/logout": result = client.logout(); break;
                case "/api/session":
                    result = client.session();
                    WidgetRefreshJob.ensureDaily(context);
                    break;
                case "/api/schedule":
                    int week;
                    try { week = Integer.parseInt(uri.getQueryParameter("week")); }
                    catch (Exception exception) { throw new ApiError("请输入有效周次。", 400); }
                    if ("only".equals(uri.getQueryParameter("cache"))) {
                        JSONObject cached = client.cachedSchedule(week);
                        result = new JSONObject().put("schedule", cached == null ? JSONObject.NULL : cached);
                    } else {
                        result = client.schedule(week, "1".equals(uri.getQueryParameter("refresh")));
                    }
                    break;
                default: throw new ApiError("没有这个接口。", 404);
            }
            respond(id, 200, result);
        } catch (ApiError exception) {
            error(id, exception.getMessage(), exception.status);
        } catch (Exception exception) {
            error(id, "暂时无法处理课表数据，请稍后同步。", 500);
        }
    }

    private void error(String id, String message, int status) {
        try { respond(id, status, new JSONObject().put("error", message)); }
        catch (JSONException ignored) { /* 错误消息使用固定结构。 */ }
    }

    private void respond(String id, int status, JSONObject body) {
        if (id.isEmpty() || closed) return;
        try {
            String message = new JSONObject().put("id", id).put("status", status).put("body", body).toString();
            String encoded = Base64.encodeToString(message.getBytes(StandardCharsets.UTF_8), Base64.NO_WRAP);
            main.post(() -> {
                if (!closed && trustedPage.getAsBoolean()) {
                    webView.evaluateJavascript("window.LoolcNative&&window.LoolcNative.receiveBase64("
                            + JSONObject.quote(encoded) + ");", null);
                }
            });
        } catch (JSONException ignored) { /* 仅发送能够序列化的响应。 */ }
    }

    void close() {
        closed = true;
        executor.shutdownNow();
        main.removeCallbacksAndMessages(null);
    }
}
