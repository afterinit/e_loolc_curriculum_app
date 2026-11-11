package com.loolc.class_app;

import android.content.Context;
import android.os.SystemClock;
import android.text.Html;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.math.BigInteger;
import java.net.CookieManager;
import java.net.CookiePolicy;
import java.net.SocketTimeoutException;
import java.net.URI;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import javax.net.ssl.HttpsURLConnection;

/** 通过学校 HTTPS 接口读取理论课与实验课，并自动维护登录。 */
final class SchoolClient {
    private static SchoolClient shared;
    private static final String BASE = "https://jwgl.hbmzu.edu.cn";
    private static final String USER_AGENT = "ClassSchedule/1.0";
    private static final long AUTH_TTL = 45 * 60 * 1000L;
    private static final Pattern LOGIN_MESSAGE = Pattern.compile(
            "未登[录陆]|请.*登[录陆]|重新登[录陆]|登[录陆].*(失效|过期|超时)|会话.*(失效|过期)|token.*(expired|invalid)|unauthorized",
            Pattern.CASE_INSENSITIVE);
    private final CookieManager cookies = new CookieManager(null, CookiePolicy.ACCEPT_ORIGINAL_SERVER);
    private final CredentialVault vault;
    private final ScheduleStore store;
    private final Context context;
    private final WidgetScheduleStore widgetStore;
    private JSONObject credentials;
    private JSONObject meta;
    private long studentId;
    private boolean authenticated;
    private long authenticatedAt;
    private long retryAfter;
    private long observedAt;

    static synchronized SchoolClient getInstance(Context context) {
        if (shared == null) shared = new SchoolClient(context.getApplicationContext());
        return shared;
    }

    private SchoolClient(Context context) {
        this.context = context.getApplicationContext();
        vault = new CredentialVault(context);
        store = new ScheduleStore(context);
        widgetStore = new WidgetScheduleStore(context);
        credentials = vault.load();
        if (credentials != null) {
            store.useAccount(credentials.optString("account"));
            JSONObject saved = store.read("session");
            if (saved != null) {
                meta = saved.optJSONObject("meta");
                studentId = saved.optLong("studentId");
                observedAt = saved.optLong("observedAt", System.currentTimeMillis());
                if (meta != null) widgetStore.bind(meta, observedAt);
            }
        } else {
            store.clear();
            widgetStore.clear();
        }
    }

    synchronized JSONObject login(JSONObject body) throws Exception {
        Object accountValue = body.opt("account"), passwordValue = body.opt("password");
        if (!(accountValue instanceof String) || !(passwordValue instanceof String)) {
            throw new ApiError("请输入账号和密码。", 400);
        }
        String account = ((String) accountValue).trim(), password = (String) passwordValue;
        String role = body.optString("role", "9");
        if (account.isEmpty() || password.isEmpty() || account.length() > 100 || password.length() > 200) {
            throw new ApiError("请输入有效的账号和密码。", 400);
        }
        if (!role.equals("9") && !role.equals("0")) throw new ApiError("请选择有效的认证方式。", 400);
        JSONObject candidate = new JSONObject().put("account", account).put("password", password).put("role", role);
        authenticate(candidate);
        try {
            vault.save(candidate);
        } catch (ApiError exception) {
            authenticated = false;
            cookies.getCookieStore().removeAll();
            meta = null;
            throw exception;
        }
        credentials = candidate;
        store.useAccount(account);
        saveSession();
        return sessionPayload();
    }

    synchronized JSONObject session() throws Exception {
        requireCredentials();
        if (meta == null) ensureAuthenticated();
        return sessionPayload();
    }

    synchronized JSONObject refreshSession() throws Exception {
        ensureAuthenticated();
        return sessionPayload();
    }

    private JSONObject sessionPayload() throws JSONException {
        JSONObject visible = copy(meta);
        LocalDate firstMonday = widgetStore.firstWeekMonday();
        if (firstMonday != null) visible.put("firstWeekMonday", firstMonday.toString());
        int week = widgetStore.weekFor(LocalDate.now());
        if (week >= 1 && week <= visible.optInt("totalWeeks")) visible.put("currentWeek", week);
        return new JSONObject().put("meta", visible).put("cacheRevision", store.revision());
    }

    synchronized JSONObject logout() throws JSONException {
        credentials = null;
        meta = null;
        studentId = 0;
        authenticated = false;
        retryAfter = 0;
        cookies.getCookieStore().removeAll();
        vault.clear();
        store.clear();
        widgetStore.clear();
        WidgetRefreshJob.cancelAll(context);
        ScheduleWidgetProvider.updateAll(context);
        return new JSONObject().put("ok", true);
    }

    private void requireCredentials() throws ApiError {
        if (credentials == null) throw new ApiError("请登录后查看课表。", 401);
    }

    private void authenticate(JSONObject identity) throws Exception {
        authenticated = false;
        cookies.getCookieStore().removeAll();
        request("GET", "/edu/login/out.mvc", null);
        requestJson("POST", "/edu/edulogin/login.mvc", new JSONObject()
                .put("account", identity.getString("account"))
                .put("password", identity.getString("password"))
                .put("roleId", identity.getString("role")), true);
        HttpResult theory = request("GET", "/edu/report/mySchedule.mvc", null);
        HttpResult lab = request("GET", "/edu/report/myLabSchedule.mvc", null);
        if (theory.isLoginPage() || lab.isLoginPage()) throw new ApiError("教务系统未能建立登录会话。", 401);
        int year = readConstant(theory.text, "openYear"), term = readConstant(theory.text, "openTerm");
        long newStudentId = readConstant(theory.text, "id");
        int weeks = readConstant(lab.text, "weeks");
        if (weeks < 1 || weeks > 64) throw new ApiError("教务系统返回的学期周次无法识别。");
        Matcher current = Pattern.compile("data-week=['\"](\\d+)['\"]").matcher(lab.text);
        int currentWeek = current.find() ? Integer.parseInt(current.group(1)) : 1;
        Matcher title = Pattern.compile("<b[^>]+id=['\"]title['\"][^>]*>(.*?)</b>", Pattern.DOTALL).matcher(lab.text);
        String titleText = title.find() ? Html.fromHtml(title.group(1), Html.FROM_HTML_MODE_LEGACY).toString().trim() : "我的课表";
        JSONObject next = new JSONObject()
                .put("account", identity.getString("account")).put("title", titleText)
                .put("year", year).put("term", term)
                .put("termLabel", year + " 年" + (term == 1 ? "秋季" : "春季") + "学期")
                .put("totalWeeks", weeks).put("currentWeek", Math.min(weeks, Math.max(1, currentWeek)));
        studentId = newStudentId;
        meta = next;
        authenticated = true;
        authenticatedAt = SystemClock.elapsedRealtime();
        observedAt = System.currentTimeMillis();
        retryAfter = 0;
    }

    private void saveSession() throws JSONException {
        store.write("session", new JSONObject().put("meta", meta).put("studentId", studentId).put("observedAt", observedAt));
        widgetStore.bind(meta, observedAt);
        ScheduleWidgetProvider.updateAll(context);
    }

    private void ensureAuthenticated() throws Exception {
        requireCredentials();
        if (!authenticated || SystemClock.elapsedRealtime() - authenticatedAt >= AUTH_TTL) renew();
    }

    private void renew() throws Exception {
        requireCredentials();
        if (SystemClock.elapsedRealtime() < retryAfter) {
            throw new ApiError("自动续登暂未完成，请稍后同步。", 503);
        }
        try {
            authenticate(credentials);
            saveSession();
        } catch (Exception exception) {
            authenticated = false;
            retryAfter = SystemClock.elapsedRealtime() + 30000;
            String detail = exception instanceof ApiError ? exception.getMessage() : "请检查网络后重试。";
            throw new ApiError("暂时无法自动续登：" + detail, 503);
        }
    }

    private JSONObject schoolJson(String path) throws Exception {
        ensureAuthenticated();
        try {
            return requestJson("GET", path, null, false);
        } catch (ApiError exception) {
            if (exception.status != 401) throw exception;
            authenticated = false;
            renew();
            try {
                return requestJson("GET", path, null, false);
            } catch (ApiError retryException) {
                if (retryException.status == 401) {
                    authenticated = false;
                    retryAfter = SystemClock.elapsedRealtime() + 30000;
                    throw new ApiError("教务系统暂未恢复登录，请稍后同步。", 503);
                }
                throw retryException;
            }
        }
    }

    synchronized JSONObject schedule(int week, boolean refresh) throws Exception {
        requireCredentials();
        if (!refresh) {
            JSONObject cached = cachedSchedule(week);
            if (cached != null) {
                widgetStore.publish(cached);
                ScheduleWidgetProvider.updateAll(context);
                return cached;
            }
        }
        ApiError authFailure = null;
        try {
            ensureAuthenticated();
        } catch (ApiError exception) {
            authFailure = exception;
            if (meta == null) throw exception;
        }
        if (week < 1 || week > meta.getInt("totalWeeks")) throw new ApiError("周次超出学期范围。", 400);
        List<JSONObject> courses = new ArrayList<>();
        JSONArray warnings = new JSONArray();
        JSONObject sources = new JSONObject();
        int successes = 0;
        long fetchedAt = System.currentTimeMillis();
        for (String kind : new String[]{"theory", "lab"}) {
            String key = "raw:" + meta.getInt("year") + ":" + meta.getInt("term") + ":" + kind
                    + (kind.equals("lab") ? ":" + week : "");
            JSONObject cached = store.read(key);
            JSONObject raw = cached == null ? null : cached.optJSONObject("data");
            long savedAt = cached == null ? 0 : cached.optLong("savedAt");
            String label = kind.equals("theory") ? "理论课" : "实验课";
            try {
                if (authFailure != null) throw authFailure;
                if (refresh || raw == null) {
                    String path = "/edu/report/" + (kind.equals("theory") ? "studentCourseTable/" : "stuLabCourseTable/")
                            + studentId + "/" + meta.getInt("year") + "/" + meta.getInt("term")
                            + (kind.equals("lab") ? "/" + week : "") + ".mvc";
                    JSONObject fresh = schoolJson(path);
                    List<JSONObject> normalized = normalize(fresh, kind, week);
                    savedAt = System.currentTimeMillis();
                    store.write(key, new JSONObject().put("data", fresh).put("savedAt", savedAt));
                    courses.addAll(normalized);
                    sources.put(kind, new JSONObject().put("ok", true).put("count", normalized.size()));
                } else {
                    List<JSONObject> normalized = normalize(raw, kind, week);
                    courses.addAll(normalized);
                    sources.put(kind, new JSONObject().put("ok", true).put("count", normalized.size()));
                }
                successes++;
                fetchedAt = Math.min(fetchedAt, savedAt);
            } catch (ApiError exception) {
                if (raw != null) {
                    try {
                        List<JSONObject> normalized = normalize(raw, kind, week);
                        courses.addAll(normalized);
                        sources.put(kind, new JSONObject().put("ok", true).put("cached", true).put("count", normalized.size()));
                        warnings.put(label + "暂未更新，显示上次缓存。" + exception.getMessage());
                        successes++;
                        fetchedAt = Math.min(fetchedAt, savedAt);
                        continue;
                    } catch (ApiError ignored) { /* 无效缓存不参与课程展示。 */ }
                }
                warnings.put(label + "读取失败：" + exception.getMessage());
                sources.put(kind, new JSONObject().put("ok", false).put("count", JSONObject.NULL));
            }
        }
        if (successes == 0) {
            List<String> messages = new ArrayList<>();
            for (int i = 0; i < warnings.length(); i++) messages.add(warnings.getString(i));
            throw new ApiError(String.join("；", messages));
        }
        courses.sort(Comparator.comparingInt((JSONObject c) -> c.optInt("day"))
                .thenComparingInt(c -> c.optInt("start")).thenComparing(c -> c.optString("kind"))
                .thenComparing(c -> c.optString("name")));
        JSONObject result = new JSONObject().put("week", week).put("courses", new JSONArray(courses))
                .put("sources", sources).put("warnings", warnings).put("fetchedAt", fetchedAt / 1000.0)
                .put("cacheRevision", store.revision());
        widgetStore.publish(result);
        ScheduleWidgetProvider.updateAll(context);
        return result;
    }

    synchronized JSONObject cachedSchedule(int week) throws ApiError, JSONException {
        requireCredentials();
        if (meta == null) return null;
        if (week < 1 || week > meta.getInt("totalWeeks")) throw new ApiError("周次超出学期范围。", 400);
        String prefix = "raw:" + meta.optInt("year") + ":" + meta.optInt("term") + ":";
        JSONObject theory = store.read(prefix + "theory"), lab = store.read(prefix + "lab:" + week);
        if (theory != null && lab != null) {
            try {
                List<JSONObject> theoryCourses = normalize(theory.getJSONObject("data"), "theory", week);
                List<JSONObject> labCourses = normalize(lab.getJSONObject("data"), "lab", week);
                List<JSONObject> courses = new ArrayList<>(theoryCourses);
                courses.addAll(labCourses);
                courses.sort(Comparator.comparingInt((JSONObject c) -> c.optInt("day"))
                        .thenComparingInt(c -> c.optInt("start")).thenComparing(c -> c.optString("kind")));
                JSONObject sources = new JSONObject()
                        .put("theory", new JSONObject().put("ok", true).put("count", theoryCourses.size()))
                        .put("lab", new JSONObject().put("ok", true).put("count", labCourses.size()));
                JSONObject rebuilt = new JSONObject().put("week", week).put("courses", new JSONArray(courses))
                        .put("sources", sources).put("warnings", new JSONArray())
                        .put("fetchedAt", Math.min(theory.optLong("savedAt"), lab.optLong("savedAt")) / 1000.0)
                        .put("cacheRevision", store.revision());
                widgetStore.publishIfMissing(rebuilt);
                return rebuilt;
            } catch (Exception ignored) { /* 保留能够读取的周次快照。 */ }
        }
        JSONObject snapshot = widgetStore.snapshot(week);
        if (snapshot != null && snapshot.optJSONArray("courses") != null && snapshot.optJSONObject("sources") != null
                && snapshot.optJSONArray("warnings") != null) {
            return snapshot.put("cacheRevision", store.revision());
        }
        return null;
    }

    private static List<JSONObject> normalize(JSONObject data, String kind, int week) throws Exception {
        JSONArray table = data.optJSONArray("sheduleTable");
        if (table == null) throw new ApiError("教务系统未返回有效课表，请稍后同步。");
        Map<String, JSONObject> grouped = new LinkedHashMap<>();
        for (int rowIndex = 0; rowIndex < table.length(); rowIndex++) {
            JSONArray row = table.optJSONArray(rowIndex);
            if (row == null) continue;
            for (int dayIndex = 0; dayIndex < row.length(); dayIndex++) {
                JSONObject cell = row.optJSONObject(dayIndex);
                JSONArray items = cell == null ? null : cell.optJSONArray(kind.equals("theory") ? "studentArrange" : "lessons");
                if (items == null) continue;
                for (int i = 0; i < items.length(); i++) {
                    JSONObject raw = items.optJSONObject(i);
                    if (raw == null || (kind.equals("theory") && !weekMatches(raw, week))) continue;
                    int day = positive(raw.optInt("weekDay"), positive(raw.optInt("weekday"), dayIndex + 1));
                    int start = positive(raw.optInt("startSection"), rowIndex * 2 + 1);
                    int period = positive(raw.optInt("period"), 2);
                    if (day > 7 || start > 12 || start + period - 1 > 12) {
                        throw new ApiError("教务系统课表的日期或节次超出范围，请核对学校安排。");
                    }
                    String name = first(raw, "coursrName", "courseName");
                    if (name.isEmpty()) name = "未命名课程";
                    String courseId = first(raw, "tcId", "tcID");
                    if (courseId.isEmpty() || courseId.equals("0")) courseId = name;
                    int seq = raw.optInt("seq"), teamPos = raw.optInt("teamPos");
                    String id = kind + ":" + courseId + ":" + day + ":" + start + ":" + period + ":" + seq + ":" + teamPos;
                    JSONObject course = grouped.get(id);
                    if (course == null) {
                        String weekLabel = text(raw, "weekName");
                        course = new JSONObject().put("id", id).put("kind", kind).put("name", name)
                                .put("day", day).put("start", start).put("end", start + period - 1).put("period", period)
                                .put("rooms", new JSONArray()).put("teachers", new JSONArray()).put("week", week)
                                .put("weekLabel", weekLabel.isEmpty() ? "第 " + week + " 周" : weekLabel)
                                .put("time", text(raw, "timeDesc"))
                                .put("experiment", seq == 0 ? JSONObject.NULL : seq)
                                .put("batch", raw.optInt("team") == 0 ? JSONObject.NULL : teamPos)
                                .put("content", text(raw, "content"));
                        grouped.put(id, course);
                    }
                    addDistinct(course.getJSONArray("rooms"), first(raw, "roomNumber", "roomName"));
                    addDistinct(course.getJSONArray("teachers"), text(raw, "teacherName"));
                }
            }
        }
        return new ArrayList<>(grouped.values());
    }

    private static boolean weekMatches(JSONObject raw, int week) throws ApiError {
        if (!raw.isNull("weekId")) {
            try {
                return new BigInteger(raw.optString("weekId")).testBit(week - 1);
            } catch (NumberFormatException ignored) { /* 使用文字周次解析课程范围。 */ }
        }
        String value = text(raw, "weekName");
        Matcher matcher = Pattern.compile("(\\d+)\\s*(?:[-~～—至]\\s*(\\d+))?").matcher(value);
        boolean recognized = false, found = false;
        while (matcher.find()) {
            recognized = true;
            int start = Integer.parseInt(matcher.group(1));
            int end = matcher.group(2) == null ? start : Integer.parseInt(matcher.group(2));
            if (week >= start && week <= end) found = true;
        }
        if (!recognized) throw new ApiError("理论课周次字段无法识别，请核对学校课表。");
        return found && (!value.contains("单") || week % 2 == 1) && (!value.contains("双") || week % 2 == 0);
    }

    private JSONObject requestJson(String method, String path, JSONObject body, boolean login) throws Exception {
        HttpResult response = request(method, path, body);
        if (!login && response.isLoginPage()) throw new ApiError("教务系统会话已失效。", 401);
        JSONObject result;
        try {
            result = new JSONObject(response.text);
        } catch (JSONException exception) {
            throw new ApiError("教务系统返回的数据暂时无法读取，请稍后同步。");
        }
        String code = result.optString("code");
        if (!code.equals("0") && !code.equals("200")) {
            String message = text(result, "msg");
            if (message.isEmpty()) message = "教务系统请求失败。";
            if (Pattern.compile("string index out of range|StringIndexOutOfBoundsException", Pattern.CASE_INSENSITIVE)
                    .matcher(message).find()) {
                throw new ApiError(login ? "学校登录服务暂时异常，请稍后重试。" : "学校课表服务暂时异常，请稍后同步。", 502);
            }
            if (login || code.equals("401") || LOGIN_MESSAGE.matcher(message).find()) throw new ApiError(message, 401);
            throw new ApiError(message);
        }
        return result;
    }

    private HttpResult request(String method, String path, JSONObject body) throws ApiError {
        URL url;
        try {
            url = new URL(BASE + path);
            for (int redirects = 0; redirects <= 5; redirects++) {
                if (!url.getProtocol().equals("https") || !url.getHost().equals("jwgl.hbmzu.edu.cn")
                        || (url.getPort() != -1 && url.getPort() != 443)) {
                    throw new ApiError("教务系统返回了无法识别的跳转地址。");
                }
                HttpsURLConnection connection = (HttpsURLConnection) url.openConnection();
                try {
                    connection.setInstanceFollowRedirects(false);
                    connection.setConnectTimeout(8000);
                    connection.setReadTimeout(20000);
                    connection.setRequestMethod(method);
                    connection.setRequestProperty("User-Agent", USER_AGENT);
                    connection.setRequestProperty("Referer", BASE + "/edu/");
                    connection.setRequestProperty("Accept", "application/json, text/html;q=0.9");
                    URI uri = url.toURI();
                    for (Map.Entry<String, List<String>> header : cookies.get(uri, Collections.emptyMap()).entrySet()) {
                        connection.setRequestProperty(header.getKey(), String.join("; ", header.getValue()));
                    }
                    if (body != null) {
                        byte[] payload = body.toString().getBytes(StandardCharsets.UTF_8);
                        connection.setDoOutput(true);
                        connection.setRequestProperty("Content-Type", "application/json; charset=UTF-8");
                        connection.setFixedLengthStreamingMode(payload.length);
                        try (OutputStream output = connection.getOutputStream()) { output.write(payload); }
                    }
                    int status = connection.getResponseCode();
                    cookies.put(uri, connection.getHeaderFields());
                    if (status == 401 || status == 403) throw new ApiError("教务系统会话已失效。", 401);
                    if (status == 301 || status == 302 || status == 303 || status == 307 || status == 308) {
                        String location = connection.getHeaderField("Location");
                        if (location == null || redirects == 5) throw new ApiError("教务系统跳转异常，请稍后重试。");
                        url = new URL(url, location);
                        if (status == 303 || ((status == 301 || status == 302) && method.equals("POST"))) {
                            method = "GET";
                            body = null;
                        }
                        continue;
                    }
                    if (status < 200 || status >= 300) throw new ApiError("教务系统暂时无法响应（" + status + "），请稍后重试。");
                    try (InputStream input = connection.getInputStream(); ByteArrayOutputStream output = new ByteArrayOutputStream()) {
                        byte[] buffer = new byte[8192];
                        int count;
                        while ((count = input.read(buffer)) != -1) {
                            if (Thread.currentThread().isInterrupted()) throw new IOException("cancelled");
                            if (output.size() + count > 8 * 1024 * 1024) throw new ApiError("教务系统返回的数据过大。");
                            output.write(buffer, 0, count);
                        }
                        return new HttpResult(url, connection.getContentType(), output.toString("UTF-8"));
                    }
                } finally {
                    connection.disconnect();
                }
            }
            throw new ApiError("教务系统跳转异常。");
        } catch (SocketTimeoutException exception) {
            throw new ApiError("教务系统连接超时，请稍后重试。", 504);
        } catch (ApiError exception) {
            throw exception;
        } catch (Exception exception) {
            throw new ApiError("暂时无法连接教务系统，请检查网络后重试。");
        }
    }

    private static int readConstant(String page, String name) throws ApiError {
        Matcher matcher = Pattern.compile("\\bconst\\s+" + Pattern.quote(name) + "\\s*=\\s*['\"]?(\\d+)").matcher(page);
        if (!matcher.find()) throw new ApiError("课表页面格式无法识别，请稍后重试。");
        try { return Integer.parseInt(matcher.group(1)); }
        catch (NumberFormatException exception) { throw new ApiError("课表页面字段超出范围。"); }
    }

    private static JSONObject copy(JSONObject value) throws JSONException { return new JSONObject(value.toString()); }
    private static int positive(int value, int fallback) { return value > 0 ? value : fallback; }
    private static String text(JSONObject value, String key) { return value.isNull(key) ? "" : value.optString(key).trim(); }
    private static String first(JSONObject value, String a, String b) { String result = text(value, a); return result.isEmpty() ? text(value, b) : result; }
    private static void addDistinct(JSONArray values, String value) {
        if (value.isEmpty()) return;
        for (int i = 0; i < values.length(); i++) if (value.equals(values.optString(i))) return;
        values.put(value);
    }

    private static final class HttpResult {
        final URL url;
        final String type;
        final String text;

        HttpResult(URL url, String type, String text) {
            this.url = url;
            this.type = type == null ? "" : type.toLowerCase(Locale.ROOT);
            this.text = text;
        }

        boolean isLoginPage() {
            String path = url.getPath().toLowerCase(Locale.ROOT);
            if (path.endsWith("/login/out.mvc") || (path.endsWith("/edulogin/login.mvc") && !type.contains("json"))) return true;
            return Pattern.compile("(?:id|name)\\s*=\\s*['\"]account['\"]").matcher(text).find()
                    && Pattern.compile("(?:id|name)\\s*=\\s*['\"]password['\"]").matcher(text).find();
        }
    }
}
