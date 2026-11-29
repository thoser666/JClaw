package biz.brumm.infrastructure.adapter.in.web;

import biz.brumm.domain.model.TtsPersona;
import biz.brumm.domain.model.VoiceCall;
import biz.brumm.domain.service.VoiceCallService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class VoiceCallControllerTest {

    private static ObjectProvider<VoiceCallService> service(VoiceCallService s) {
        @SuppressWarnings("unchecked")
        ObjectProvider<VoiceCallService> p = mock(ObjectProvider.class);
        when(p.getIfAvailable()).thenReturn(s);
        return p;
    }

    private MockMvc mvc(ObjectProvider<VoiceCallService> provider) {
        return MockMvcBuilders.standaloneSetup(new VoiceCallController(provider.getIfAvailable())).build();
    }

    @Test
    void registerPersona() throws Exception {
        TtsPersona p = new TtsPersona("p1", "Alloy", "alloy", "de", "mp3", null);
        VoiceCallService svc = mock(VoiceCallService.class);
        when(svc.registerPersona(p)).thenReturn(p);
        mvc(service(svc)).perform(post("/api/v1/voice/personas")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"id\":\"p1\",\"name\":\"Alloy\",\"voice\":\"alloy\",\"language\":\"de\",\"format\":\"mp3\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value("p1"))
                .andExpect(jsonPath("$.name").value("Alloy"));
    }

    @Test
    void listPersonas() throws Exception {
        VoiceCallService svc = mock(VoiceCallService.class);
        when(svc.listPersonas()).thenReturn(List.of(new TtsPersona("p1", "Alloy", "alloy", "de", "mp3", null)));
        mvc(service(svc)).perform(get("/api/v1/voice/personas"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", org.hamcrest.Matchers.hasSize(1)));
    }

    @Test
    void getPersonaNotFound() throws Exception {
        VoiceCallService svc = mock(VoiceCallService.class);
        when(svc.getPersona("nope")).thenReturn(null);
        mvc(service(svc)).perform(get("/api/v1/voice/personas/nope"))
                .andExpect(status().isNotFound());
    }

    @Test
    void createCall() throws Exception {
        VoiceCall call = new VoiceCall("c1", "s1", "p1", VoiceCall.State.ACTIVE, "caller",
                Instant.now(), null);
        VoiceCallService svc = mock(VoiceCallService.class);
        when(svc.createCall("s1", "p1")).thenReturn(call);
        mvc(service(svc)).perform(post("/api/v1/voice/calls")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"sessionId\":\"s1\",\"personaId\":\"p1\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value("c1"))
                .andExpect(jsonPath("$.state").value("ACTIVE"));
    }

    @Test
    void getCallNotFound() throws Exception {
        VoiceCallService svc = mock(VoiceCallService.class);
        when(svc.getCall("nope")).thenReturn(null);
        mvc(service(svc)).perform(get("/api/v1/voice/calls/nope"))
                .andExpect(status().isNotFound());
    }

    @Test
    void listCalls() throws Exception {
        VoiceCallService svc = mock(VoiceCallService.class);
        when(svc.listCalls()).thenReturn(List.of());
        mvc(service(svc)).perform(get("/api/v1/voice/calls"))
                .andExpect(status().isOk());
    }

    @Test
    void takeTurn() throws Exception {
        VoiceCall call = new VoiceCall("c1", "s1", null, VoiceCall.State.ACTIVE, "callee",
                Instant.now(), null);
        VoiceCallService svc = mock(VoiceCallService.class);
        when(svc.takeTurn("c1", "callee", "Hallo")).thenReturn(call);
        mvc(service(svc)).perform(post("/api/v1/voice/calls/c1/turn")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"nextTurn\":\"callee\",\"ttsText\":\"Hallo\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.currentTurn").value("callee"));
    }

    @Test
    void endCall() throws Exception {
        VoiceCallService svc = mock(VoiceCallService.class);
        mvc(service(svc)).perform(delete("/api/v1/voice/calls/c1"))
                .andExpect(status().isNoContent());
    }
}