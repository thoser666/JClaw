package biz.brumm.config;

import biz.brumm.domain.service.ChannelDeliveryService;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * Wiederholungslauf fuer wartende Channel-Nachrichten (P4-44). Versucht
 * PENDING-Auftraege periodisch erneut, damit sie nach einem Reconnect ohne
 * Neustart zugestellt werden.
 */
@Component
@ConditionalOnProperty(prefix = "jclaw.channel-delivery", name = "enabled",
        havingValue = "true", matchIfMissing = true)
public class ChannelDeliveryWorker {

    private static final Logger log = LoggerFactory.getLogger(ChannelDeliveryWorker.class);

    private final ChannelDeliveryService deliveryService;
    private final ChannelDeliveryProperties properties;
    private ScheduledExecutorService executor;

    public ChannelDeliveryWorker(ChannelDeliveryService deliveryService,
                                 ChannelDeliveryProperties properties) {
        this.deliveryService = deliveryService;
        this.properties = properties == null ? ChannelDeliveryProperties.defaults() : properties;
    }

    @EventListener(ApplicationReadyEvent.class)
    public synchronized void start() {
        if (executor != null) {
            return;
        }
        executor = Executors.newSingleThreadScheduledExecutor(runnable -> {
            Thread thread = new Thread(runnable, "channel-delivery-worker");
            thread.setDaemon(true);
            return thread;
        });
        long interval = Math.max(1, properties.intervalSeconds());
        executor.scheduleWithFixedDelay(this::runOnce, interval, interval, TimeUnit.SECONDS);
        log.info("Channel-Delivery-Worker gestartet (Intervall {}s).", interval);
    }

    private void runOnce() {
        try {
            int delivered = deliveryService.deliverDue();
            if (delivered > 0) {
                log.info("{} wartende Channel-Nachricht(en) zugestellt.", delivered);
            }
        } catch (RuntimeException e) {
            log.warn("Channel-Delivery-Wiederholung fehlgeschlagen: {}", e.getMessage());
        }
    }

    @PreDestroy
    public synchronized void stop() {
        if (executor != null) {
            executor.shutdownNow();
            executor = null;
        }
    }
}
