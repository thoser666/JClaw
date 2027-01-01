package biz.brumm.domain.service;

import biz.brumm.config.ChannelDeliveryProperties;
import biz.brumm.domain.model.Channel;
import biz.brumm.domain.model.ChannelDelivery;
import biz.brumm.domain.model.ChannelMessage;
import biz.brumm.domain.model.ChannelType;
import biz.brumm.domain.port.out.ChannelAdapter;
import biz.brumm.domain.port.out.PluginHookDispatcher;
import biz.brumm.infrastructure.adapter.out.persistence.H2ChannelDeliveryStore;
import biz.brumm.infrastructure.adapter.out.persistence.H2ChannelStore;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Prüft die Wiederaufnahme wartender Channel-Nachrichten ueber eine neue
 * Service-Instanz (Neustart) mit der echten H2-Outbox.
 */
@SpringBootTest
@Transactional
class ChannelDeliveryRestartTest {

    @Autowired
    private H2ChannelDeliveryStore deliveryStore;

    @Autowired
    private H2ChannelStore channelStore;

    private ChannelDeliveryService service(ChannelAdapter adapter) {
        return new ChannelDeliveryService(deliveryStore, channelStore, List.of(adapter),
                PluginHookDispatcher.noop(), new ChannelDeliveryProperties(false, 1, 0, 0, 0));
    }

    @Test
    void pendingMessagesSurviveRestartAndKeepTheirOrder() throws Exception {
        Channel channel = new Channel("ch-restart-outbox", "Telegram", ChannelType.TELEGRAM, true,
                Map.of("token", "abc"), Instant.now(), Instant.now());
        channelStore.saveChannel(channel);
        ChannelAdapter unavailable = mock(ChannelAdapter.class);
        when(unavailable.channelType()).thenReturn(ChannelType.TELEGRAM);
        when(unavailable.isAvailable(any())).thenReturn(false);

        ChannelDeliveryService beforeRestart = service(unavailable);
        beforeRestart.enqueueAndDeliver(channel, "Eins", null, "sess-1", null);
        beforeRestart.enqueueAndDeliver(channel, "Zwei", null, "sess-1", null);
        assertThat(deliveryStore.countPending()).isGreaterThanOrEqualTo(2);

        ChannelAdapter available = mock(ChannelAdapter.class);
        when(available.channelType()).thenReturn(ChannelType.TELEGRAM);
        when(available.isAvailable(any())).thenReturn(true);
        when(available.send(any(), any())).thenAnswer(inv -> inv.getArgument(1));

        ChannelDeliveryService afterRestart = service(available);
        int delivered = afterRestart.deliverDue();

        assertThat(delivered).isGreaterThanOrEqualTo(2);
        ArgumentCaptor<ChannelMessage> sent = ArgumentCaptor.forClass(ChannelMessage.class);
        verify(available, times(2)).send(any(), sent.capture());
        assertThat(sent.getAllValues()).extracting(ChannelMessage::content)
                .containsExactly("Eins", "Zwei");
        assertThat(afterRestart.pendingForChannel(channel.id())).isEmpty();
        assertThat(deliveryStore.findByChannelId(channel.id()))
                .allMatch(d -> d.status() == ChannelDelivery.Status.SENT);
        assertThat(channelStore.findMessagesByChannel(channel.id(), 10))
                .extracting(ChannelMessage::content)
                .contains("Eins", "Zwei");
    }
}
