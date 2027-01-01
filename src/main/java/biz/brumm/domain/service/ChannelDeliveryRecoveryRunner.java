package biz.brumm.domain.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

/**
 * Wiederaufnahme wartender Channel-Zustellungen nach einem Gateway-Neustart (P4-44).
 */
@Component
@Order(20)
public class ChannelDeliveryRecoveryRunner implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(ChannelDeliveryRecoveryRunner.class);

    private final ChannelDeliveryService deliveryService;

    public ChannelDeliveryRecoveryRunner(ChannelDeliveryService deliveryService) {
        this.deliveryService = deliveryService;
    }

    @Override
    public void run(ApplicationArguments args) {
        int pending = deliveryService.pendingCount();
        if (pending > 0) {
            log.info("{} wartende Channel-Nachricht(en) nach Neustart gefunden; starte Wiederaufnahme.", pending);
        }
        int delivered = deliveryService.deliverDue();
        if (delivered > 0) {
            log.info("{} wartende Channel-Nachricht(en) nach Neustart zugestellt.", delivered);
        }
    }
}
