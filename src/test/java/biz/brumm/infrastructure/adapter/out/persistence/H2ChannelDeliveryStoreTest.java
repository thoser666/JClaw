package biz.brumm.infrastructure.adapter.out.persistence;

import biz.brumm.domain.model.ChannelDelivery;
import biz.brumm.domain.model.MediaAttachment;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
@Transactional
class H2ChannelDeliveryStoreTest {

    @Autowired
    private H2ChannelDeliveryStore store;

    @Test
    void enqueuePreservesOrderAndUpdatesStatus() {
        ChannelDelivery first = ChannelDelivery.pending("ch-store", "Erste", "t1", "s1", null);
        ChannelDelivery second = ChannelDelivery.pending("ch-store", "Zweite", "t2", "s2", null);

        store.enqueue(first);
        store.enqueue(second);

        List<ChannelDelivery> pending = store.findPendingOrdered();
        assertThat(pending).extracting(ChannelDelivery::id)
                .containsSubsequence(first.id(), second.id());
        assertThat(store.countPending()).isGreaterThanOrEqualTo(2);

        store.update(first.withSent("ext-1", Instant.now()));

        assertThat(store.findById(first.id()).orElseThrow().status())
                .isEqualTo(ChannelDelivery.Status.SENT);
        assertThat(store.findPendingOrdered()).extracting(ChannelDelivery::id)
                .doesNotContain(first.id());
    }

    @Test
    void mediaAttachmentSurvivesPersistence() {
        MediaAttachment attachment = new MediaAttachment(
                MediaAttachment.MediaKind.IMAGE, "image/png", "bild.png", new byte[]{9, 8, 7});
        ChannelDelivery delivery = ChannelDelivery.pending("ch-media", "Caption", null, null, attachment);

        store.enqueue(delivery);

        ChannelDelivery loaded = store.findById(delivery.id()).orElseThrow();
        assertThat(loaded.attachment()).isNotNull();
        assertThat(loaded.attachment().kind()).isEqualTo(MediaAttachment.MediaKind.IMAGE);
        assertThat(loaded.attachment().mimeType()).isEqualTo("image/png");
        assertThat(loaded.attachment().fileName()).isEqualTo("bild.png");
        assertThat(loaded.attachment().data()).containsExactly(9, 8, 7);
    }
}
