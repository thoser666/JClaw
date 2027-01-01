package biz.brumm.infrastructure.adapter.in.web;

import biz.brumm.domain.model.BrowserCommand;
import biz.brumm.domain.model.BrowserRelay;
import biz.brumm.domain.service.BrowserRelayService;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.time.Instant;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class BrowserRelayControllerTest {

    private MockMvc mvc(BrowserRelayService service) {
        return MockMvcBuilders.standaloneSetup(new BrowserRelayController(service)).build();
    }

    @Test
    void registerRelay() throws Exception {
        BrowserRelayService service = mock(BrowserRelayService.class);
        BrowserRelay relay = new BrowserRelay("r1", "ext-1",
                BrowserRelay.Status.CONNECTED, Instant.now(), 0, Instant.now());
        when(service.registerRelay("r1", "ext-1")).thenReturn(relay);
        mvc(service).perform(post("/api/v1/browser/relays")
                        .contentType("application/json")
                        .content("{\"relayId\":\"r1\",\"extensionId\":\"ext-1\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value("r1"))
                .andExpect(jsonPath("$.extensionId").value("ext-1"));
    }

    @Test
    void listRelays() throws Exception {
        BrowserRelayService service = mock(BrowserRelayService.class);
        when(service.listRelays()).thenReturn(java.util.List.of());
        mvc(service).perform(get("/api/v1/browser/relays"))
                .andExpect(status().isOk());
    }

    @Test
    void getRelay() throws Exception {
        BrowserRelayService service = mock(BrowserRelayService.class);
        BrowserRelay relay = new BrowserRelay("r1", "ext-1",
                BrowserRelay.Status.CONNECTED, Instant.now(), 0, Instant.now());
        when(service.getRelay("r1")).thenReturn(relay);
        mvc(service).perform(get("/api/v1/browser/relays/r1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value("r1"));
    }

    @Test
    void getRelayNotFound() throws Exception {
        BrowserRelayService service = mock(BrowserRelayService.class);
        when(service.getRelay("nope")).thenReturn(null);
        mvc(service).perform(get("/api/v1/browser/relays/nope"))
                .andExpect(status().isNotFound());
    }

    @Test
    void heartbeat() throws Exception {
        BrowserRelayService service = mock(BrowserRelayService.class);
        BrowserRelay updated = new BrowserRelay("r1", "ext-1",
                BrowserRelay.Status.IDLE, Instant.now(), 0, Instant.now());
        when(service.heartbeat("r1")).thenReturn(updated);
        mvc(service).perform(post("/api/v1/browser/relays/r1/heartbeat"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("IDLE"));
    }

    @Test
    void disconnect() throws Exception {
        BrowserRelayService service = mock(BrowserRelayService.class);
        mvc(service).perform(delete("/api/v1/browser/relays/r1"))
                .andExpect(status().isNoContent());
    }

    @Test
    void enqueueCommand() throws Exception {
        BrowserRelayService service = mock(BrowserRelayService.class);
        BrowserCommand cmd = new BrowserCommand("c1", "r1", "openUrl",
                "{\"url\":\"https://example.com\"}",
                BrowserCommand.Status.PENDING, Instant.now(), "");
        when(service.enqueueCommand("r1", "openUrl", "{\"url\":\"https://example.com\"}"))
                .thenReturn(cmd);
        mvc(service).perform(post("/api/v1/browser/relays/r1/commands")
                        .contentType("application/json")
                        .content("{\"action\":\"openUrl\",\"payload\":\"{\\\"url\\\":\\\"https://example.com\\\"}\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value("c1"))
                .andExpect(jsonPath("$.action").value("openUrl"));
    }

    @Test
    void popCommand() throws Exception {
        BrowserRelayService service = mock(BrowserRelayService.class);
        BrowserCommand cmd = new BrowserCommand("c1", "r1", "openUrl", "{}",
                BrowserCommand.Status.SENT, Instant.now(), "");
        when(service.popCommand("r1")).thenReturn(cmd);
        mvc(service).perform(get("/api/v1/browser/relays/r1/commands/next"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value("c1"));
    }

    @Test
    void popCommandNoContentWhenEmpty() throws Exception {
        BrowserRelayService service = mock(BrowserRelayService.class);
        when(service.popCommand("r1")).thenReturn(null);
        mvc(service).perform(get("/api/v1/browser/relays/r1/commands/next"))
                .andExpect(status().isNoContent());
    }

    @Test
    void getCommandReturnsStoredResult() throws Exception {
        BrowserRelayService service = mock(BrowserRelayService.class);
        BrowserCommand cmd = new BrowserCommand("c1", "r1", "readPage", "{}",
                BrowserCommand.Status.COMPLETED, Instant.now(), "<html/>");
        when(service.getCommand("c1")).thenReturn(cmd);
        mvc(service).perform(get("/api/v1/browser/commands/c1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.result").value("<html/>"));
    }

    @Test
    void getCommandNotFound() throws Exception {
        BrowserRelayService service = mock(BrowserRelayService.class);
        when(service.getCommand("nope")).thenReturn(null);
        mvc(service).perform(get("/api/v1/browser/commands/nope"))
                .andExpect(status().isNotFound());
    }

    @Test
    void receiveResult() throws Exception {
        BrowserRelayService service = mock(BrowserRelayService.class);
        mvc(service).perform(post("/api/v1/browser/commands/c1/result")
                        .contentType("application/json")
                        .content("{\"status\":\"COMPLETED\",\"result\":\"ok\"}"))
                .andExpect(status().isOk());
    }
}
