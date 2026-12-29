package biz.brumm.infrastructure.adapter.in.web;

import biz.brumm.config.RateLimitProperties;
import biz.brumm.domain.model.AuditEventTypes;
import biz.brumm.domain.model.AuditOutcome;
import biz.brumm.domain.service.AuditService;
import jakarta.servlet.FilterChain;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.*;

class RateLimitFilterTest {

    private static final Instant NOW = Instant.parse("2026-12-29T10:00:15Z");

    private static RateLimitProperties enabled(int apiLimit, int authLimit, List<String> trusted) {
        return new RateLimitProperties(true,
                new RateLimitProperties.Limit(apiLimit),
                new RateLimitProperties.Limit(authLimit),
                trusted);
    }

    private static MockHttpServletRequest request(String method, String path, String remote) {
        MockHttpServletRequest request = new MockHttpServletRequest(method, path);
        request.setRemoteAddr(remote);
        return request;
    }

    private static FilterChain countingChain(AtomicInteger calls) {
        return (req, res) -> calls.incrementAndGet();
    }

    @Test
    void disabledIsNoOp() throws Exception {
        AuditService audit = mock(AuditService.class);
        RateLimitFilter filter = new RateLimitFilter(RateLimitProperties.defaults(), audit,
                Clock.fixed(NOW, ZoneOffset.UTC));
        AtomicInteger calls = new AtomicInteger();

        MockHttpServletResponse response = new MockHttpServletResponse();
        filter.doFilter(request("GET", "/api/v1/tasks", "203.0.113.5"), response, countingChain(calls));

        assertThat(calls.get()).isEqualTo(1);
        assertThat(response.getStatus()).isEqualTo(200);
        verifyNoInteractions(audit);
    }

    @Test
    @SuppressWarnings("unchecked")
    void exceededLimitReturns429WithRetryAfterAndAuditsWithoutRawIpOrToken() throws Exception {
        AuditService audit = mock(AuditService.class);
        RateLimitFilter filter = new RateLimitFilter(enabled(2, 1, List.of()), audit,
                Clock.fixed(NOW, ZoneOffset.UTC));
        AtomicInteger calls = new AtomicInteger();

        for (int i = 0; i < 2; i++) {
            MockHttpServletRequest req = request("GET", "/api/v1/tasks", "203.0.113.5");
            req.addHeader("Authorization", "Bearer secret-token");
            filter.doFilter(req, new MockHttpServletResponse(), countingChain(calls));
        }
        MockHttpServletResponse blocked = new MockHttpServletResponse();
        MockHttpServletRequest req = request("GET", "/api/v1/tasks", "203.0.113.5");
        req.addHeader("Authorization", "Bearer secret-token");
        filter.doFilter(req, blocked, countingChain(calls));

        assertThat(calls.get()).isEqualTo(2);
        assertThat(blocked.getStatus()).isEqualTo(429);
        assertThat(blocked.getHeader("Retry-After")).isEqualTo("45");
        assertThat(blocked.getContentAsString()).contains("Zu viele Anfragen");
        ArgumentCaptor<Map<String, String>> metadata = ArgumentCaptor.forClass(Map.class);
        verify(audit).recordBestEffort(eq(AuditEventTypes.RATE_LIMIT_EXCEEDED), eq(AuditOutcome.BLOCKED),
                eq(AuditService.ANONYMOUS_ACTOR), isNull(), eq("/api/v1/tasks"), metadata.capture());
        assertThat(metadata.getValue()).containsEntry("group", "api").containsKey("clientHash");
        assertThat(metadata.getValue().values())
                .noneMatch(value -> value.contains("203.0.113.5") || value.contains("secret-token"));
        assertThat(metadata.getValue()).doesNotContainKeys("token", "remote", "client");
    }

    @Test
    void authEndpointsUseStricterLimit() throws Exception {
        RateLimitFilter filter = new RateLimitFilter(enabled(10, 1, List.of()), null,
                Clock.fixed(NOW, ZoneOffset.UTC));
        AtomicInteger calls = new AtomicInteger();

        filter.doFilter(request("POST", "/api/v1/auth/tokens", "203.0.113.5"),
                new MockHttpServletResponse(), countingChain(calls));
        MockHttpServletResponse blocked = new MockHttpServletResponse();
        filter.doFilter(request("POST", "/api/v1/auth/tokens", "203.0.113.5"),
                blocked, countingChain(calls));

        assertThat(calls.get()).isEqualTo(1);
        assertThat(blocked.getStatus()).isEqualTo(429);
        assertThat(blocked.getHeader("Retry-After")).isNotNull();

        MockHttpServletResponse apiResponse = new MockHttpServletResponse();
        filter.doFilter(request("GET", "/api/v1/tasks", "203.0.113.5"),
                apiResponse, countingChain(calls));
        assertThat(calls.get()).isEqualTo(2);
        assertThat(apiResponse.getStatus()).isEqualTo(200);
    }

    @Test
    void untrustedClientIgnoresForwardedHeader() throws Exception {
        RateLimitFilter filter = new RateLimitFilter(enabled(1, 1, List.of("10.0.0.1")), null,
                Clock.fixed(NOW, ZoneOffset.UTC));
        AtomicInteger calls = new AtomicInteger();

        MockHttpServletRequest first = request("GET", "/api/v1/tasks", "203.0.113.7");
        first.addHeader("X-Forwarded-For", "198.51.100.1");
        filter.doFilter(first, new MockHttpServletResponse(), countingChain(calls));

        MockHttpServletRequest second = request("GET", "/api/v1/tasks", "203.0.113.7");
        second.addHeader("X-Forwarded-For", "198.51.100.2");
        MockHttpServletResponse blocked = new MockHttpServletResponse();
        filter.doFilter(second, blocked, countingChain(calls));

        assertThat(calls.get()).isEqualTo(1);
        assertThat(blocked.getStatus()).isEqualTo(429);
    }

    @Test
    void trustedProxyUsesForwardedClientAddress() throws Exception {
        RateLimitFilter filter = new RateLimitFilter(enabled(1, 1, List.of("10.0.0.1")), null,
                Clock.fixed(NOW, ZoneOffset.UTC));
        AtomicInteger calls = new AtomicInteger();

        MockHttpServletRequest first = request("GET", "/api/v1/tasks", "10.0.0.1");
        first.addHeader("X-Forwarded-For", "198.51.100.1");
        filter.doFilter(first, new MockHttpServletResponse(), countingChain(calls));

        MockHttpServletRequest second = request("GET", "/api/v1/tasks", "10.0.0.1");
        second.addHeader("X-Forwarded-For", "198.51.100.2, 10.0.0.1");
        filter.doFilter(second, new MockHttpServletResponse(), countingChain(calls));
        assertThat(calls.get()).isEqualTo(2);

        MockHttpServletRequest third = request("GET", "/api/v1/tasks", "10.0.0.1");
        third.addHeader("X-Forwarded-For", "198.51.100.1");
        MockHttpServletResponse blocked = new MockHttpServletResponse();
        filter.doFilter(third, blocked, countingChain(calls));

        assertThat(calls.get()).isEqualTo(2);
        assertThat(blocked.getStatus()).isEqualTo(429);
    }

    @Test
    void windowResetsInNextMinute() throws Exception {
        MutableClock clock = new MutableClock(Instant.parse("2026-12-29T10:00:59Z"));
        AuditService audit = mock(AuditService.class);
        RateLimitFilter filter = new RateLimitFilter(enabled(1, 1, List.of()), audit, clock);
        AtomicInteger calls = new AtomicInteger();

        filter.doFilter(request("GET", "/api/v1/tasks", "203.0.113.5"),
                new MockHttpServletResponse(), countingChain(calls));
        MockHttpServletResponse blocked = new MockHttpServletResponse();
        filter.doFilter(request("GET", "/api/v1/tasks", "203.0.113.5"),
                blocked, countingChain(calls));
        assertThat(blocked.getStatus()).isEqualTo(429);

        clock.set(Instant.parse("2026-12-29T10:01:00Z"));
        MockHttpServletResponse nextMinute = new MockHttpServletResponse();
        filter.doFilter(request("GET", "/api/v1/tasks", "203.0.113.5"),
                nextMinute, countingChain(calls));

        assertThat(calls.get()).isEqualTo(2);
        assertThat(nextMinute.getStatus()).isEqualTo(200);
        verify(audit, times(1)).recordBestEffort(eq(AuditEventTypes.RATE_LIMIT_EXCEEDED), any(), anyString(),
                any(), anyString(), any());
    }

    private static final class MutableClock extends Clock {
        private volatile Instant instant;

        private MutableClock(Instant instant) {
            this.instant = instant;
        }

        void set(Instant newInstant) {
            this.instant = newInstant;
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return instant;
        }
    }
}
