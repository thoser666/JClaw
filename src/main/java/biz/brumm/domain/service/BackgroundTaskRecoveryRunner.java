package biz.brumm.domain.service;

import biz.brumm.domain.model.BackgroundTask;
import biz.brumm.domain.port.out.BackgroundTaskStore;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * Crash-Recovery fuer Background-Tasks (P4-08/P4-30): Beim Gateway-Start werden verwaiste
 * RUNNING-Tasks als INTERRUPTED wiedererkannt (kein erneuter Lauf, um Arbeit nicht doppelt
 * auszufuehren). Noch nie gestartete PENDING-Tasks werden erneut eingeplant.
 *
 * <p>Laeuft nach {@link RunRecoveryRunner}, damit die Trajektorien-Altdaten zuerst bereinigt
 * sind, bevor neue Laeufe starten.</p>
 */
@Component
@Order(10)
public class BackgroundTaskRecoveryRunner implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(BackgroundTaskRecoveryRunner.class);
    private static final String INTERRUPTED_MESSAGE =
            "Gateway-Neustart: Task wurde unterbrochen; kein erneuter Lauf zur Vermeidung doppelter Arbeit.";

    private final BackgroundTaskStore store;
    private final BackgroundTaskService backgroundTaskService;

    public BackgroundTaskRecoveryRunner(BackgroundTaskStore store, BackgroundTaskService backgroundTaskService) {
        this.store = store;
        this.backgroundTaskService = backgroundTaskService;
    }

    @Override
    public void run(ApplicationArguments args) {
        int interrupted = store.markOrphanedRunningAsInterrupted(INTERRUPTED_MESSAGE);
        if (interrupted > 0) {
            log.info("{} verwaiste(r) Background-Task(s) als INTERRUPTED wiedererkannt.", interrupted);
        }
        if (backgroundTaskService != null) {
            List<BackgroundTask> resumed = backgroundTaskService.resumePending();
            if (!resumed.isEmpty()) {
                log.info("{} PENDING-Background-Task(s) nach Neustart erneut eingeplant.", resumed.size());
            }
        }
    }
}
