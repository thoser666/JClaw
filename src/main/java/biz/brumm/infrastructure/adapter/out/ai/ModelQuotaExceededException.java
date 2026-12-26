package biz.brumm.infrastructure.adapter.out.ai;

/**
 * Der Provider meldet eine erschoepfte Quota. Der Aufruf wird nicht am selben Modell wiederholt,
 * sondern an den konfigurierten Fallback weitergegeben (P4-32).
 */
final class ModelQuotaExceededException extends ModelCallException {

    private static final long serialVersionUID = 1L;

    ModelQuotaExceededException(String message) {
        super(message, false);
    }
}
