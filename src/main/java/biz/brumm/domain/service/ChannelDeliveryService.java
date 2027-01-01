package biz.brumm.domain.service;

import biz.brumm.config.ChannelDeliveryProperties;
import biz.brumm.domain.model.Channel;
import biz.brumm.domain.model.ChannelDelivery;
import biz.brumm.domain.model.ChannelMessage;
import biz.brumm.domain.model.ChannelType;
import biz.brumm.domain.model.MediaAttachment;
import biz.brumm.domain.model.MessageDirection;
import biz.brumm.domain.port.out.ChannelAdapter;
import biz.brumm.domain.port.out.ChannelDeliveryStore;
import biz.brumm.domain.port.out.ChannelMediaAdapter;
import biz.brumm.domain.port.out.ChannelStore;
import biz.brumm.domain.port.out.PluginHookDispatcher;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Dauerhafte Zustellung ausgehender Channel-Nachrichten (P4-44).
 * <p>
 * Nachrichten werden vor dem Versand in der Outbox gespeichert. Ein Versuch
 * wird sofort unternommen; schlaegt er fehl (Adapter nicht verfuegbar,
 * Verbindungsfehler), bleibt der Auftrag PENDING und wird mit Backoff erneut
 * versucht. Je Channel wird strikt in Eingangsreihenfolge zugestellt: Solange
 * der aelteste offene Auftrag wartet, ruecken spaetere Nachrichten nicht vor.
 * Nach einem Neustart werden alle PENDING-Auftraege wieder aufgenommen.
 */
@Service
public class ChannelDeliveryService {

    private static final Logger log = LoggerFactory.getLogger(ChannelDeliveryService.class);

    private final ChannelDeliveryStore deliveryStore;
    private final ChannelStore channelStore;
    private final PluginHookDispatcher pluginHooks;
    private final ChannelDeliveryProperties properties;
    private final Map<ChannelType, ChannelAdapter> adapters = new EnumMap<>(ChannelType.class);

    public ChannelDeliveryService(ChannelDeliveryStore deliveryStore,
                                  ChannelStore channelStore,
                                  List<ChannelAdapter> adapterList,
                                  PluginHookDispatcher pluginHooks,
                                  ChannelDeliveryProperties properties) {
        this.deliveryStore = deliveryStore;
        this.channelStore = channelStore;
        this.pluginHooks = pluginHooks;
        this.properties = properties == null ? ChannelDeliveryProperties.defaults() : properties;
        if (adapterList != null) {
            for (ChannelAdapter adapter : adapterList) {
                adapters.put(adapter.channelType(), adapter);
            }
        }
    }

    /**
     * Speichert einen Auftrag und versucht sofort die Zustellung, sofern er
     * der naechste offene Auftrag seines Channels ist.
     */
    public synchronized DeliveryResult enqueueAndDeliver(Channel channel, String content,
                                                         String threadId, String sessionId,
                                                         MediaAttachment attachment) {
        ChannelDelivery queued = deliveryStore.enqueue(
                ChannelDelivery.pending(channel.id(), content, threadId, sessionId, attachment));
        ChannelDelivery head = headPending(channel.id());
        if (head == null || !head.id().equals(queued.id())) {
            return DeliveryResult.queued(
                    "Channel '" + channel.name() + "' hat bereits eine wartende Nachricht.");
        }
        Attempt attempt = attempt(queued, Instant.now());
        if (attempt.sent() != null) {
            return DeliveryResult.delivered(attempt.sent());
        }
        return DeliveryResult.queued(attempt.error());
    }

    /**
     * Versucht alle faelligen PENDING-Auftraege zuzustellen. Pro Channel wird
     * nur der aelteste offene Auftrag bearbeitet; scheitert er, warten die
     * nachfolgenden Nachrichten auf ihn (Reihenfolge bleibt erhalten).
     *
     * @return Anzahl erfolgreich zugestellter Nachrichten
     */
    public synchronized int deliverDue() {
        Instant now = Instant.now();
        List<ChannelDelivery> pending = deliveryStore.findPendingOrdered();
        Set<String> blockedChannels = new HashSet<>();
        int delivered = 0;
        for (ChannelDelivery delivery : pending) {
            if (blockedChannels.contains(delivery.channelId())) {
                continue;
            }
            if (delivery.nextAttemptAt() != null && delivery.nextAttemptAt().isAfter(now)) {
                blockedChannels.add(delivery.channelId());
                continue;
            }
            Attempt attempt = attempt(delivery, now);
            if (attempt.sent() != null) {
                delivered++;
            } else {
                blockedChannels.add(delivery.channelId());
            }
        }
        return delivered;
    }

    public int pendingCount() {
        return deliveryStore.countPending();
    }

    public List<ChannelDelivery> pendingForChannel(String channelId) {
        return deliveryStore.findByChannelId(channelId).stream()
                .filter(d -> d.status() == ChannelDelivery.Status.PENDING)
                .toList();
    }

    private ChannelDelivery headPending(String channelId) {
        return deliveryStore.findByChannelId(channelId).stream()
                .filter(d -> d.status() == ChannelDelivery.Status.PENDING)
                .findFirst()
                .orElse(null);
    }

    private Attempt attempt(ChannelDelivery delivery, Instant now) {
        try {
            Channel channel = channelStore.findChannelById(delivery.channelId())
                    .orElseThrow(() -> new ChannelAdapter.ChannelException(
                            "Channel nicht gefunden: " + delivery.channelId()));
            ChannelAdapter adapter = adapters.get(channel.type());
            if (adapter == null) {
                throw new ChannelAdapter.ChannelException(
                        "Kein Adapter fuer Channel-Typ " + channel.type() + " registriert.");
            }
            if (!adapter.isAvailable(channel)) {
                throw new ChannelAdapter.ChannelException(
                        "Channel '" + channel.name() + "' ist nicht verfuegbar.");
            }

            ChannelMessage outbound = new ChannelMessage(delivery.id(), channel.id(), null,
                    MessageDirection.OUTBOUND, delivery.content(), null, null,
                    delivery.threadId(), delivery.sessionId(), delivery.createdAt());
            ChannelMessage sent;
            if (delivery.attachment() != null) {
                if (!(adapter instanceof ChannelMediaAdapter mediaAdapter) || !mediaAdapter.supportsMedia()) {
                    throw new ChannelAdapter.ChannelException(
                            "Channel-Typ " + channel.type() + " unterstuetzt keine Medien-Nachrichten.");
                }
                sent = mediaAdapter.sendMedia(channel, outbound, delivery.attachment());
            } else {
                sent = adapter.send(channel, outbound);
            }
            channelStore.saveMessage(sent);
            deliveryStore.update(delivery.withSent(sent.externalId(), now));
            pluginHooks.dispatch("message_sent",
                    Map.of("channelId", channel.id(),
                            "sessionId", delivery.sessionId() == null ? "" : delivery.sessionId(),
                            "threadId", delivery.threadId() == null ? "" : delivery.threadId(),
                            "content", delivery.content(),
                            "messageId", sent.id()));
            log.info("Nachricht an '{}' dauerhaft zugestellt (Versuche: {}).",
                    channel.name(), delivery.attempts() + 1);
            return Attempt.success(sent);
        } catch (Exception e) {
            String error = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
            int attempts = delivery.attempts() + 1;
            boolean permanentFailure = error.startsWith("Channel nicht gefunden")
                    || error.startsWith("Kein Adapter")
                    || error.contains("unterstuetzt keine Medien-Nachrichten");
            ChannelDelivery.Status status = permanentFailure
                    || (properties.maxAttempts() > 0 && attempts >= properties.maxAttempts())
                    ? ChannelDelivery.Status.FAILED
                    : ChannelDelivery.Status.PENDING;
            Instant nextAttemptAt = status == ChannelDelivery.Status.PENDING
                    ? now.plusSeconds(backoffSeconds(attempts))
                    : null;
            deliveryStore.update(delivery.withFailure(attempts, nextAttemptAt, error, status, now));
            log.warn("Zustellung an Channel '{}' fehlgeschlagen (Versuch {}): {}",
                    delivery.channelId(), attempts, error);
            return Attempt.failure(error);
        }
    }

    private long backoffSeconds(int attempts) {
        int exponent = Math.min(Math.max(attempts - 1, 0), 20);
        long delay = (long) properties.retryBaseSeconds() * (1L << exponent);
        return Math.min(delay, properties.retryMaxSeconds());
    }

    private record Attempt(ChannelMessage sent, String error) {
        static Attempt success(ChannelMessage sent) {
            return new Attempt(sent, "");
        }

        static Attempt failure(String error) {
            return new Attempt(null, error);
        }
    }

    /**
     * Ergebnis eines sofortigen Zustellversuchs.
     */
    public record DeliveryResult(boolean delivered, ChannelMessage message, String error) {
        static DeliveryResult delivered(ChannelMessage message) {
            return new DeliveryResult(true, message, "");
        }

        static DeliveryResult queued(String error) {
            return new DeliveryResult(false, null, error);
        }
    }
}
