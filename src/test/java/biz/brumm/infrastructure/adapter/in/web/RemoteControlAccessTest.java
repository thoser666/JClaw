package biz.brumm.infrastructure.adapter.in.web;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.web.servlet.MockMvc;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Prüft, dass das Remote-Control-Gate tatsächlich verdrahtet ist:
 * Computer-Use und Browser-Relais sind im Standardkontext (Deny-by-Default) mit 403
 * gesperrt, während unbeteiligte APIs erreichbar bleiben.
 */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:remotecontroltest;DB_CLOSE_DELAY=-1",
        "spring.sql.init.mode=always"
})
@AutoConfigureMockMvc
class RemoteControlAccessTest {

    @Autowired
    private MockMvc mockMvc;

    @Test
    void browserRelaysAreForbiddenByDefault() throws Exception {
        mockMvc.perform(get("/api/v1/browser/relays"))
                .andExpect(status().isForbidden());
    }

    @Test
    void computerUseIsForbiddenByDefault() throws Exception {
        mockMvc.perform(post("/api/v1/computer-use/sessions"))
                .andExpect(status().isForbidden());
    }

    @Test
    void unrelatedApisStayReachable() throws Exception {
        mockMvc.perform(get("/api/v1/talk/sessions"))
                .andExpect(status().isOk());
    }
}
