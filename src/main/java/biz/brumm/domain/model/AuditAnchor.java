package biz.brumm.domain.model;

/**
 * Manipulationsgeschuetzter Anker der Hash-Kette.
 *
 * @param lastSequence            Sequenz des zuletzt angehaengten Ereignisses (auch nach Retention).
 * @param lastHash                Hash des zuletzt angehaengten Ereignisses.
 * @param prunedThroughSequence   Sequenz des letzten durch Retention entfernten Ereignisses.
 * @param prunedThroughHash       Hash dieses entfernten Ereignisses (Vorgaenger des ersten verbliebenen).
 */
public record AuditAnchor(long lastSequence, String lastHash,
                          long prunedThroughSequence, String prunedThroughHash) {

    public static AuditAnchor genesis() {
        return new AuditAnchor(0, AuditChain.GENESIS_HASH, 0, AuditChain.GENESIS_HASH);
    }
}
