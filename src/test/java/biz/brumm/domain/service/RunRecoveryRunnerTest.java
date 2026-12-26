package biz.brumm.domain.service;

import biz.brumm.config.RunHistoryProperties;
import biz.brumm.domain.port.out.AutomationRunStore;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class RunRecoveryRunnerTest {

    @Test
    void marksOrphanedRunsAndAutomationsInterruptedAndAppliesRetention() {
        Instant now = Instant.parse("2026-12-26T10:00:00Z");
        Clock clock = Clock.fixed(now, ZoneOffset.UTC);
        RunHistoryService runHistoryService = mock(RunHistoryService.class);
        AutomationRunStore automationRunStore = mock(AutomationRunStore.class);
        when(runHistoryService.markOrphanedRunningAsInterrupted()).thenReturn(2);
        when(runHistoryService.pruneExpired()).thenReturn(1);
        when(runHistoryService.enforceBudget()).thenReturn(3);
        RunRecoveryRunner runner = new RunRecoveryRunner(runHistoryService, automationRunStore,
                new RunHistoryProperties(1000, 7, "./unused"), clock);

        runner.run(null);

        verify(runHistoryService).markOrphanedRunningAsInterrupted();
        verify(automationRunStore).markRunningAsInterrupted(now);
        verify(automationRunStore).deleteTerminalBefore(now.minusSeconds(7L * 24 * 3600));
        verify(runHistoryService).pruneExpired();
        verify(runHistoryService).enforceBudget();
    }

    @Test
    void skipsAutomationRetentionWhenRetentionIsDisabled() {
        RunHistoryService runHistoryService = mock(RunHistoryService.class);
        AutomationRunStore automationRunStore = mock(AutomationRunStore.class);
        RunRecoveryRunner runner = new RunRecoveryRunner(runHistoryService, automationRunStore,
                new RunHistoryProperties(0, 0, "./unused"), Clock.systemUTC());

        runner.run(null);

        verify(automationRunStore, never()).deleteTerminalBefore(any());
    }
}
