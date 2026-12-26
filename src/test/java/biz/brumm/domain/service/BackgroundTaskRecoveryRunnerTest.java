package biz.brumm.domain.service;

import biz.brumm.domain.model.BackgroundTask;
import biz.brumm.domain.model.BackgroundTaskStatus;
import biz.brumm.domain.port.out.BackgroundTaskStore;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;

import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class BackgroundTaskRecoveryRunnerTest {

    @Test
    void recoversOrphanedRunningTasksAsInterruptedAndResumesPending() {
        BackgroundTaskStore store = mock(BackgroundTaskStore.class);
        BackgroundTaskService service = mock(BackgroundTaskService.class);
        BackgroundTask pending = new BackgroundTask("p1", "s1", "Prompt", BackgroundTaskStatus.PENDING,
                null, null, Instant.now(), null, null);
        when(service.resumePending()).thenReturn(List.of(pending));
        BackgroundTaskRecoveryRunner runner = new BackgroundTaskRecoveryRunner(store, service);

        runner.run(null);

        verify(store).markOrphanedRunningAsInterrupted(anyString());
        verify(service).resumePending();
    }
}
