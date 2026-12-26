package biz.brumm.domain.service;

import biz.brumm.config.RunHistoryProperties;
import biz.brumm.domain.port.out.AutomationRunStore;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Objects;

/**
 * Crash-Recovery beim Gateway-Start (P4-30): offene Agent-Laeufe und Automation-Claims
 * werden als INTERRUPTED wiedererkannt, damit sie nicht doppelt ausgefuehrt werden.
 * Danach laufen Retention und Speicherbudget der Run-History (P4-27).
 */
@Component
@Order(0)
public class RunRecoveryRunner implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(RunRecoveryRunner.class);

    private final RunHistoryService runHistoryService;
    private final AutomationRunStore automationRunStore;
    private final RunHistoryProperties properties;
    private final Clock clock;

    @Autowired
    public RunRecoveryRunner(RunHistoryService runHistoryService, AutomationRunStore automationRunStore,
                             RunHistoryProperties properties, Clock clock) {
        this.runHistoryService = Objects.requireNonNull(runHistoryService, "runHistoryService");
        this.automationRunStore = Objects.requireNonNull(automationRunStore, "automationRunStore");
        this.properties = Objects.requireNonNull(properties, "properties");
        this.clock = clock == null ? Clock.systemUTC() : clock;
    }

    public RunRecoveryRunner(RunHistoryService runHistoryService, AutomationRunStore automationRunStore,
                             RunHistoryProperties properties) {
        this(runHistoryService, automationRunStore, properties, Clock.systemUTC());
    }

    @Override
    public void run(ApplicationArguments args) {
        Instant clockNow = clock.instant();
        Instant now = clockNow == null ? Instant.now() : clockNow;
        int interruptedRuns = runHistoryService.markOrphanedRunningAsInterrupted();
        int interruptedAutomations = automationRunStore.markRunningAsInterrupted(now);
        int retentionDays = properties.retentionDays();
        if (retentionDays > 0) {
            automationRunStore.deleteTerminalBefore(now.minus(retentionDays, ChronoUnit.DAYS));
        }
        int pruned = runHistoryService.pruneExpired();
        int evicted = runHistoryService.enforceBudget();
        if (interruptedRuns > 0 || interruptedAutomations > 0) {
            log.info("Startup-Recovery: {} unterbrochene(r) Lauf/Laeufe, {} unterbrochene(r) Automation(en) "
                    + "als INTERRUPTED wiedererkannt; {} abgelaufene und {} Budget-Trajektorie(n) bereinigt.",
                    interruptedRuns, interruptedAutomations, pruned, evicted);
        }
    }
}
