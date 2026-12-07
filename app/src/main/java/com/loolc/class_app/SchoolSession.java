package com.loolc.class_app;

import java.util.function.LongSupplier;

/** 定时维持学校会话，并在失效时自动重新认证和重试请求。 */
final class SchoolSession {
    static final long KEEP_ALIVE_INTERVAL = 5 * 60 * 1000L;
    static final long RETRY_DELAY = 30 * 1000L;

    interface Action {
        void run() throws Exception;
    }

    interface Request<T> {
        T run() throws Exception;
    }

    private final LongSupplier clock;
    private final Action keepAlive;
    private final Action authenticate;
    private boolean authenticated;
    private long checkedAt;
    private long retryAfter;

    SchoolSession(LongSupplier clock, Action keepAlive, Action authenticate) {
        this.clock = clock;
        this.keepAlive = keepAlive;
        this.authenticate = authenticate;
    }

    void login(Action action) throws Exception {
        clear();
        authenticateWithRetry(action);
    }

    void clear() {
        authenticated = false;
        checkedAt = 0;
        retryAfter = 0;
    }

    void ensureAuthenticated() throws Exception {
        if (!authenticated) {
            renew();
            return;
        }
        if (clock.getAsLong() - checkedAt < KEEP_ALIVE_INTERVAL) return;
        try {
            keepAlive.run();
            checkedAt = clock.getAsLong();
        } catch (ApiError exception) {
            if (exception.status != 401) throw exception;
            authenticated = false;
            renew();
        }
    }

    <T> T execute(Request<T> request) throws Exception {
        ensureAuthenticated();
        try {
            return request.run();
        } catch (ApiError exception) {
            if (exception.status != 401) throw exception;
            authenticated = false;
            renew();
            try {
                return request.run();
            } catch (ApiError retryException) {
                if (retryException.status != 401) throw retryException;
                deferRetry();
                throw new ApiError("教务系统暂未恢复连接，稍后将自动重试。", 503);
            }
        }
    }

    private void renew() throws Exception {
        if (clock.getAsLong() < retryAfter) {
            throw new ApiError("正在等待自动恢复教务连接，稍后将自动重试。", 503);
        }
        try {
            authenticateWithRetry(authenticate);
        } catch (Exception exception) {
            deferRetry();
            throw new ApiError("暂时无法自动连接教务系统，稍后将自动重试。", 503);
        }
    }

    private void authenticateWithRetry(Action action) throws Exception {
        authenticated = false;
        for (int attempt = 0; attempt < 2; attempt++) {
            try {
                action.run();
                authenticated = true;
                checkedAt = clock.getAsLong();
                retryAfter = 0;
                return;
            } catch (ApiError exception) {
                if (exception.status != 401 || attempt == 1) throw exception;
            }
        }
    }

    private void deferRetry() {
        authenticated = false;
        retryAfter = clock.getAsLong() + RETRY_DELAY;
    }
}
