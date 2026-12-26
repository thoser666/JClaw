package biz.brumm.infrastructure.adapter.in.web;

import biz.brumm.config.CallerProperties;
import biz.brumm.domain.model.ApiKey;
import biz.brumm.domain.model.CallerContext;
import biz.brumm.domain.service.AuthService;
import biz.brumm.domain.service.CallerContextHolder;
import biz.brumm.domain.service.CallerContextService;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class CallerContextFilterTest {

    private static CallerContextService restrictedService() {
        return new CallerContextService(new CallerProperties("system", Map.of(
                "restricted", new CallerProperties.Role(List.of("readFile"), false, false, List.of("ch-1")))));
    }

    @Test
    void resolvesApiKeyActorAndRoleAndRestoresThreadAfterRequest() throws Exception {
        AuthService authService = mock(AuthService.class);
        ApiKey key = new ApiKey("k1", "bot", "hash", Instant.now(), "restricted");
        when(authService.findApiKeyByToken("secret")).thenReturn(Optional.of(key));
        CallerContextFilter filter = new CallerContextFilter(restrictedService(), authService);
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/v1/tasks");
        request.addHeader("Authorization", "Bearer secret");
        AtomicReference<CallerContext> seen = new AtomicReference<>();

        filter.doFilter(request, new MockHttpServletResponse(),
                (req, res) -> seen.set(CallerContextHolder.current()));

        assertThat(seen.get()).isNotNull();
        assertThat(seen.get().actor()).isEqualTo("token:k1");
        assertThat(seen.get().allowsTool("readFile")).isTrue();
        assertThat(seen.get().allowsTool("runCommand")).isFalse();
        assertThat(seen.get().allowsChannel("ch-1")).isTrue();
        assertThat(seen.get().allowsChannel("ch-2")).isFalse();
        assertThat(CallerContextHolder.current()).isNull();
    }

    @Test
    void withoutTokenUsesDefaultRole() throws Exception {
        CallerContextFilter filter = new CallerContextFilter(restrictedService(), null);
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/v1/tasks");
        AtomicReference<CallerContext> seen = new AtomicReference<>();

        filter.doFilter(request, new MockHttpServletResponse(),
                (req, res) -> seen.set(CallerContextHolder.current()));

        assertThat(seen.get().actor()).isEqualTo("http");
        assertThat(seen.get().allowsTool("runCommand")).isTrue();
        assertThat(seen.get().allowsChannel("beliebig")).isTrue();
    }

    @Test
    void unknownTokenFallsBackToDefaultRole() throws Exception {
        AuthService authService = mock(AuthService.class);
        when(authService.findApiKeyByToken("invalid")).thenReturn(Optional.empty());
        CallerContextFilter filter = new CallerContextFilter(restrictedService(), authService);
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/v1/tasks");
        request.addHeader("Authorization", "Bearer invalid");
        AtomicReference<CallerContext> seen = new AtomicReference<>();

        filter.doFilter(request, new MockHttpServletResponse(),
                (req, res) -> seen.set(CallerContextHolder.current()));

        assertThat(seen.get().actor()).isEqualTo("http");
        assertThat(seen.get().allowsTool("runCommand")).isTrue();
    }
}
