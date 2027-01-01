package biz.brumm.infrastructure.adapter.in.web;

import biz.brumm.domain.model.ComputerUseCommand;
import biz.brumm.domain.model.ComputerUseSession;
import biz.brumm.domain.model.Screenshot;
import biz.brumm.domain.service.ComputerUseService;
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

class ComputerUseControllerTest {

    private MockMvc mvc(ComputerUseService service) {
        return MockMvcBuilders.standaloneSetup(new ComputerUseController(service)).build();
    }

    @Test
    void createSession() throws Exception {
        ComputerUseService service = mock(ComputerUseService.class);
        ComputerUseSession session = new ComputerUseSession("s1", "ctx-1",
                ComputerUseSession.State.IDLE, null, null, null, Instant.now(), null);
        when(service.createSession("ctx-1")).thenReturn(session);
        mvc(service).perform(post("/api/v1/computer-use/sessions")
                        .contentType("application/json")
                        .content("{\"contextId\":\"ctx-1\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value("s1"))
                .andExpect(jsonPath("$.state").value("IDLE"));
    }

    @Test
    void getSession() throws Exception {
        ComputerUseService service = mock(ComputerUseService.class);
        ComputerUseSession session = new ComputerUseSession("s1", null,
                ComputerUseSession.State.RUNNING, "agent", null, null, Instant.now(), null);
        when(service.getSession("s1")).thenReturn(session);
        mvc(service).perform(get("/api/v1/computer-use/sessions/s1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value("s1"))
                .andExpect(jsonPath("$.currentActor").value("agent"));
    }

    @Test
    void getSessionNotFound() throws Exception {
        ComputerUseService service = mock(ComputerUseService.class);
        when(service.getSession("nope")).thenReturn(null);
        mvc(service).perform(get("/api/v1/computer-use/sessions/nope"))
                .andExpect(status().isNotFound());
    }

    @Test
    void listSessions() throws Exception {
        ComputerUseService service = mock(ComputerUseService.class);
        when(service.listSessions()).thenReturn(java.util.List.of());
        mvc(service).perform(get("/api/v1/computer-use/sessions"))
                .andExpect(status().isOk());
    }

    @Test
    void takeScreenshot() throws Exception {
        ComputerUseService service = mock(ComputerUseService.class);
        Screenshot shot = new Screenshot("sh1", "s1",
                "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mNk+M9QDwADhgGAWjR9awAAAABJRU5ErkJggg==",
                1920, 1080, "png", Instant.now());
        when(service.takeScreenshot("s1")).thenReturn(shot);
        mvc(service).perform(post("/api/v1/computer-use/sessions/s1/screenshot"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value("sh1"))
                .andExpect(jsonPath("$.width").value(1920));
    }

    @Test
    void click() throws Exception {
        ComputerUseService service = mock(ComputerUseService.class);
        ComputerUseCommand cmd = new ComputerUseCommand("c1", "s1", "click",
                500, 300, null, null, null,
                ComputerUseCommand.Status.PENDING, "", Instant.now());
        when(service.click("s1", 500, 300)).thenReturn(cmd);
        mvc(service).perform(post("/api/v1/computer-use/sessions/s1/click")
                        .contentType("application/json")
                        .content("{\"x\":500,\"y\":300}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.action").value("click"))
                .andExpect(jsonPath("$.x").value(500));
    }

    @Test
    void type() throws Exception {
        ComputerUseService service = mock(ComputerUseService.class);
        ComputerUseCommand cmd = new ComputerUseCommand("c1", "s1", "type",
                null, null, "Hallo", null, null,
                ComputerUseCommand.Status.PENDING, "", Instant.now());
        when(service.type("s1", "Hallo")).thenReturn(cmd);
        mvc(service).perform(post("/api/v1/computer-use/sessions/s1/type")
                        .contentType("application/json")
                        .content("{\"text\":\"Hallo\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.action").value("type"))
                .andExpect(jsonPath("$.text").value("Hallo"));
    }

    @Test
    void hotkey() throws Exception {
        ComputerUseService service = mock(ComputerUseService.class);
        ComputerUseCommand cmd = new ComputerUseCommand("c1", "s1", "hotkey",
                null, null, "ctrl+c", null, null,
                ComputerUseCommand.Status.PENDING, "", Instant.now());
        when(service.hotkey("s1", "ctrl+c")).thenReturn(cmd);
        mvc(service).perform(post("/api/v1/computer-use/sessions/s1/hotkey")
                        .contentType("application/json")
                        .content("{\"keys\":\"ctrl+c\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.action").value("hotkey"));
    }

    @Test
    void scroll() throws Exception {
        ComputerUseService service = mock(ComputerUseService.class);
        ComputerUseCommand cmd = new ComputerUseCommand("c1", "s1", "scroll",
                100, 200, null, 0, -3,
                ComputerUseCommand.Status.PENDING, "", Instant.now());
        when(service.scroll("s1", 100, 200, 0, -3)).thenReturn(cmd);
        mvc(service).perform(post("/api/v1/computer-use/sessions/s1/scroll")
                        .contentType("application/json")
                        .content("{\"x\":100,\"y\":200,\"scrollX\":0,\"scrollY\":-3}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.action").value("scroll"));
    }

    @Test
    void interrupt() throws Exception {
        ComputerUseService service = mock(ComputerUseService.class);
        ComputerUseSession updated = new ComputerUseSession("s1", null,
                ComputerUseSession.State.INTERRUPTED, "agent", null, null, Instant.now(), null);
        when(service.interrupt("s1")).thenReturn(updated);
        mvc(service).perform(post("/api/v1/computer-use/sessions/s1/interrupt"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.state").value("INTERRUPTED"));
    }

    @Test
    void recover() throws Exception {
        ComputerUseService service = mock(ComputerUseService.class);
        ComputerUseSession updated = new ComputerUseSession("s1", null,
                ComputerUseSession.State.IDLE, "user", null, null, Instant.now(), null);
        when(service.recover("s1")).thenReturn(updated);
        mvc(service).perform(post("/api/v1/computer-use/sessions/s1/recover"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.state").value("IDLE"))
                .andExpect(jsonPath("$.currentActor").value("user"));
    }

    @Test
    void popCommand() throws Exception {
        ComputerUseService service = mock(ComputerUseService.class);
        ComputerUseCommand cmd = new ComputerUseCommand("c1", "s1", "click", 1, 2, null, null, null,
                ComputerUseCommand.Status.SENT, "", Instant.now());
        when(service.popCommand("s1")).thenReturn(cmd);
        mvc(service).perform(get("/api/v1/computer-use/sessions/s1/commands/next"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value("c1"));
    }

    @Test
    void popCommandNoContentWhenEmpty() throws Exception {
        ComputerUseService service = mock(ComputerUseService.class);
        when(service.popCommand("s1")).thenReturn(null);
        mvc(service).perform(get("/api/v1/computer-use/sessions/s1/commands/next"))
                .andExpect(status().isNoContent());
    }

    @Test
    void getCommandReturnsStoredResult() throws Exception {
        ComputerUseService service = mock(ComputerUseService.class);
        ComputerUseCommand cmd = new ComputerUseCommand("c1", "s1", "click", 1, 2, null, null, null,
                ComputerUseCommand.Status.COMPLETED, "clicked", Instant.now());
        when(service.getCommand("c1")).thenReturn(cmd);
        mvc(service).perform(get("/api/v1/computer-use/commands/c1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.result").value("clicked"));
    }

    @Test
    void getCommandNotFound() throws Exception {
        ComputerUseService service = mock(ComputerUseService.class);
        when(service.getCommand("nope")).thenReturn(null);
        mvc(service).perform(get("/api/v1/computer-use/commands/nope"))
                .andExpect(status().isNotFound());
    }

    @Test
    void receiveResult() throws Exception {
        ComputerUseService service = mock(ComputerUseService.class);
        mvc(service).perform(post("/api/v1/computer-use/commands/c1/result")
                        .contentType("application/json")
                        .content("{\"status\":\"COMPLETED\",\"result\":\"ok\"}"))
                .andExpect(status().isOk());
    }

    @Test
    void deleteSession() throws Exception {
        ComputerUseService service = mock(ComputerUseService.class);
        mvc(service).perform(delete("/api/v1/computer-use/sessions/s1"))
                .andExpect(status().isNoContent());
    }
}
