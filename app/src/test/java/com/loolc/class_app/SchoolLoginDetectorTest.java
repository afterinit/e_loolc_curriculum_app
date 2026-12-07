package com.loolc.class_app;

import org.junit.Test;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class SchoolLoginDetectorTest {
    @Test
    public void detectsSchoolExpiryPageReturnedWithHttpSuccess() {
        String page = "<div class='errorpage'><p>身份认证已过期，请重新登录！</p>"
                + "<a href='/edu/login/face.mvc' target='_top'>重新登录</a></div>";
        assertTrue(SchoolLoginDetector.isLoginPage("/edu/report/mySchedule.mvc", "text/html;charset=UTF-8", page));
    }

    @Test
    public void detectsLoginLinkEvenWhenMessageEncodingIsUnreadable() {
        String page = "<div class='errorpage'><p>\uFFFD\uFFFD\uFFFD</p>"
                + "<a href=\"/edu/login/face.mvc\" target=\"_top\">...</a></div>";
        assertTrue(SchoolLoginDetector.isLoginPage("/edu/report/myLabSchedule.mvc", "text/html", page));
    }

    @Test
    public void detectsVisibleExpiryMessageWithoutLoginForm() {
        assertTrue(SchoolLoginDetector.isLoginPage("/edu/report/mySchedule.mvc", "text/html",
                "<p>身份认证已过期</p>"));
    }

    @Test
    public void detectsLoginFormRegardlessOfAttributeCase() {
        assertTrue(SchoolLoginDetector.isLoginPage("/edu/report/mySchedule.mvc", "text/html",
                "<input NAME='account'><input ID='password'>"));
    }

    @Test
    public void detectsRedirectToLoginFace() {
        assertTrue(SchoolLoginDetector.isLoginPage("/edu/report/mySchedule.mvc", "text/html",
                "<script>top.location.href='/edu/login/face.mvc';</script>"));
        assertTrue(SchoolLoginDetector.isLoginPage("/edu/login/face.mvc", "text/html", ""));
    }

    @Test
    public void ignoresLogoutLinkAndSessionMessagesInScripts() {
        String page = "<script>const error='会话已过期，请重新登录';</script>"
                + "<a href='/edu/login/out.mvc'>退出</a><div>我的课表</div>";
        assertFalse(SchoolLoginDetector.isLoginPage("/edu/report/mySchedule.mvc", "text/html", page));
    }

    @Test
    public void doesNotTreatSuccessfulLoginJsonAsLoginPage() {
        assertFalse(SchoolLoginDetector.isLoginPage("/edu/edulogin/login.mvc", "application/json", "{\"code\":0}"));
        assertFalse(SchoolLoginDetector.isLoginPage("/edu/edulogin/login.mvc", "text/html", "{\"code\":0}"));
    }

    @Test
    public void detectsExpiredPageDuringPasswordAuthentication() {
        assertTrue(SchoolLoginDetector.isLoginPage("/edu/edulogin/login.mvc", "text/html",
                "<p>身份认证已过期</p><a href='/edu/login/face.mvc'>重新登录</a>"));
    }

    @Test
    public void recognizesSessionMessagesAndKeepsPasswordErrorsDistinct() {
        assertTrue(SchoolLoginDetector.isSessionMessage("Session timeout"));
        assertTrue(SchoolLoginDetector.isSessionMessage("会话已超时"));
        assertFalse(SchoolLoginDetector.isSessionMessage("账号或密码错误"));
        assertFalse(SchoolLoginDetector.isSessionMessage("登录成功"));
    }
}
