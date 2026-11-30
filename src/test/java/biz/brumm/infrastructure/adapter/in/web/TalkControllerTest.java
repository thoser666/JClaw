package biz.brumm.infrastructure.adapter.in.web;

import biz.brumm.domain.model.TalkSession;
import biz.brumm.domain.service.TalkService;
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

class TalkControllerTest {

    private MockMvc mvc(TalkService service) {
        return MockMvcBuilders.standaloneSetup(new TalkController(service)).build();
    }

    @Test
    void createSession() throws Exception {
        TalkService service = mock(TalkService.class);
        TalkSession session = new TalkSession("t1", "ctx-1",
                TalkSession.State.IDLE, null,
                TalkSession.MicPermission.PROMPT, 0, Instant.now(), null);
        when(service.createSession("ctx-1")).thenReturn(session);
        mvc(service).perform(post("/api/v1/talk/sessions")
                        .contentType("application/json")
                        .content("{\"contextId\":\"ctx-1\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value("t1"))
                .andExpect(jsonPath("$.state").value("IDLE"));
    }

    @Test
    void getSession() throws Exception {
        TalkService service = mock(TalkService.class);
        TalkSession session = new TalkSession("t1", null,
                TalkSession.State.LISTENING, "user",
                TalkSession.MicPermission.GRANTED, 0, Instant.now(), null);
        when(service.getSession("t1")).thenReturn(session);
        mvc(service).perform(get("/api/v1/talk/sessions/t1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value("t1"))
                .andExpect(jsonPath("$.currentTurn").value("user"));
    }

    @Test
    void getSessionNotFound() throws Exception {
        TalkService service = mock(TalkService.class);
        when(service.getSession("nope")).thenReturn(null);
        mvc(service).perform(get("/api/v1/talk/sessions/nope"))
                .andExpect(status().isNotFound());
    }

    @Test
    void listSessions() throws Exception {
        TalkService service = mock(TalkService.class);
        when(service.listSessions()).thenReturn(java.util.List.of());
        mvc(service).perform(get("/api/v1/talk/sessions"))
                .andExpect(status().isOk());
    }

    @Test
    void setMicPermission() throws Exception {
        TalkService service = mock(TalkService.class);
        TalkSession updated = new TalkSession("t1", null,
                TalkSession.State.IDLE, null,
                TalkSession.MicPermission.GRANTED, 0, Instant.now(), null);
        when(service.setMicPermission("t1", TalkSession.MicPermission.GRANTED))
                .thenReturn(updated);
        mvc(service).perform(post("/api/v1/talk/sessions/t1/mic")
                        .contentType("application/json")
                        .content("{\"permission\":\"GRANTED\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.micPermission").value("GRANTED"));
    }

    @Test
    void takeTurn() throws Exception {
        TalkService service = mock(TalkService.class);
        TalkSession updated = new TalkSession("t1", null,
                TalkSession.State.IDLE, "agent",
                TalkSession.MicPermission.GRANTED, 0, Instant.now(), null);
        when(service.takeTurn("t1", "agent")).thenReturn(updated);
        mvc(service).perform(post("/api/v1/talk/sessions/t1/turn")
                        .contentType("application/json")
                        .content("{\"nextTurn\":\"agent\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.currentTurn").value("agent"));
    }

    @Test
    void interrupt() throws Exception {
        TalkService service = mock(TalkService.class);
        TalkSession updated = new TalkSession("t1", null,
                TalkSession.State.INTERRUPTED, "agent",
                TalkSession.MicPermission.GRANTED, 1, Instant.now(), null);
        when(service.interrupt("t1")).thenReturn(updated);
        mvc(service).perform(post("/api/v1/talk/sessions/t1/interrupt"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.state").value("INTERRUPTED"))
                .andExpect(jsonPath("$.interruptionCount").value(1));
    }

    @Test
    void recover() throws Exception {
        TalkService service = mock(TalkService.class);
        TalkSession updated = new TalkSession("t1", null,
                TalkSession.State.LISTENING, "user",
                TalkSession.MicPermission.GRANTED, 1, Instant.now(), null);
        when(service.recover("t1")).thenReturn(updated);
        mvc(service).perform(post("/api/v1/talk/sessions/t1/recover"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.state").value("LISTENING"))
                .andExpect(jsonPath("$.currentTurn").value("user"));
    }

    @Test
    void endSession() throws Exception {
        TalkService service = mock(TalkService.class);
        mvc(service).perform(delete("/api/v1/talk/sessions/t1"))
                .andExpect(status().isNoContent());
    }
}