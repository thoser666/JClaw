package biz.brumm.infrastructure.adapter.in.web;

import biz.brumm.config.RemoteControlProperties;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import static org.assertj.core.api.Assertions.assertThat;

class RemoteControlInterceptorTest {

    private RemoteControlInterceptor interceptor(boolean enabled) {
        return new RemoteControlInterceptor(new RemoteControlProperties(enabled, false), true);
    }

    private MockHttpServletRequest request(String method, String path) {
        MockHttpServletRequest request = new MockHttpServletRequest(method, path);
        request.setRemoteAddr("127.0.0.1");
        return request;
    }

    @Test
    void blocksRemoteControlWhenDisabled() throws Exception {
        MockHttpServletResponse response = new MockHttpServletResponse();

        boolean allowed = interceptor(false).preHandle(
                request("GET", "/api/v1/browser/relays"), response, new Object());

        assertThat(allowed).isFalse();
        assertThat(response.getStatus()).isEqualTo(403);
        assertThat(response.getContentAsString()).contains("Remote-Control ist deaktiviert");
    }

    @Test
    void allowsRemoteControlWhenEnabled() throws Exception {
        MockHttpServletResponse response = new MockHttpServletResponse();

        boolean allowed = interceptor(true).preHandle(
                request("POST", "/api/v1/computer-use/sessions"), response, new Object());

        assertThat(allowed).isTrue();
        assertThat(response.getStatus()).isEqualTo(200);
        assertThat(response.getContentAsString()).isEmpty();
    }
}
