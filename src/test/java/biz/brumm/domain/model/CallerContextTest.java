package biz.brumm.domain.model;

import org.junit.jupiter.api.Test;

import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class CallerContextTest {

    @Test
    void systemContextAllowsAllToolsAndChannels() {
        CallerContext context = CallerContext.system();

        assertThat(context.actor()).isEqualTo(CallerContext.SYSTEM_ACTOR);
        assertThat(context.allowsTool("runCommand")).isTrue();
        assertThat(context.allowsTool("writeFile")).isTrue();
        assertThat(context.allowsTool("apply_patch")).isTrue();
        assertThat(context.allowsTool("readFile")).isTrue();
        assertThat(context.allowsChannel("beliebiger-channel")).isTrue();
    }

    @Test
    void sandboxRulesDenyShellAndFileWrite() {
        CallerContext context = new CallerContext("token:k1", null, false, false, null);

        assertThat(context.allowsTool("runCommand")).isFalse();
        assertThat(context.allowsTool("writeFile")).isFalse();
        assertThat(context.allowsTool("apply_patch")).isFalse();
        assertThat(context.allowsTool("readFile")).isTrue();
        assertThat(context.allowsTool("glob")).isTrue();
    }

    @Test
    void allowlistLimitsTools() {
        CallerContext context = new CallerContext("token:k1", Set.of("readFile", "glob"), true, true, null);

        assertThat(context.allowsTool("readFile")).isTrue();
        assertThat(context.allowsTool("glob")).isTrue();
        assertThat(context.allowsTool("runCommand")).isFalse();
        assertThat(context.allowsTool(" ")).isFalse();
    }

    @Test
    void channelBoundaryLimitsOutboundChannels() {
        CallerContext context = new CallerContext("token:k1", null, true, true, Set.of("ch-1"));

        assertThat(context.allowsChannel("ch-1")).isTrue();
        assertThat(context.allowsChannel("ch-2")).isFalse();
        assertThat(new CallerContext("a", null, true, true, Set.of()).allowsChannel("ch-1")).isFalse();
        assertThat(CallerContext.denyAll("unbekannt").allowsChannel("ch-1")).isFalse();
    }

    @Test
    void denyAllDeniesEveryToolAndChannel() {
        CallerContext context = CallerContext.denyAll("token:unbekannt");

        assertThat(context.allowsTool("readFile")).isFalse();
        assertThat(context.allowsTool("calculate")).isFalse();
        assertThat(context.allowsChannel("ch-1")).isFalse();
    }

    @Test
    void blankActorFallsBackToSystemActor() {
        CallerContext context = new CallerContext(" ", null, true, true, null);

        assertThat(context.actor()).isEqualTo(CallerContext.SYSTEM_ACTOR);
    }
}
