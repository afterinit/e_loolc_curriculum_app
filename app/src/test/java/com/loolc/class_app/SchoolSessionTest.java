package com.loolc.class_app;

import org.junit.Test;

import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertThrows;

public class SchoolSessionTest {
    @Test
    public void restoresSessionWithSavedCredentials() throws Exception {
        Fixture fixture = new Fixture();
        assertEquals("schedule", fixture.session.execute(() -> "schedule"));
        assertEquals(1, fixture.logins);
        assertEquals(0, fixture.heartbeats);
    }

    @Test
    public void keepsAliveAfterFiveMinutesWithoutLoggingInAgain() throws Exception {
        Fixture fixture = new Fixture();
        fixture.session.ensureAuthenticated();
        fixture.now = SchoolSession.KEEP_ALIVE_INTERVAL - 1;
        fixture.session.ensureAuthenticated();
        assertEquals(0, fixture.heartbeats);
        fixture.now++;
        fixture.session.ensureAuthenticated();
        fixture.session.ensureAuthenticated();
        assertEquals(1, fixture.heartbeats);
        assertEquals(1, fixture.logins);
    }

    @Test
    public void expiredHeartbeatFallsBackToSavedCredentials() throws Exception {
        Fixture fixture = new Fixture();
        fixture.session.ensureAuthenticated();
        fixture.now = SchoolSession.KEEP_ALIVE_INTERVAL;
        fixture.heartbeatFailure = new ApiError("expired", 401);
        assertEquals("schedule", fixture.session.execute(() -> "schedule"));
        assertEquals(1, fixture.heartbeats);
        assertEquals(2, fixture.logins);
    }

    @Test
    public void expiredRequestAuthenticatesAndRetriesOriginalRequest() throws Exception {
        Fixture fixture = new Fixture();
        AtomicInteger requests = new AtomicInteger();
        String result = fixture.session.execute(() -> {
            if (requests.incrementAndGet() == 1) throw new ApiError("expired", 401);
            return "schedule";
        });
        assertEquals("schedule", result);
        assertEquals(2, requests.get());
        assertEquals(2, fixture.logins);
    }

    @Test
    public void retriesAuthenticationWhenNewSessionIsRejected() throws Exception {
        Fixture fixture = new Fixture();
        fixture.loginFailures = 1;
        fixture.session.ensureAuthenticated();
        assertEquals(2, fixture.logins);
        fixture.session.ensureAuthenticated();
        assertEquals(2, fixture.logins);
    }

    @Test
    public void requestRecoveryAlsoRetriesRejectedAuthentication() throws Exception {
        Fixture fixture = new Fixture();
        fixture.session.ensureAuthenticated();
        fixture.loginFailures = 1;
        AtomicInteger requests = new AtomicInteger();
        fixture.session.execute(() -> {
            if (requests.incrementAndGet() == 1) throw new ApiError("expired", 401);
            return "schedule";
        });
        assertEquals(3, fixture.logins);
        assertEquals(2, requests.get());
    }

    @Test
    public void failedRenewalWaitsThenRecoversWithoutManualLogin() throws Exception {
        Fixture fixture = new Fixture();
        fixture.loginFailures = 2;
        assertEquals(503, assertThrows(ApiError.class, fixture.session::ensureAuthenticated).status);
        assertEquals(2, fixture.logins);
        fixture.now = SchoolSession.RETRY_DELAY - 1;
        assertEquals(503, assertThrows(ApiError.class, fixture.session::ensureAuthenticated).status);
        assertEquals(2, fixture.logins);
        fixture.now++;
        fixture.session.ensureAuthenticated();
        assertEquals(3, fixture.logins);
    }

    @Test
    public void repeatedRequestExpiryHasBoundedRetriesAndRemainsRecoverable() throws Exception {
        Fixture fixture = new Fixture();
        AtomicInteger requests = new AtomicInteger();
        ApiError failure = assertThrows(ApiError.class, () -> fixture.session.execute(() -> {
            requests.incrementAndGet();
            throw new ApiError("expired", 401);
        }));
        assertEquals(503, failure.status);
        assertEquals(2, requests.get());
        assertEquals(2, fixture.logins);
        assertEquals(503, assertThrows(ApiError.class, fixture.session::ensureAuthenticated).status);
        fixture.now += SchoolSession.RETRY_DELAY;
        assertEquals("schedule", fixture.session.execute(() -> "schedule"));
        assertEquals(3, fixture.logins);
    }

    @Test
    public void networkFailureDoesNotRepeatPasswordAuthentication() throws Exception {
        Fixture fixture = new Fixture();
        fixture.session.ensureAuthenticated();
        fixture.now = SchoolSession.KEEP_ALIVE_INTERVAL;
        fixture.heartbeatFailure = new ApiError("offline", 504);
        assertEquals(504, assertThrows(ApiError.class, fixture.session::ensureAuthenticated).status);
        assertEquals(1, fixture.logins);
        fixture.heartbeatFailure = null;
        fixture.session.ensureAuthenticated();
        assertEquals(2, fixture.heartbeats);
        assertEquals(1, fixture.logins);
    }

    @Test
    public void explicitLoginClearsAutomaticRetryDelay() throws Exception {
        Fixture fixture = new Fixture();
        fixture.loginFailures = 2;
        assertThrows(ApiError.class, fixture.session::ensureAuthenticated);
        AtomicInteger manualLogins = new AtomicInteger();
        fixture.session.login(manualLogins::incrementAndGet);
        fixture.session.ensureAuthenticated();
        assertEquals(1, manualLogins.get());
        assertEquals(2, fixture.logins);
    }

    @Test
    public void explicitLoginRetriesTransientSessionRejection() throws Exception {
        Fixture fixture = new Fixture();
        AtomicInteger attempts = new AtomicInteger();
        fixture.session.login(() -> {
            if (attempts.incrementAndGet() == 1) throw new ApiError("expired", 401);
        });
        fixture.session.ensureAuthenticated();
        assertEquals(2, attempts.get());
        assertEquals(0, fixture.logins);
    }

    @Test
    public void invalidPasswordIsNotImmediatelyResubmitted() {
        Fixture fixture = new Fixture();
        AtomicInteger attempts = new AtomicInteger();
        ApiError failure = assertThrows(ApiError.class, () -> fixture.session.login(() -> {
            attempts.incrementAndGet();
            throw new ApiError("invalid password", 400);
        }));
        assertEquals(400, failure.status);
        assertEquals(1, attempts.get());
    }

    @Test
    public void ordinaryRequestFailureDoesNotTriggerLogin() throws Exception {
        Fixture fixture = new Fixture();
        fixture.session.ensureAuthenticated();
        ApiError failure = assertThrows(ApiError.class, () -> fixture.session.execute(() -> {
            throw new ApiError("unavailable", 502);
        }));
        assertEquals(502, failure.status);
        assertEquals(1, fixture.logins);
    }

    @Test
    public void clearRequiresFreshAuthentication() throws Exception {
        Fixture fixture = new Fixture();
        fixture.session.ensureAuthenticated();
        fixture.session.clear();
        fixture.session.ensureAuthenticated();
        assertEquals(2, fixture.logins);
    }

    private static final class Fixture {
        long now;
        int heartbeats;
        int logins;
        int loginFailures;
        ApiError heartbeatFailure;
        final SchoolSession session = new SchoolSession(() -> now, () -> {
            heartbeats++;
            if (heartbeatFailure != null) throw heartbeatFailure;
        }, () -> {
            logins++;
            if (loginFailures > 0) {
                loginFailures--;
                throw new ApiError("expired", 401);
            }
        });
    }
}
