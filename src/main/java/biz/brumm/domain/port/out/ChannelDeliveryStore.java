package biz.brumm.domain.port.out;

import biz.brumm.domain.model.ChannelDelivery;

import java.util.List;
import java.util.Optional;

/**
 * Persistenz der dauerhaften Channel-Ausgangsablage (P4-44).
 */
public interface ChannelDeliveryStore {

    ChannelDelivery enqueue(ChannelDelivery delivery);

    ChannelDelivery update(ChannelDelivery delivery);

    Optional<ChannelDelivery> findById(String id);

    /**
     * @return alle wartenden Auftraege in globaler Eingangsreihenfolge
     */
    List<ChannelDelivery> findPendingOrdered();

    /**
     * @return alle Auftraege eines Channels in Eingangsreihenfolge
     */
    List<ChannelDelivery> findByChannelId(String channelId);

    int countPending();
}
