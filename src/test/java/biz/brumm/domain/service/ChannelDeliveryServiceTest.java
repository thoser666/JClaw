package biz.brumm.domain.service;

import biz.brumm.config.ChannelDeliveryProperties;
import biz.brumm.domain.model.Channel;
import biz.brumm.domain.model.ChannelDelivery;
import biz.brumm.domain.model.ChannelMessage;
import biz.brumm.domain.model.ChannelType;
import biz.brumm.domain.port.out.ChannelAdapter;
import biz.brumm.domain.port.out.ChannelDeliveryStore;
import biz.brumm.domain.port.out.ChannelStore;
import biz.brumm.domain.port.out.PluginHookDispatcher;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ChannelDeliveryServiceTest {

    private InMemoryDeliveryStore deliveryStore;
    private ChannelStore channelStore;
    private ChannelAdapter adapter;
    private Channel channel;

    @BeforeEach
    void setUp() {
        deliveryStore = new InMemoryDeliveryStore();
        channelStore = mock(ChannelStore.class);
        adapter = mock(ChannelAdapter.class);
        channel = new Channel("ch-1", "Telegram Bot", ChannelType.TELEGRAM, true,
                Map.of("token", "abc"), Instant.now(), Instant.now());
        when(adapter.channelType()).thenReturn(ChannelType.TELEGRAM);
        when(channelStore.findChannelById("ch-1")).thenReturn(Optional.of(channel));
        when(channelStore.saveMessage(any())).thenAnswer(inv -> inv.getArgument(0));
    }

    private ChannelDeliveryService service() {
        ChannelDeliveryProperties properties = new ChannelDeliveryProperties(false, 1, 0, 0, 0);
        return new ChannelDeliveryService(deliveryStore, channelStore, List.of(adapter),
                PluginHookDispatcher.noop(), properties);
    }

    private static ChannelMessage echo(org.mockito.invocation.InvocationOnMock inv) {
        return inv.getArgument(1);
    }

    @Test
    void unavailableChannelIsStoredAndDeliveredLaterInOrder() throws Exception {
        when(adapter.isAvailable(channel)).thenReturn(false);
        ChannelDeliveryService service = service();

        ChannelDeliveryService.DeliveryResult first = service.enqueueAndDeliver(
                channel, "Erste", null, "sess-1", null);
        ChannelDeliveryService.DeliveryResult second = service.enqueueAndDeliver(
                channel, "Zweite", null, "sess-1", null);

        assertThat(first.delivered()).isFalse();
        assertThat(second.delivered()).isFalse();
        assertThat(first.error()).contains("nicht verfuegbar");
        assertThat(deliveryStore.countPending()).isEqualTo(2);
        // Die zweite Nachricht wartet hinter der ersten und wird nicht vorab versucht.
        assertThat(deliveryStore.findByChannelId("ch-1").get(1).attempts()).isZero();
        verify(adapter, never()).send(any(), any());

        when(adapter.isAvailable(channel)).thenReturn(true);
        when(adapter.send(any(), any())).thenAnswer(ChannelDeliveryServiceTest::echo);

        int delivered = service.deliverDue();

        assertThat(delivered).isEqualTo(2);
        assertThat(deliveryStore.countPending()).isZero();
        ArgumentCaptor<ChannelMessage> sentMessages = ArgumentCaptor.forClass(ChannelMessage.class);
        verify(adapter, times(2)).send(any(), sentMessages.capture());
        assertThat(sentMessages.getAllValues())
                .extracting(ChannelMessage::content)
                .containsExactly("Erste", "Zweite");
        assertThat(deliveryStore.findByChannelId("ch-1"))
                .allMatch(d -> d.status() == ChannelDelivery.Status.SENT)
                .allMatch(d -> d.deliveredAt() != null);
    }

    @Test
    void failedHeadBlocksFollowingMessagesButIsRetriedAfterReconnect() throws Exception {
        when(adapter.isAvailable(channel)).thenReturn(true);
        when(adapter.send(any(), any()))
                .thenThrow(new ChannelAdapter.ChannelException("Verbindung getrennt"))
                .thenAnswer(ChannelDeliveryServiceTest::echo);
        ChannelDeliveryService service = service();

        service.enqueueAndDeliver(channel, "Erste", null, null, null);
        service.enqueueAndDeliver(channel, "Zweite", null, null, null);

        // Nach dem Fehler der ersten Nachricht bleibt die zweite in der Warteschlange.
        assertThat(deliveryStore.countPending()).isEqualTo(2);
        verify(adapter, times(1)).send(any(), any());

        int delivered = service.deliverDue();

        assertThat(delivered).isEqualTo(2);
        ArgumentCaptor<ChannelMessage> sentMessages = ArgumentCaptor.forClass(ChannelMessage.class);
        verify(adapter, times(3)).send(any(), sentMessages.capture());
        assertThat(sentMessages.getAllValues())
                .extracting(ChannelMessage::content)
                .containsExactly("Erste", "Erste", "Zweite");
    }

    @Test
    void pendingDeliveryIsResumedAfterRestart() throws Exception {
        when(adapter.isAvailable(channel)).thenReturn(false);
        ChannelDeliveryService beforeRestart = service();
        String deliveryId = beforeRestart.enqueueAndDeliver(
                channel, "Ueberlebt", "thread-1", "sess-1", null).message() == null
                ? deliveryStore.findPendingOrdered().get(0).id()
                : "unexpected";

        when(adapter.isAvailable(channel)).thenReturn(true);
        when(adapter.send(any(), any())).thenAnswer(ChannelDeliveryServiceTest::echo);
        ChannelDeliveryService afterRestart = service();

        int delivered = afterRestart.deliverDue();

        assertThat(delivered).isEqualTo(1);
        ChannelDelivery restored = deliveryStore.findById(deliveryId).orElseThrow();
        assertThat(restored.status()).isEqualTo(ChannelDelivery.Status.SENT);
        assertThat(restored.attempts()).isEqualTo(2);
        assertThat(restored.threadId()).isEqualTo("thread-1");
        verify(channelStore).saveMessage(any());
    }

    @Test
    void permanentMediaFailureMarksDeliveryFailed() throws Exception {
        when(adapter.isAvailable(channel)).thenReturn(true);
        ChannelDeliveryService service = service();

        // Der gemockte Adapter ist kein ChannelMediaAdapter -> dauerhafter Fehler.
        ChannelDeliveryService.DeliveryResult result = service.enqueueAndDeliver(
                channel, "Bild", null, null,
                new biz.brumm.domain.model.MediaAttachment(
                        biz.brumm.domain.model.MediaAttachment.MediaKind.IMAGE,
                        "image/png", "a.png", new byte[]{1, 2, 3}));

        assertThat(result.delivered()).isFalse();
        assertThat(deliveryStore.countPending()).isZero();
        assertThat(deliveryStore.findByChannelId("ch-1").get(0).status())
                .isEqualTo(ChannelDelivery.Status.FAILED);
    }

    private static final class InMemoryDeliveryStore implements ChannelDeliveryStore {

        private final Map<String, ChannelDelivery> deliveries = new LinkedHashMap<>();

        @Override
        public ChannelDelivery enqueue(ChannelDelivery delivery) {
            deliveries.put(delivery.id(), delivery);
            return delivery;
        }

        @Override
        public ChannelDelivery update(ChannelDelivery delivery) {
            deliveries.put(delivery.id(), delivery);
            return delivery;
        }

        @Override
        public Optional<ChannelDelivery> findById(String id) {
            return Optional.ofNullable(deliveries.get(id));
        }

        @Override
        public List<ChannelDelivery> findPendingOrdered() {
            return deliveries.values().stream()
                    .filter(d -> d.status() == ChannelDelivery.Status.PENDING)
                    .toList();
        }

        @Override
        public List<ChannelDelivery> findByChannelId(String channelId) {
            return new ArrayList<>(deliveries.values().stream()
                    .filter(d -> d.channelId().equals(channelId))
                    .toList());
        }

        @Override
        public int countPending() {
            return (int) deliveries.values().stream()
                    .filter(d -> d.status() == ChannelDelivery.Status.PENDING)
                    .count();
        }
    }
}
