package biz.brumm.infrastructure.adapter.in.web;

import biz.brumm.domain.model.PromptCacheEntry;
import biz.brumm.domain.service.PromptCacheService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.time.Instant;
import java.util.List;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class PromptCacheControllerTest {

    private MockMvc mvc(PromptCacheService service) {
        return MockMvcBuilders.standaloneSetup(new PromptCacheController(service)).build();
    }

    @Test
    void statsReturnsSizeAndEnabled() throws Exception {
        PromptCacheService service = mock(PromptCacheService.class);
        when(service.size()).thenReturn(3);
        when(service.sessionIds()).thenReturn(List.of("s1", "s2", "s3"));
        mvc(service).perform(get("/api/v1/promptcache"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.size").value(3))
                .andExpect(jsonPath("$.sessionIds", org.hamcrest.Matchers.hasSize(3)));
    }

    @Test
    void getReturnsEntry() throws Exception {
        PromptCacheService service = mock(PromptCacheService.class);
        PromptCacheEntry entry = new PromptCacheEntry("s1", "Hallo", 10, Instant.now());
        when(service.get("s1")).thenReturn(entry);
        mvc(service).perform(get("/api/v1/promptcache/s1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.sessionId").value("s1"))
                .andExpect(jsonPath("$.prompt").value("Hallo"));
    }

    @Test
    void getReturnsNotFoundWhenMissing() throws Exception {
        PromptCacheService service = mock(PromptCacheService.class);
        when(service.get("nope")).thenReturn(null);
        mvc(service).perform(get("/api/v1/promptcache/nope"))
                .andExpect(status().isNotFound());
    }

    @Test
    void putStoresEntry() throws Exception {
        PromptCacheService service = mock(PromptCacheService.class);
        mvc(service).perform(post("/api/v1/promptcache/s1")
                        .param("prompt", "Hallo Welt"))
                .andExpect(status().isOk());
    }

    @Test
    void removeDeletesEntry() throws Exception {
        PromptCacheService service = mock(PromptCacheService.class);
        mvc(service).perform(delete("/api/v1/promptcache/s1"))
                .andExpect(status().isNoContent());
    }

    @Test
    void prewarmReturnsWarmedCount() throws Exception {
        PromptCacheService service = mock(PromptCacheService.class);
        when(service.prewarmIdleSessions()).thenReturn(2);
        when(service.size()).thenReturn(5);
        mvc(service).perform(post("/api/v1/promptcache/prewarm"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.warmed").value(2))
                .andExpect(jsonPath("$.size").value(5));
    }

    @Test
    void clearClearsCache() throws Exception {
        PromptCacheService service = mock(PromptCacheService.class);
        mvc(service).perform(post("/api/v1/promptcache/clear"))
                .andExpect(status().isOk());
    }
}