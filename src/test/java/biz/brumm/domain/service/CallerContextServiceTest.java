package biz.brumm.domain.service;

import biz.brumm.config.CallerProperties;
import biz.brumm.domain.model.CallerContext;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class CallerContextServiceTest {

    private static CallerContextService service(CallerProperties.Role restricted) {
        CallerProperties properties = new CallerProperties("system",
                restricted == null ? Map.of() : Map.of("restricted", restricted));
        return new CallerContextService(properties);
    }

    @Test
    void missingRoleUsesDefaultSystemRole() {
        CallerContext context = service(null).resolve("http", null);

        assertThat(context.actor()).isEqualTo("http");
        assertThat(context.allowsTool("runCommand")).isTrue();
        assertThat(context.allowsChannel("jeder")).isTrue();
    }

    @Test
    void configuredRoleAppliesToolSandboxAndChannelBounds() {
        CallerContextService service = service(new CallerProperties.Role(
                List.of("readFile", "glob"), false, false, List.of("ch-1")));

        CallerContext context = service.resolve("token:k1", "restricted");

        assertThat(context.actor()).isEqualTo("token:k1");
        assertThat(context.allowsTool("readFile")).isTrue();
        assertThat(context.allowsTool("runCommand")).isFalse();
        assertThat(context.allowsTool("writeFile")).isFalse();
        assertThat(context.allowsTool("apply_patch")).isFalse();
        assertThat(context.allowsTool("calculate")).isFalse();
        assertThat(context.allowsChannel("ch-1")).isTrue();
        assertThat(context.allowsChannel("ch-2")).isFalse();
    }

    @Test
    void unknownRoleIsFailClosed() {
        CallerContext context = service(null).resolve("token:k1", "gibt-es-nicht");

        assertThat(context.actor()).isEqualTo("token:k1");
        assertThat(context.allowsTool("readFile")).isFalse();
        assertThat(context.allowsTool("runCommand")).isFalse();
        assertThat(context.allowsChannel("ch-1")).isFalse();
    }

    @Test
    void roleWithoutLimitsKeepsUnrestrictedDefaults() {
        CallerContext context = service(new CallerProperties.Role(null, null, null, null))
                .resolve("token:k1", "restricted");

        assertThat(context.allowsTool("runCommand")).isTrue();
        assertThat(context.allowsTool("writeFile")).isTrue();
        assertThat(context.allowsChannel("beliebig")).isTrue();
    }

    @Test
    void emptyListsInRoleDenyAllToolsAndChannels() {
        CallerContext context = service(new CallerProperties.Role(List.of(), true, true, List.of()))
                .resolve("token:k1", "restricted");

        assertThat(context.allowsTool("readFile")).isFalse();
        assertThat(context.allowsTool("runCommand")).isFalse();
        assertThat(context.allowsChannel("ch-1")).isFalse();
    }

    @Test
    void knownRoleCheckAcceptsSystemAndConfiguredRoles() {
        CallerContextService service = service(new CallerProperties.Role(List.of("readFile"), true, true, null));

        assertThat(service.isKnownRole("system")).isTrue();
        assertThat(service.isKnownRole("restricted")).isTrue();
        assertThat(service.isKnownRole("unbekannt")).isFalse();
        assertThat(service.isKnownRole(" ")).isFalse();
    }
}
