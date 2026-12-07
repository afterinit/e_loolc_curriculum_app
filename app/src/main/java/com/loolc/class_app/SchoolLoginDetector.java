package com.loolc.class_app;

import java.util.Locale;
import java.util.regex.Pattern;

/** 识别学校登录表单、身份过期页面和重新登录跳转。 */
final class SchoolLoginDetector {
    private static final Pattern MESSAGE = Pattern.compile(
            "未登[录陆]|请.*登[录陆]|重新登[录陆]|(?:登[录陆]|身份|认证|会话).*(失效|过期|超时)|(?:token|session).*(expired|invalid|timeout)|unauthorized",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern ACCOUNT = Pattern.compile("(?:id|name)\\s*=\\s*['\"]account['\"]", Pattern.CASE_INSENSITIVE);
    private static final Pattern PASSWORD = Pattern.compile("(?:id|name)\\s*=\\s*['\"]password['\"]", Pattern.CASE_INSENSITIVE);
    private static final Pattern LOGIN_LINK = Pattern.compile(
            "(?:href\\s*=|location(?:\\.href)?\\s*=)\\s*['\"][^'\"]*/(?:login/face|edulogin/login)\\.mvc(?:[?#][^'\"]*)?['\"]",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern SCRIPT_STYLE = Pattern.compile("<(script|style)\\b[^>]*>.*?</\\1\\s*>", Pattern.CASE_INSENSITIVE | Pattern.DOTALL);
    private static final Pattern TAG = Pattern.compile("<[^>]*>");

    private SchoolLoginDetector() {}

    static boolean isSessionMessage(String message) {
        return MESSAGE.matcher(message).find();
    }

    static boolean isLoginPage(String path, String type, String body) {
        String normalized = path.toLowerCase(Locale.ROOT);
        if (normalized.endsWith("/login/out.mvc") || normalized.endsWith("/login/face.mvc")
                || (normalized.endsWith("/edulogin/login.mvc") && !type.toLowerCase(Locale.ROOT).contains("json")
                && !body.trim().startsWith("{"))) return true;
        if (ACCOUNT.matcher(body).find() && PASSWORD.matcher(body).find()) return true;
        if (!type.toLowerCase(Locale.ROOT).contains("html") && !body.trim().startsWith("<")) return false;
        if (LOGIN_LINK.matcher(body).find()) return true;
        String visible = TAG.matcher(SCRIPT_STYLE.matcher(body).replaceAll(" ")).replaceAll(" ");
        return isSessionMessage(visible);
    }
}
